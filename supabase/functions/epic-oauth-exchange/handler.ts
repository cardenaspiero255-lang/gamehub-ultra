export type EpicOAuthDependencies = {
  env: (name: string) => string | undefined;
  fetcher: (input: RequestInfo | URL, init?: RequestInit) => Promise<Response>;
};

const TOKEN_ENDPOINT = "https://api.epicgames.dev/epic/oauth/v2/token";
const ACCOUNTS_ENDPOINT = "https://api.epicgames.dev/epic/id/v2/accounts";
const ACCOUNT_ID_PATTERN = /^[0-9a-f]{32}$/i;
const CLIENT_ID_PATTERN = /^[A-Za-z0-9._~-]{16,128}$/;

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
    !/[\s\u0000-\u001f\u007f]/.test(value);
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
    if (Number.isFinite(declaredLength) && declaredLength > 8192) {
      return json({ error: "INVALID_REQUEST" }, 413);
    }

    let payload: unknown;
    try {
      payload = await request.json();
    } catch {
      return json({ error: "INVALID_JSON" }, 400);
    }

    const code = payload !== null && typeof payload === "object"
      ? (payload as Record<string, unknown>).code
      : undefined;
    if (!validAuthorizationCode(code)) {
      return json({ error: "INVALID_AUTHORIZATION_CODE" }, 400);
    }

    // Configuration is sourced exclusively from server-side Edge Function secrets.
    const clientId = dependencies.env("EPIC_CLIENT_ID")?.trim() ?? "";
    const clientSecret = dependencies.env("EPIC_CLIENT_SECRET") ?? "";
    const redirectUri = dependencies.env("EPIC_REDIRECT_URI")?.trim() ?? "";
    const deploymentId = dependencies.env("EPIC_DEPLOYMENT_ID")?.trim() ?? "";
    if (
      !CLIENT_ID_PATTERN.test(clientId) ||
      !clientSecret ||
      clientSecret.length > 512 ||
      !redirectUri.startsWith("https://") ||
      !deploymentId
    ) {
      return json({ error: "EPIC_BACKEND_NOT_CONFIGURED" }, 503);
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

      const profile = profileForAccount(await profileResponse.json(), accountId);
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
