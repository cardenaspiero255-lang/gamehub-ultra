import { createEpicOAuthHandler } from "./handler.ts";

Deno.serve(createEpicOAuthHandler({
  env: (name) => Deno.env.get(name),
  fetcher: fetch,
}));
