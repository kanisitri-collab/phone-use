import type { OAuthHelpers } from "@cloudflare/workers-oauth-provider";

declare global {
  // The OAuth library injects this helper before calling its handlers.
  interface Env { OAUTH_PROVIDER: OAuthHelpers; CLOUDFLARE_API_TOKEN?: string }
}
