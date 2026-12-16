export type EpicOAuthDependencies = {
  env: (name: string) => string | undefined;
  fetcher: (input: RequestInfo | URL, init?: RequestInit) => Promise<Response>;
};

const TOKEN_ENDPOINT = "https://api.epicgames.dev/epic/oauth/v2/token";
const ACCOUNTS_ENDPOINT = "https://api.epicgames.dev/epic/id/v2/accounts";
const ACCOUNT_ID_PATTERN = /^[0-9a-f]{32}$/i;
const CLIENT_ID_PATTERN = /^[A-Za-z0-9._~-]{16,128}$/;
const STATE_PATTERN = /^[0-9a-f]{64}$/i;
const STATE_TTL_SECONDS = 600;

const MAX_REQUEST_BODY_BYTES = 8192;

class RequestBodyTooLargeError extends Error {
  constructor() {
    super("Request body exceeds the allowed size");
    this.name = "RequestBodyTooLargeError";
  }
}

/** Read the request as a bounded byte stream; Content-Length is only a fast-path hint. */
async function readJsonBody(
  request: Request,
  maxBytes: number,
): Promise<unknown> {
  if (!request.body) {
    throw new SyntaxError("Request body is required");
  }

  const reader = request.body.getReader();
  const chunks: Uint8Array[] = [];
  let totalBytes = 0;

  try {
    while (true) {
      const { done, value } = await reader.read();
      if (done) break;
      totalBytes += value.byteLength;
      if (totalBytes > maxBytes) {
        await reader.cancel().catch(() => undefined);
        throw new RequestBodyTooLargeError();
      }
      chunks.push(value);
    }
  } finally {
    reader.releaseLock();
  }

  const bytes = new Uint8Array(totalBytes);
  let offset = 0;
  for (const chunk of chunks) {
    bytes.set(chunk, offset);
    offset += chunk.byteLength;
  }

  const source = new TextDecoder("utf-8", { fatal: true }).decode(bytes);
  return JSON.parse(source);
}

function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      "Cache-Control": "no-store, max-age=0",
      "Pragma": "no-cache",
    },
  });
}

function validAuthorizationCode(value: unknown): value is string {
  return typeof value === "string" &&
    value.length > 0 &&
    value.length <= 2048 &&
    value === value.trim() &&
    !/\s/.test(value) &&
    !Array.from(value).some((character) => {
      const code = character.codePointAt(0) ?? 0;
      return code <= 0x1f || code === 0x7f;
    });
}

function validState(value: unknown): value is string {
  return typeof value === "string" && STATE_PATTERN.test(value);
}

function secureSupabaseUrl(raw: string): string {
  const url = new URL(raw);
  if (
    url.protocol !== "https:" ||
    !url.hostname ||
    url.username ||
    url.password ||
    url.search ||
    url.hash
  ) {
    throw new Error("Invalid Supabase URL configuration");
  }
  return url.toString().replace(/\/$/, "");
}

function secureRedirectUri(raw: string): string {
  const url = new URL(raw);
  if (
    url.protocol !== "https:" ||
    !url.hostname ||
    url.username ||
    url.password ||
    url.search ||
    url.hash
  ) {
    throw new Error("Invalid Epic redirect URI configuration");
  }
  return url.toString();
}

async function hashState(state: string): Promise<string> {
  const digest = await crypto.subtle.digest(
    "SHA-256",
    new TextEncoder().encode(state),
  );
  return Array.from(new Uint8Array(digest))
    .map((byte) => byte.toString(16).padStart(2, "0"))
    .join("");
}

/**
 * Use only Cloudflare's ingress-authenticated client address. X-Forwarded-For
 * is deliberately ignored because callers can supply untrusted values there.
 * Missing or malformed ingress identity shares one fail-closed quota bucket.
 */
function trustedClientIp(request: Request): string {
  const candidate = request.headers.get("cf-connecting-ip")?.trim()
    .toLowerCase() ?? "";
  if (candidate.length === 0 || candidate.length > 64) return "unknown";

  const ipv4 = candidate.split(".");
  if (
    ipv4.length === 4 &&
    ipv4.every((part) =>
      /^(0|[1-9][0-9]{0,2})$/.test(part) &&
      Number(part) <= 255
    )
  ) {
    return ipv4.join(".");
  }

  if (/^[0-9a-f:]+$/.test(candidate) && candidate.includes(":")) {
    try {
      const hostname = new URL("http://[" + candidate + "]/").hostname;
      return hostname.slice(1, -1).toLowerCase();
    } catch {
      return "unknown";
    }
  }

  return "unknown";
}

async function hashClientIp(
  request: Request,
  serverOnlyKey: string,
): Promise<string> {
  const hmacKey = await crypto.subtle.importKey(
    "raw",
    new TextEncoder().encode(serverOnlyKey),
    { name: "HMAC", hash: "SHA-256" },
    false,
    ["sign"],
  );
  const digest = await crypto.subtle.sign(
    "HMAC",
    hmacKey,
    new TextEncoder().encode("epic-oauth-begin:" + trustedClientIp(request)),
  );
  return Array.from(new Uint8Array(digest))
    .map((byte) => byte.toString(16).padStart(2, "0"))
    .join("");
}

function supabaseHeaders(serviceRoleKey: string): HeadersInit {
  return {
    apikey: serviceRoleKey,
    Authorization: "Bearer " + serviceRoleKey,
    "Content-Type": "application/json",
    Accept: "application/json",
  };
}

function profileForAccount(
  value: unknown,
  accountId: string,
): { accountId: string; displayName: string } | null {
  if (!Array.isArray(value)) return null;
  const profile = value.find((item) =>
    item !== null &&
    typeof item === "object" &&
    (item as Record<string, unknown>).accountId === accountId
  ) as Record<string, unknown> | undefined;
  if (!profile) return null;
  const displayName = profile.displayName;
  if (
    typeof displayName !== "string" ||
    displayName.trim().length === 0 ||
    displayName.length > 128
  ) return null;
  return { accountId, displayName: displayName.trim() };
}

export function createEpicOAuthHandler(
  dependencies: EpicOAuthDependencies,
): (request: Request) => Promise<Response> {
  return async (request: Request): Promise<Response> => {
    if (request.method !== "POST") {
      return json({ error: "METHOD_NOT_ALLOWED" }, 405);
    }

    const declaredLength = Number(request.headers.get("content-length") ?? "0");
    if (
      Number.isFinite(declaredLength) &&
      declaredLength > MAX_REQUEST_BODY_BYTES
    ) {
      return json({ error: "INVALID_REQUEST" }, 413);
    }

    let payload: unknown;
    try {
      payload = await readJsonBody(request, MAX_REQUEST_BODY_BYTES);
    } catch (error) {
      if (error instanceof RequestBodyTooLargeError) {
        return json({ error: "INVALID_REQUEST" }, 413);
      }
      return json({ error: "INVALID_JSON" }, 400);
    }

    if (payload === null || typeof payload !== "object") {
      return json({ error: "INVALID_REQUEST" }, 400);
    }

    const body = payload as Record<string, unknown>;
    const action = body.action;
    const state = body.state;
    if (!validState(state)) {
      return json({ error: "INVALID_OAUTH_STATE" }, 400);
    }

    let supabaseUrl: string;
    const serviceRoleKey = dependencies.env("SUPABASE_SERVICE_ROLE_KEY") ?? "";
    try {
      supabaseUrl = secureSupabaseUrl(
        dependencies.env("SUPABASE_URL")?.trim() ?? "",
      );
    } catch {
      return json({ error: "OAUTH_STATE_STORE_NOT_CONFIGURED" }, 503);
    }
    if (!serviceRoleKey || serviceRoleKey.length > 8192) {
      return json({ error: "OAUTH_STATE_STORE_NOT_CONFIGURED" }, 503);
    }

    const stateHash = await hashState(state);
    const headers = supabaseHeaders(serviceRoleKey);
    const stateEndpoint = supabaseUrl + "/rest/v1/epic_oauth_states";

    if (action === "begin") {
      try {
        // Enforce a server-side per-client quota before any state-table write.
        let quotaAllowed: unknown;
        try {
          const quotaResponse = await dependencies.fetcher(
            supabaseUrl + "/rest/v1/rpc/consume_epic_oauth_begin_quota",
            {
              method: "POST",
              headers,
              body: JSON.stringify({
                p_client_key: await hashClientIp(request, serviceRoleKey),
              }),
            },
          );
          if (!quotaResponse.ok) {
            return json({ error: "OAUTH_RATE_LIMIT_UNAVAILABLE" }, 503);
          }
          quotaAllowed = await quotaResponse.json();
        } catch {
          return json({ error: "OAUTH_RATE_LIMIT_UNAVAILABLE" }, 503);
        }
        if (quotaAllowed !== true) {
          return json({ error: "OAUTH_RATE_LIMITED" }, 429);
        }

        // Remove expired state records opportunistically before registering a new flow.
        await dependencies.fetcher(
          stateEndpoint +
            "?expires_at=lt." +
            encodeURIComponent(new Date().toISOString()),
          {
            method: "DELETE",
            headers,
          },
        );
        const insertResponse = await dependencies.fetcher(stateEndpoint, {
          method: "POST",
          headers: { ...headers, Prefer: "return=minimal" },
          body: JSON.stringify({
            state_hash: stateHash,
            expires_at: new Date(
              Date.now() + STATE_TTL_SECONDS * 1000,
            ).toISOString(),
          }),
        });
        if (!insertResponse.ok) {
          return json({ error: "OAUTH_STATE_REGISTRATION_FAILED" }, 503);
        }
        return json({ state_accepted: true, expires_in: STATE_TTL_SECONDS });
      } catch {
        return json({ error: "OAUTH_STATE_STORE_UNAVAILABLE" }, 503);
      }
    }

    if (action !== "exchange") {
      return json({ error: "INVALID_ACTION" }, 400);
    }

    const code = body.code;
    if (!validAuthorizationCode(code)) {
      return json({ error: "INVALID_AUTHORIZATION_CODE" }, 400);
    }

    // Configuration is sourced exclusively from server-side Edge Function secrets.
    const clientId = dependencies.env("EPIC_CLIENT_ID")?.trim() ?? "";
    const clientSecret = dependencies.env("EPIC_CLIENT_SECRET") ?? "";
    let redirectUri: string;
    const deploymentId = dependencies.env("EPIC_DEPLOYMENT_ID")?.trim() ?? "";
    try {
      redirectUri = secureRedirectUri(
        dependencies.env("EPIC_REDIRECT_URI")?.trim() ?? "",
      );
    } catch {
      return json({ error: "EPIC_BACKEND_NOT_CONFIGURED" }, 503);
    }
    if (
      !CLIENT_ID_PATTERN.test(clientId) ||
      !clientSecret ||
      clientSecret.length > 512 ||
      !deploymentId
    ) {
      return json({ error: "EPIC_BACKEND_NOT_CONFIGURED" }, 503);
    }

    try {
      // Atomic delete makes each state usable once and binds a code to a state registered
      // before the authorization page was opened.
      const consumeResponse = await dependencies.fetcher(
        supabaseUrl + "/rest/v1/rpc/consume_epic_oauth_state",
        {
          method: "POST",
          headers,
          body: JSON.stringify({ p_state_hash: stateHash }),
        },
      );
      if (!consumeResponse.ok) {
        return json({ error: "OAUTH_STATE_VALIDATION_UNAVAILABLE" }, 503);
      }
      const consumed = await consumeResponse.json();
      if (consumed !== true) {
        return json({ error: "OAUTH_STATE_EXPIRED_OR_REPLAYED" }, 400);
      }
    } catch {
      return json({ error: "OAUTH_STATE_VALIDATION_UNAVAILABLE" }, 503);
    }

    try {
      const credentials = btoa(clientId + ":" + clientSecret);
      const form = new URLSearchParams({
        grant_type: "authorization_code",
        code,
        redirect_uri: redirectUri,
        deployment_id: deploymentId,
        scope: "basic_profile",
      });
      const tokenResponse = await dependencies.fetcher(TOKEN_ENDPOINT, {
        method: "POST",
        headers: {
          Authorization: "Basic " + credentials,
          "Content-Type": "application/x-www-form-urlencoded",
          Accept: "application/json",
        },
        body: form.toString(),
      });
      if (!tokenResponse.ok) {
        return json({ error: "EPIC_AUTHORIZATION_FAILED" }, 401);
      }

      const tokenPayload: unknown = await tokenResponse.json();
      if (tokenPayload === null || typeof tokenPayload !== "object") {
        return json({ error: "EPIC_PROVIDER_RESPONSE_INVALID" }, 502);
      }
      const token = tokenPayload as Record<string, unknown>;
      const accessToken = token.access_token;
      const accountId = token.account_id;
      if (
        typeof accessToken !== "string" ||
        accessToken.length === 0 ||
        accessToken.length > 8192 ||
        typeof accountId !== "string" ||
        !ACCOUNT_ID_PATTERN.test(accountId)
      ) {
        return json({ error: "EPIC_PROVIDER_RESPONSE_INVALID" }, 502);
      }

      const accountUrl = new URL(ACCOUNTS_ENDPOINT);
      accountUrl.searchParams.set("accountId", accountId);
      const profileResponse = await dependencies.fetcher(accountUrl, {
        method: "GET",
        headers: {
          Authorization: "Bearer " + accessToken,
          Accept: "application/json",
        },
      });
      if (profileResponse.status === 401 || profileResponse.status === 403) {
        return json({ error: "EPIC_PROFILE_UNAVAILABLE" }, 403);
      }
      if (!profileResponse.ok) {
        return json({ error: "EPIC_PROFILE_LOOKUP_FAILED" }, 502);
      }

      const profile = profileForAccount(
        await profileResponse.json(),
        accountId,
      );
      if (!profile) {
        return json({ error: "EPIC_PROFILE_UNAVAILABLE" }, 403);
      }

      // Never return or persist provider tokens. The Android client receives public identity only.
      return json({
        account_id: profile.accountId,
        displayName: profile.displayName,
      });
    } catch {
      // Provider errors and transport exceptions must not leak tokens or authorization codes.
      return json({ error: "EPIC_PROVIDER_UNAVAILABLE" }, 502);
    }
  };
}
