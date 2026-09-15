// Test-only entrypoint: never configured by wrangler.jsonc or exported by src/index.ts.
import worker from "../src/index";
export { DeviceState, PairingState, EnrollmentLedger, ProvisioningState } from "../src/index";

export default {
  async fetch(request: Request, env: Env, ctx: ExecutionContext): Promise<Response> {
    const url = new URL(request.url);
    if (url.pathname.startsWith("/__test/route/")) {
      return Response.json(await env.PROVISIONING.getByName(url.pathname.slice("/__test/route/".length)).route());
    }
    return worker.fetch(request, env, ctx);
  },
};
