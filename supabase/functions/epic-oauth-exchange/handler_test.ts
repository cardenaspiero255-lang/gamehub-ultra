import { createEpicOAuthHandler } from "./handler.ts";

function assert(condition: unknown, message: string): asserts condition {
  if (!condition) throw new Error(message);
}

function response(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "content-type": "application/json" },
  });
}

const validState =
  "abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789";
const accountId = "0123456789abcdef0123456789abcdef";
const supabaseUrl = "https://project.supabase.co";
const serviceRoleKey = "server-only-supabase-service-role-key";

const configuredEnv = (name: string): string | undefined => ({
  EPIC_CLIENT_ID: "xyza7891lhxMVYGCON7LgnKZZ8HQGD5H",
  EPIC_CLIENT_SECRET: "server-only-secret",
  EPIC_REDIRECT_URI:
    "https://upkmszocqiqslrxuxevx.supabase.co/functions/v1/epic-oauth-exchange",
  EPIC_DEPLOYMENT_ID: "deployment-123",
  SUPABASE_URL: supabaseUrl,
  SUPABASE_SERVICE_ROLE_KEY: serviceRoleKey,
}[name]);

function request(body: unknown, method = "POST"): Request {
  return new Request("https://edge.example.test/epic-oauth-exchange", {
    method,
    headers: { "content-type": "application/json" },
    body: method === "POST" ? JSON.stringify(body) : undefined,
  });
}

function consumeResponse(consumed = true): Response {
  return response(consumed);
}

Deno.test(
  "Epic OAuth registers a one-time state hash with a bounded expiry",
  async () => {
    const calls: Array<{ url: string; init: RequestInit }> = [];
    const handler = createEpicOAuthHandler({
      env: configuredEnv,
      fetcher: (input, init = {}) => {
        const url = String(input);
        calls.push({ url, init });
        if (url.endsWith("/rpc/consume_epic_oauth_begin_quota")) {
          return Promise.resolve(response(true));
        }
        return Promise.resolve(response({}, 201));
      },
    });

    const result = await handler(
      request({ action: "begin", state: validState }),
    );
    const payload = await result.json();
    assert(result.status === 200, "state registration should succeed");
    assert(
      payload.state_accepted === true,
      "state registration was not confirmed",
    );
    assert(
      payload.expires_in === 600,
      "state expiry must be bounded to ten minutes",
    );
    const insert = calls.find((call) =>
      call.url === supabaseUrl + "/rest/v1/epic_oauth_states" &&
      call.init.method === "POST"
    );
    assert(insert !== undefined, "state hash was not persisted");
    const headers = new Headers(insert.init.headers);
    assert(
      headers.get("authorization") === "Bearer " + serviceRoleKey,
      "service role credential must be server-side",
    );
    const record = JSON.parse(String(insert.init.body));
    assert(
      /^[0-9a-f]{64}$/.test(record.state_hash),
      "state hash must be SHA-256 hex",
    );
    assert(
      record.state_hash !== validState,
      "raw OAuth state must not be persisted",
    );
    assert(
      !JSON.stringify(payload).includes(serviceRoleKey),
      "service role key must not be returned",
    );
  },
);

Deno.test(
  "Epic OAuth consumes the exact registered state before token exchange",
  async () => {
    const calls: Array<{ url: string; init: RequestInit }> = [];
    const handler = createEpicOAuthHandler({
      env: configuredEnv,
      fetcher: (input, init = {}) => {
        const url = String(input);
        calls.push({ url, init });
        if (url === supabaseUrl + "/rest/v1/rpc/consume_epic_oauth_state") {
          return Promise.resolve(consumeResponse(true));
        }
        if (url === "https://api.epicgames.dev/epic/oauth/v2/token") {
          return Promise.resolve(
            response({
              access_token: "sensitive-access-token",
              refresh_token: "sensitive-refresh-token",
              account_id: accountId,
              expires_in: 7200,
            }),
          );
        }
        if (url.startsWith("https://api.epicgames.dev/epic/id/v2/accounts?")) {
          return Promise.resolve(
            response([{ accountId, displayName: "Epic Player" }]),
          );
        }
        throw new Error("Unexpected provider URL");
      },
    });

    const result = await handler(
      request({
        action: "exchange",
        code: "one-time-authorization-code",
        state: validState,
      }),
    );
    const payload = await result.json();
    assert(result.status === 200, "expected successful exchange");
    assert(
      result.headers.get("cache-control")?.includes("no-store") === true,
      "response must not be cached",
    );
    assert(payload.account_id === accountId, "account id mismatch");
    assert(
      payload.displayName === "Epic Player",
      "profile display name missing",
    );
    assert(
      !JSON.stringify(payload).includes("sensitive-access-token"),
      "access token leaked",
    );
    assert(
      !JSON.stringify(payload).includes("sensitive-refresh-token"),
      "refresh token leaked",
    );

    const consumeCall = calls[0];
    const consumeBody = JSON.parse(String(consumeCall.init.body));
    const digest = await crypto.subtle.digest(
      "SHA-256",
      new TextEncoder().encode(validState),
    );
    const expectedHash = Array.from(new Uint8Array(digest))
      .map((byte) => byte.toString(16).padStart(2, "0"))
      .join("");
    assert(
      consumeBody.p_state_hash === expectedHash,
      "exact state hash must be atomically consumed before Epic is called",
    );
    assert(
      calls.length === 3,
      "expected state consume, token exchange and profile lookup",
    );

    const tokenCall = calls[1];
    assert(tokenCall.init.method === "POST", "token request must use POST");
    const headers = new Headers(tokenCall.init.headers);
    assert(
      headers.get("authorization")?.startsWith("Basic ") === true,
      "server Basic auth missing",
    );
    assert(
      headers.get("authorization")?.includes("server-only-secret") === false,
      "secret sent in plaintext",
    );
    const form = new URLSearchParams(String(tokenCall.init.body));
    assert(form.get("grant_type") === "authorization_code", "wrong grant type");
    assert(
      form.get("code") === "one-time-authorization-code",
      "authorization code missing",
    );
    assert(
      form.get("redirect_uri") ===
        "https://upkmszocqiqslrxuxevx.supabase.co/functions/v1/epic-oauth-exchange",
      "untrusted redirect URI used",
    );
    assert(
      form.get("deployment_id") === "deployment-123",
      "deployment id missing",
    );
    assert(form.get("scope") === "basic_profile", "profile scope missing");

    const profileCall = calls[2];
    const profileHeaders = new Headers(profileCall.init.headers);
    assert(
      profileHeaders.get("authorization") === "Bearer sensitive-access-token",
      "profile request must use server-held access token",
    );
  },
);

Deno.test(
  "Epic OAuth rejects an expired, unknown or replayed state",
  async () => {
    let providerCalls = 0;
    const handler = createEpicOAuthHandler({
      env: configuredEnv,
      fetcher: () => {
        providerCalls++;
        return Promise.resolve(consumeResponse(false));
      },
    });
    const result = await handler(
      request({
        action: "exchange",
        code: "one-time-authorization-code",
        state: validState,
      }),
    );
    assert(result.status === 400, "unknown or replayed state must be rejected");
    assert(
      providerCalls === 1,
      "Epic provider must not be called for unknown state",
    );
  },
);

Deno.test(
  "Epic OAuth rejects client-supplied client ID and redirect URI",
  async () => {
    const calls: Array<{ url: string; init: RequestInit }> = [];
    const handler = createEpicOAuthHandler({
      env: configuredEnv,
      fetcher: (input, init = {}) => {
        const url = String(input);
        calls.push({ url, init });
        if (url.endsWith("/rpc/consume_epic_oauth_state")) {
          return Promise.resolve(consumeResponse(true));
        }
        if (url.endsWith("/token")) {
          return Promise.resolve(
            response({ access_token: "ephemeral", account_id: accountId }),
          );
        }
        return Promise.resolve(
          response([{ accountId, displayName: "Player" }]),
        );
      },
    });

    const result = await handler(
      request({
        action: "exchange",
        code: "one-time-authorization-code",
        state: validState,
        clientId: "attacker-client-id",
        redirectUri: "https://attacker.example/callback",
      }),
    );
    const tokenCall = calls.find((call) => call.url.endsWith("/token"));
    const form = new URLSearchParams(String(tokenCall?.init.body));
    assert(
      result.status === 200,
      "valid code should be exchanged using server configuration",
    );
    assert(
      form.get("redirect_uri") === configuredEnv("EPIC_REDIRECT_URI"),
      "request redirect overrode server configuration",
    );
    assert(
      !String(tokenCall?.init.body).includes("attacker.example"),
      "attacker redirect was forwarded",
    );
  },
);

Deno.test(
  "Epic OAuth rejects non-POST methods and malformed or oversized codes",
  async () => {
    const handler = createEpicOAuthHandler({
      env: configuredEnv,
      fetcher: () => {
        return Promise.reject(new Error("fetch must not run"));
      },
    });
    const get = await handler(request({}, "GET"));
    assert(get.status === 405, "non-POST request must be rejected");

    for (
      const code of [
        "",
        " code-with-space",
        "code\nwith-newline",
        "x".repeat(2049),
        42,
      ]
    ) {
      const result = await handler(
        request({ action: "exchange", code, state: validState }),
      );
      assert(
        result.status === 400,
        "invalid authorization code must be rejected",
      );
    }
  },
);

Deno.test(
  "Epic OAuth fails closed when server credentials are absent",
  async () => {
    let fetches = 0;
    const handler = createEpicOAuthHandler({
      env: (name) => {
        if (name === "SUPABASE_URL") return supabaseUrl;
        if (name === "SUPABASE_SERVICE_ROLE_KEY") return serviceRoleKey;
        return undefined;
      },
      fetcher: () => {
        fetches++;
        return Promise.resolve(response({}));
      },
    });
    const result = await handler(
      request({
        action: "exchange",
        code: "one-time-authorization-code",
        state: validState,
      }),
    );
    assert(
      result.status === 503,
      "missing server credentials must fail closed",
    );
    assert(
      fetches === 0,
      "provider must not be called without server credentials",
    );
  },
);

Deno.test(
  "Epic OAuth returns no identity without a consented profile",
  async () => {
    let calls = 0;
    const handler = createEpicOAuthHandler({
      env: configuredEnv,
      fetcher: (input) => {
        calls++;
        if (String(input).endsWith("/rpc/consume_epic_oauth_state")) {
          return Promise.resolve(consumeResponse(true));
        }
        if (String(input).endsWith("/token")) {
          return Promise.resolve(
            response({ access_token: "ephemeral", account_id: accountId }),
          );
        }
        return Promise.resolve(response([]));
      },
    });
    const result = await handler(
      request({
        action: "exchange",
        code: "one-time-authorization-code",
        state: validState,
      }),
    );
    const payload = await result.json();
    assert(result.status === 403, "missing consented profile must be rejected");
    assert(
      payload.error === "EPIC_PROFILE_UNAVAILABLE",
      "wrong safe error code",
    );
    assert(calls === 3, "state consume and provider calls should be attempted");
  },
);

Deno.test(
  "Epic OAuth refuses malformed provider account identifiers",
  async () => {
    const handler = createEpicOAuthHandler({
      env: configuredEnv,
      fetcher: (input) => {
        if (String(input).endsWith("/rpc/consume_epic_oauth_state")) {
          return Promise.resolve(consumeResponse(true));
        }
        return Promise.resolve(
          response({ access_token: "ephemeral", account_id: "nickname" }),
        );
      },
    });
    const result = await handler(
      request({
        action: "exchange",
        code: "one-time-authorization-code",
        state: validState,
      }),
    );
    assert(
      result.status === 502,
      "malformed provider identity must fail closed",
    );
  },
);

Deno.test(
  "Epic OAuth enforces the request-body limit when Content-Length is absent",
  async () => {
    let fetches = 0;
    const handler = createEpicOAuthHandler({
      env: configuredEnv,
      fetcher: () => {
        fetches++;
        return Promise.resolve(response({}, 201));
      },
    });
    const oversizedPayload = JSON.stringify({
      action: "begin",
      state: validState,
      padding: "x".repeat(9000),
    });
    const oversizedRequest = new Request(
      "https://edge.example.test/epic-oauth-exchange",
      {
        method: "POST",
        headers: { "content-type": "application/json" },
        body: oversizedPayload,
      },
    );

    assert(
      oversizedRequest.headers.get("content-length") === null,
      "regression must exercise a streamed request without Content-Length",
    );
    const result = await handler(oversizedRequest);
    assert(result.status === 413, "oversized request body must be rejected");
    assert(
      fetches === 0,
      "oversized request must be rejected before any state-store side effect",
    );
  },
);

Deno.test(
  "Epic OAuth rate-limits begin requests by trusted client IP before state writes",
  async () => {
    const calls: Array<{ url: string; init: RequestInit }> = [];
    const clientIp = "203.0.113.42";
    const handler = createEpicOAuthHandler({
      env: configuredEnv,
      fetcher: (input, init = {}) => {
        const url = String(input);
        calls.push({ url, init });
        if (url.endsWith("/rpc/consume_epic_oauth_begin_quota")) {
          return Promise.resolve(response(false));
        }
        return Promise.resolve(response({}, 201));
      },
    });
    const beginRequest = new Request(
      "https://edge.example.test/epic-oauth-exchange",
      {
        method: "POST",
        headers: {
          "content-type": "application/json",
          "cf-connecting-ip": clientIp,
          "x-forwarded-for": "198.51.100.77",
        },
        body: JSON.stringify({ action: "begin", state: validState }),
      },
    );

    const result = await handler(beginRequest);
    const payload = await result.json();
    assert(
      result.status === 429,
      "rate-limited state registration must return 429",
    );
    assert(
      payload.error === "OAUTH_RATE_LIMITED",
      "rate-limited registration must return a stable error code",
    );
    assert(
      calls.length === 1 &&
        calls[0].url ===
          supabaseUrl + "/rest/v1/rpc/consume_epic_oauth_begin_quota",
      "rate limit must run before cleanup or state insertion",
    );

    const hmacKey = await crypto.subtle.importKey(
      "raw",
      new TextEncoder().encode(serviceRoleKey),
      { name: "HMAC", hash: "SHA-256" },
      false,
      ["sign"],
    );
    const digest = await crypto.subtle.sign(
      "HMAC",
      hmacKey,
      new TextEncoder().encode("epic-oauth-begin:" + clientIp.toLowerCase()),
    );
    const expectedClientKey = Array.from(new Uint8Array(digest))
      .map((byte) => byte.toString(16).padStart(2, "0"))
      .join("");
    const rpcPayload = JSON.parse(String(calls[0].init.body));
    assert(
      rpcPayload.p_client_key === expectedClientKey,
      "quota key must be a hash of the trusted CF client IP, not X-Forwarded-For",
    );
    const rpcHeaders = new Headers(calls[0].init.headers);
    assert(
      rpcHeaders.get("authorization") === "Bearer " + serviceRoleKey,
      "quota RPC must use the server-only service role",
    );
  },
);

Deno.test(
  "Epic OAuth fails closed when the begin quota service is unavailable",
  async () => {
    const calls: string[] = [];
    const handler = createEpicOAuthHandler({
      env: configuredEnv,
      fetcher: (input) => {
        calls.push(String(input));
        return Promise.reject(new Error("quota service unavailable"));
      },
    });

    const beginRequest = new Request(
      "https://edge.example.test/epic-oauth-exchange",
      {
        method: "POST",
        headers: {
          "content-type": "application/json",
          "cf-connecting-ip": "203.0.113.43",
        },
        body: JSON.stringify({ action: "begin", state: validState }),
      },
    );
    const result = await handler(beginRequest);
    const payload = await result.json();

    assert(
      result.status === 503,
      "quota backend failure must fail closed with 503",
    );
    assert(
      payload.error === "OAUTH_RATE_LIMIT_UNAVAILABLE",
      "quota backend failure must expose a stable non-sensitive error",
    );
    assert(
      calls.length === 1 &&
        calls[0].endsWith("/rpc/consume_epic_oauth_begin_quota"),
      "state cleanup and insertion must not run when quota cannot be checked",
    );
  },
);
