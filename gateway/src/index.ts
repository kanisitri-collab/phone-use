import { OAuthError, OAuthProvider } from "@cloudflare/workers-oauth-provider";
import { WorkerEntrypoint } from "cloudflare:workers";
import { beginAuthorization, pairingRoute } from "./authorization";
import { deviceRoute, enroll } from "./devices";
import { errorResponse, HttpError, json, limitedText } from "./http";
import { publicOrigin } from "./provisioner";
import { phoneViewer } from "./phone-viewer";
import { forwardMcp } from "./transport";
import { grantProps, type GrantProps } from "./types";

export { DeviceState, PairingState } from "./state";
export { EnrollmentLedger, ProvisioningState } from "./provisioning-state";

class McpHandler extends WorkerEntrypoint<Env, GrantProps> {
  async fetch(request: Request): Promise<Response> {
    const props = grantProps(this.ctx.props);
    if (!props?.scopes.includes("mcp")) return json({ error: "insufficient_scope", outcome: "not_sent" }, 403);
    return forwardMcp(request, this.env, props);
  }
}

const defaultHandler: ExportedHandler<Env> = {
  async fetch(request, env) {
    const path = new URL(request.url).pathname;
    if (path === "/health" && request.method === "GET") return json({ status: "healthy", version: "0.1.0", provisioner: env.PROVISIONER_MODE });
    if (path === "/devices/enroll" && request.method === "POST") return enroll(request, env);
    if (path === "/authorize" && request.method === "GET") return beginAuthorization(request, env);
    const pairing = /^\/pairings\/([a-f0-9-]{36})\/(details|approve|status|complete)$/.exec(path);
    if (pairing?.[1] && pairing[2]) return pairingRoute(request, env, pairing[1], pairing[2]);
    const device = /^\/devices\/([a-zA-Z0-9_-]{1,100})\/(availability|revoke|grants|revoke-grant)$/.exec(path);
    if (device?.[1] && device[2]) return deviceRoute(request, env, device[1], device[2]);
    return json({ error: "not_found" }, 404);
  },
};

export default {
  async fetch(request, env, ctx): Promise<Response> {
    try {
      const origin = publicOrigin(env);
      const url = new URL(request.url);
      if (url.origin !== origin) throw new HttpError(400, "origin_mismatch", "Use the configured gateway origin.");
      if (url.href.length > 16_384) throw new HttpError(414, "url_too_long", "Request URL is too long.");
      if (url.pathname === "/phone-viewer" || url.pathname.startsWith("/phone-viewer/")) return await phoneViewer(request, env);
      if (["/oauth/register", "/oauth/token"].includes(url.pathname) && request.method === "POST") {
        const body = await limitedText(request, 16 * 1024);
        request = new Request(request, { body });
      }
      // Per-request closure captures only this request's Env; no cross-request mutable state.
      const provider = new OAuthProvider<Env>({
        apiRoute: "/mcp", apiHandler: McpHandler, defaultHandler,
        authorizeEndpoint: `${origin}/authorize`, tokenEndpoint: `${origin}/oauth/token`, clientRegistrationEndpoint: `${origin}/oauth/register`,
        resourceMetadata: { resource: `${origin}/mcp`, scopes_supported: ["mcp"], resource_name: "Phone Use" },
        scopesSupported: ["mcp", "offline_access"], allowPlainPKCE: false, allowImplicitFlow: false, clientIdMetadataDocumentEnabled: false,
        accessTokenTTL: 3600, refreshTokenTTL: 30 * 24 * 3600,
        tokenExchangeCallback: async (options) => {
          const props = grantProps(options.props);
          if (!props || options.userId !== props.deviceId || await env.DEVICES.getByName(props.deviceId).checkBinding(props.bindingId, props.epoch) === "revoked") {
            throw new OAuthError("invalid_grant", { description: "The device grant has been revoked." });
          }
          return { accessTokenProps: { ...props, scopes: options.requestedScope } };
        },
        // Library default errors may contain client-provided text; do not log it.
        onError: () => undefined,
      });
      return await provider.fetch(request, env, ctx);
    } catch (error) {
      if (!(error instanceof HttpError)) {
        console.error({ event: "gateway_failure", type: error instanceof Error ? error.name : "unknown", frames: error instanceof Error ? error.stack?.split("\n").slice(1, 5) : undefined });
      }
      return errorResponse(error);
    }
  },
} satisfies ExportedHandler<Env>;
