# CAR-58 — Epic Integration 2.0: supported OAuth account linking

## Implemented client contract

- GameHub opens Epic's documented authorization endpoint: `https://www.epicgames.com/id/authorize`.
- The authorization request uses the project's own OAuth client ID, the exact HTTPS redirect registered to that client, `response_type=code`, `scope=basic_profile`, and a fresh cryptographically random 64-character hexadecimal `state`.
- The Android callback parser accepts exactly one code and one matching state on the configured redirect. Foreign origins, fragments, provider errors, duplicate parameters, blank codes and malformed values are rejected.
- Epic client IDs are opaque alphanumeric identifiers; they are not assumed to be 32-character hexadecimal values.
- Before opening Epic, Android registers its random OAuth state with the HTTPS Supabase Edge Function. The server stores only the SHA-256 hash with a ten-minute expiry; the raw state remains in the Activity.
- Android sends the one-time code and matching state to the project's HTTPS Supabase Edge Function. The server atomically consumes the matching, unexpired state before contacting Epic, so unknown, expired and replayed states are rejected. Android does not send a client secret, access token or refresh token.
- The Edge Function exchanges the code with Epic using the client ID and client secret stored only as server-side Supabase Function secrets. It resolves the consented account profile using the access token in server memory, then returns only `account_id` and `displayName`.
- Tokens and authorization codes are not logged, persisted, returned to Android, or written to the local library. The client checks the authenticated account ID against the selected account before updating account metadata.
- Existing cached game metadata is not deleted or replaced by an OAuth identity refresh.

## Required owner configuration

### Epic Developer Portal

Create an owned Epic Account Services OAuth client in the [Epic Developer Portal](https://dev.epicgames.com/portal/). Register this exact HTTPS redirect URI (no trailing slash):

`https://upkmszocqiqslrxuxevx.supabase.co/functions/v1/epic-oauth-exchange`

The Android Epic WebView intercepts this exact origin and path before navigation, validates the returned `state` and single-use `code`, then posts the code to the same Edge Function for server-side exchange. Do not add query parameters or a trailing slash to the registered redirect. Enable the Basic Profile permission, complete applicable consent/review requirements, and obtain the client ID, client secret and deployment ID.

The client ID is public configuration. The client secret is a credential and must never be committed or placed in Android, GitHub Actions variables, Gradle properties, logs, or chat.

### Supabase migration and Edge Function secrets

Apply migrations `supabase/migrations/20261208190000_epic_oauth_states.sql` and `supabase/migrations/20261216100000_epic_oauth_begin_rate_limit.sql` before deploying the function. They create the private one-time state store and the hashed per-client quota table, enable RLS, revoke client-role access, and expose only service-role RPCs for state consumption and quota enforcement.

The public `begin` action is limited to 10 registrations per client IP in a fixed 60-second window anchored to the first request in that window. The Edge Function computes an HMAC-SHA-256 of the `cf-connecting-ip` ingress header using the existing server-only Supabase service-role key before sending the key to the database. This prevents offline dictionary recovery of IP addresses from the quota table; it deliberately does not trust caller-supplied `x-forwarded-for`. Missing or malformed IP metadata shares a fail-closed fallback bucket. The quota RPC runs before cleanup or insertion of an OAuth state. If the quota service cannot be checked, the function returns `503` and creates no state record; an exhausted quota returns `429`. The database counter saturates at the rejected value, uses an atomic upsert for concurrent requests, and opportunistically removes at most 100 stale buckets per request.

Deploy only the `epic-oauth-exchange` function after adding these secrets to the Supabase project's Edge Function secrets:

| Secret | Value |
| --- | --- |
| `EPIC_CLIENT_ID` | The owned Epic OAuth client ID |
| `EPIC_CLIENT_SECRET` | The client secret from Epic Developer Portal |
| `EPIC_REDIRECT_URI` | `https://upkmszocqiqslrxuxevx.supabase.co/functions/v1/epic-oauth-exchange` |
| `EPIC_DEPLOYMENT_ID` | The Epic deployment configured for this application |

`SUPABASE_URL` and `SUPABASE_SERVICE_ROLE_KEY` are runtime-provided Supabase environment variables; do not try to create custom secrets with the reserved `SUPABASE_` prefix. Only the four `EPIC_*` values in the table are owner-managed Edge Function secrets.

The function URL is also the exact Epic HTTPS redirect URI and the Android backend endpoint:

`https://upkmszocqiqslrxuxevx.supabase.co/functions/v1/epic-oauth-exchange`

The Epic callback is intercepted inside the native WebView; the Edge Function itself continues to accept only the app's authenticated-by-single-use-state JSON `POST` actions (`begin` and `exchange`). A normal external browser is not a supported callback client.

The handler enforces an 8 KiB request-body limit by counting streamed bytes and cancelling the stream as soon as the limit is crossed; `Content-Length` is only an early-rejection hint and is never trusted as the sole size check. Malformed JSON and invalid UTF-8 are rejected before any state-store or Epic provider operation. A regression test covers an oversized JSON body without a `Content-Length` header.

The function is configured with `verify_jwt = false` because the native client does not have a Supabase user JWT. This is a narrowly reviewed exception: the function accepts only POST requests, registers a 64-character random OAuth state hash with a ten-minute expiry, atomically consumes that state once, rejects replayed/unknown/expired states, validates a bounded authorization code, reads Epic credentials only from server-side secrets, exchanges the code against Epic's official token endpoint, resolves the consented profile, returns no tokens, and sets `Cache-Control: no-store`. The deployment contract explicitly allows only two `verify_jwt = false` functions: this state-guarded OAuth endpoint and the separately HMAC-authenticated CAR webhook. Any other function configured without JWT verification fails the contract.

### GitHub Actions build configuration

Set these repository **variables** (not secrets), using the same values configured in Epic and Supabase:

| Variable | Purpose |
| --- | --- |
| `EPIC_AUTH_BACKEND_URL` | Full Supabase Edge Function URL shown above |
| `EPIC_OAUTH_CLIENT_ID` | Owned Epic client ID |
| `EPIC_OAUTH_REDIRECT_URI` | `https://upkmszocqiqslrxuxevx.supabase.co/functions/v1/epic-oauth-exchange` |

The existing `SUPABASE_URL` and `SUPABASE_PUBLISHABLE_KEY` build secrets are used to identify the Supabase project request. The Edge Function secrets must be configured separately in Supabase; GitHub Actions must not receive the Epic client secret.

The Android build now defaults `EPIC_AUTH_BACKEND_URL` and `EPIC_OAUTH_REDIRECT_URI` to the exact Supabase endpoint shown above; setting the matching GitHub variables explicitly is still recommended so CI configuration is auditable. `EPIC_OAUTH_CLIENT_ID` remains owner-provided and is required for login. Without a real Epic client ID and the server-side Epic secrets, the connector fails closed. No fake client ID, launcher credential, private redirect, or embedded Epic secret is used.

## Explicit library-access boundary

This CAR now links and verifies an Epic Account Services identity. **It does not claim to import the user's entire Epic Games Store purchase library.**

Epic's official Auth `basic_profile` scope provides account profile information; it is not a general permission to enumerate all EGS purchases. Epic's Ecom APIs are intended for ownership/entitlement checks for a developer's own configured product and require Epic Games Store onboarding plus Ecom enabled in the applicable client policy. The previous `library-service.live.use1a.on.epicgames.com` endpoint is not in Epic's documented Web API reference; it has been removed from the client implementation and must not be reintroduced as a supported public API.

Full global EGS library import remains out of scope until Epic provides explicit supported API access and the corresponding approval/permissions for this use case. Cached data from older builds is retained and labelled as unverified or stale; a recent cache timestamp never proves a live Epic session.

## Validation and release requirements

- Run the Deno format, lint and unit tests for the new Edge Function.
- Run Android Build, lint, unit-test shards, JaCoCo aggregation and the CAR-29 patch coverage gate on the exact final commit.
- Preserve all CAR-29 checks and privileged review requirements. Do not merge with failing checks or unresolved security threads.
- Physical validation remains deferred to the single campaign after CAR-69, as recorded in issue #250. This does not certify a real Epic account login without the owner-provided Epic and Supabase configuration.

## Official references

- [Epic Account Services — Get Started](https://dev.epicgames.com/docs/epic-online-services/accounts-and-social/eos-epic-account-services/getting-started)
- [Epic Auth Web APIs](https://dev.epicgames.com/docs/web-api-ref/authentication)
- [Epic Ecom Web APIs](https://dev.epicgames.com/docs/web-api-ref/ecom-web-apis)
- [Epic EOS Web API introduction](https://dev.epicgames.com/docs/web-api-ref/introduction)
