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

const configuredEnv = (name: string): string | undefined => ({
  EPIC_CLIENT_ID: "xyza7891lhxMVYGCON7LgnKZZ8HQGD5H",
  EPIC_CLIENT_SECRET: "server-only-secret",
  EPIC_REDIRECT_URI: "https://accounts.example.test/oauth/epic/callback",
  EPIC_DEPLOYMENT_ID: "deployment-123",
}[name]);

function request(body: unknown, method = "POST"): Request {
  return new Request("https://edge.example.test/epic-oauth-exchange", {
    method,
    headers: { "content-type": "application/json" },
    body: method === "POST" ? JSON.stringify(body) : undefined,
  });
}

Deno.test("Epic OAuth exchanges code server-side and returns profile metadata only", async () => {
  const calls: Array<{ url: string; init: RequestInit }> = [];
  const handler = createEpicOAuthHandler({
    env: configuredEnv,
    fetcher: async (input, init = {}) => {
      const url = String(input);
      calls.push({ url, init });
      if (url === "https://api.epicgames.dev/epic/oauth/v2/token") {
        return response({
          access_token: "sensitive-access-token",
          refresh_token: "sensitive-refresh-token",
          account_id: "0123456789abcdef0123456789abcdef",
          expires_in: 7200,
        });
      }
      if (url.startsWith("https://api.epicgames.dev/epic/id/v2/accounts?")) {
        return response([{
          accountId: "0123456789abcdef0123456789abcdef",
          displayName: "Epic Player",
        }]);
      }
      throw new Error("Unexpected provider URL: " + url);
    },
  });

  const result = await handler(request({ code: "one-time-authorization-code" }));
  const payload = await result.json();
  assert(result.status === 200, "expected successful exchange");
  assert(result.headers.get("cache-control") === "no-store", "response must not be cached");
  assert(payload.account_id === "0123456789abcdef0123456789abcdef", "account id mismatch");
  assert(payload.displayName === "Epic Player", "profile display name missing");
  assert(!JSON.stringify(payload).includes("sensitive-access-token"), "access token leaked");
  assert(!JSON.stringify(payload).includes("sensitive-refresh-token"), "refresh token leaked");
  assert(calls.length === 2, "expected token exchange and account profile lookup");

  const tokenCall = calls[0];
  assert(tokenCall.init.method === "POST", "token request must use POST");
  const headers = new Headers(tokenCall.init.headers);
  assert(headers.get("authorization")?.startsWith("Basic ") === true, "server Basic auth missing");
  assert(headers.get("authorization")?.includes("server-only-secret") === false, "secret sent in plaintext");
  const form = new URLSearchParams(String(tokenCall.init.body));
  assert(form.get("grant_type") === "authorization_code", "wrong grant type");
  assert(form.get("code") === "one-time-authorization-code", "authorization code missing");
  assert(form.get("redirect_uri") === "https://accounts.example.test/oauth/epic/callback", "untrusted redirect URI used");
  assert(form.get("deployment_id") === "deployment-123", "deployment id missing");
  assert(form.get("scope") === "basic_profile", "profile scope missing");

  const profileCall = calls[1];
  const profileHeaders = new Headers(profileCall.init.headers);
  assert(profileHeaders.get("authorization") === "Bearer sensitive-access-token", "profile request must use server-held access token");
});

Deno.test("Epic OAuth never trusts client-supplied client id or redirect URI", async () => {
  let tokenBody = "";
  const handler = createEpicOAuthHandler({
    env: configuredEnv,
    fetcher: async (input, init = {}) => {
      if (String(input).endsWith("/token")) {
        tokenBody = String(init.body);
        return response({
          access_token: "ephemeral",
          account_id: "0123456789abcdef0123456789abcdef",
        });
      }
      return response([{
        accountId: "0123456789abcdef0123456789abcdef",
        displayName: "Player",
      }]);
    },
  });

  const result = await handler(request({
    code: "one-time-authorization-code",
    clientId: "attacker-client-id",
    redirectUri: "https://attacker.example/callback",
  }));
  const form = new URLSearchParams(tokenBody);
  assert(result.status === 200, "valid code should be exchanged using server configuration");
  assert(form.get("redirect_uri") === configuredEnv("EPIC_REDIRECT_URI"), "request redirect overrode server configuration");
  assert(!tokenBody.includes("attacker.example"), "attacker redirect was forwarded");
});

Deno.test("Epic OAuth rejects non-POST methods and malformed or oversized codes", async () => {
  const handler = createEpicOAuthHandler({
    env: configuredEnv,
    fetcher: async () => { throw new Error("fetch must not run"); },
  });
  const get = await handler(request({}, "GET"));
  assert(get.status === 405, "non-POST request must be rejected");

  for (const code of ["", " code-with-space", "code\nwith-newline", "x".repeat(2049), 42]) {
    const result = await handler(request({ code }));
    assert(result.status === 400, "invalid authorization code must be rejected");
  }
});

Deno.test("Epic OAuth fails closed when server credentials are absent", async () => {
  let fetches = 0;
  const handler = createEpicOAuthHandler({
    env: (name) => name === "EPIC_CLIENT_ID" ? "valid-client-id-123456" : undefined,
    fetcher: async () => { fetches++; return response({}); },
  });
  const result = await handler(request({ code: "one-time-authorization-code" }));
  assert(result.status === 503, "missing server credentials must fail closed");
  assert(fetches === 0, "provider must not be called without server credentials");
});

Deno.test("Epic OAuth does not return an identity without matching consented profile data", async () => {
  let calls = 0;
  const handler = createEpicOAuthHandler({
    env: configuredEnv,
    fetcher: async (input) => {
      calls++;
      if (String(input).endsWith("/token")) {
        return response({
          access_token: "ephemeral",
          account_id: "0123456789abcdef0123456789abcdef",
        });
      }
      return response([]);
    },
  });
  const result = await handler(request({ code: "one-time-authorization-code" }));
  const payload = await result.json();
  assert(result.status === 403, "missing consented profile must be rejected");
  assert(payload.error === "EPIC_PROFILE_UNAVAILABLE", "wrong safe error code");
  assert(calls === 2, "profile lookup should be attempted");
});

Deno.test("Epic OAuth refuses malformed provider account identifiers", async () => {
  const handler = createEpicOAuthHandler({
    env: configuredEnv,
    fetcher: async (input) => String(input).endsWith("/token")
      ? response({ access_token: "ephemeral", account_id: "nickname" })
      : response([]),
  });
  const result = await handler(request({ code: "one-time-authorization-code" }));
  assert(result.status === 502, "malformed provider identity must fail closed");
});
