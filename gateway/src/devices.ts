import { fields, hash, HttpError, json, objectBody, secret, stringField } from "./http";
import { managedConfig, provisionForDevice, provisionForTicket } from "./provisioner";

export async function enroll(request: Request, env: Env): Promise<Response> {
  const body = await objectBody(request);
  if (env.PROVISIONER_MODE === "cloudflare") return enrollManaged(body, env);
  fields(body, ["enrollment_ticket"]);
  const target = provisionForTicket(env, await hash(stringField(body, "enrollment_ticket")));
  if (!target) throw new HttpError(403, "invalid_enrollment_ticket", "The local enrollment ticket is invalid.");
  const credential = secret();
  if (!await env.DEVICES.getByName(target.deviceId).enroll(await hash(credential))) {
    throw new HttpError(409, "already_enrolled", "This local enrollment ticket has already been consumed.");
  }
  return json({ device_id: target.deviceId, device_credential: credential, provisioning: "operator_configured_local_fixture" }, 201);
}

async function enrollManaged(body: Record<string, unknown>, env: Env): Promise<Response> {
  fields(body, ["enrollment_ticket", "installation_id", "device_credential", "native_bearer", "native_port"]);
  const config = managedConfig(env);
  const deviceId = stringField(body, "installation_id", 36);
  const credential = stringField(body, "device_credential", 43);
  const nativeBearer = stringField(body, "native_bearer", 4096);
  if (!/^[a-f0-9]{8}-[a-f0-9]{4}-4[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}$/.test(deviceId) || !/^[a-zA-Z0-9_-]{43}$/.test(credential) ||
      !/^[\x21-\x7e]{32,4096}$/.test(nativeBearer) || typeof body.native_port !== "number" || !Number.isInteger(body.native_port) || body.native_port < 1 || body.native_port > 65535) {
    throw new HttpError(400, "invalid_field", "Use a persisted UUID v4, independent 32-byte possession credential, current enabled native bearer, and native port.");
  }
  if (credential === nativeBearer) throw new HttpError(400, "invalid_field", "The device possession credential must be independent of native authentication.");
  const credentialHash = await hash(credential);
  const ticketHash = await hash(stringField(body, "enrollment_ticket"));
  const reserved = await env.ENROLLMENTS.getByName(config.accountId).reserve({ deviceId, credentialHash, ticketHash });
  if (reserved === "invalid_ticket") throw new HttpError(403, "invalid_enrollment_ticket", "The enrollment ticket is invalid or expired.");
  if (reserved === "conflict") throw new HttpError(409, "enrollment_conflict", "This ticket or installation is already bound to a different enrollment.");
  if (reserved === "capacity") throw new HttpError(503, "enrollment_capacity_reached", "The operator has paused new infrastructure allocations. Existing phone capabilities remain available.");
  if (!await env.DEVICES.getByName(deviceId).enrollOrResume(credentialHash)) throw new HttpError(401, "invalid_device_credential", "This installation was revoked or belongs to a different credential.");
  const result = await env.PROVISIONING.getByName(deviceId).provision({ deviceId, credentialHash, ticketHash, nativeBearer, nativePort: body.native_port });
  if (!result.ok) {
    const response = json({ error: result.error, message: result.message }, result.status);
    if (result.status === 202) response.headers.set("Retry-After", "2");
    return response;
  }
  return json({ device_id: deviceId, device_credential: credential, provisioning: "cloudflare", tunnel: result.tunnel }, 201);
}

async function deviceProof(request: Request, expectedId?: string) {
  const match = /^Device ([a-zA-Z0-9_-]{1,100})\.([a-zA-Z0-9_-]{43})$/.exec(request.headers.get("Authorization") ?? "");
  if (!match?.[1] || !match[2] || (expectedId !== undefined && expectedId !== match[1])) {
    throw new HttpError(401, "invalid_device_credential", "A matching device possession credential is required.");
  }
  const deviceId = match[1];
  const credentialHash = await hash(match[2]);
  return { deviceId, credentialHash };
}

export async function authenticateDevice(request: Request, env: Env, expectedId?: string) {
  const { deviceId, credentialHash } = await deviceProof(request, expectedId);
  if (env.PROVISIONER_MODE === "local" && !await provisionForDevice(env, deviceId)) throw new HttpError(401, "invalid_device_credential", "Device is not provisioned.");
  const stub = env.DEVICES.getByName(deviceId);
  const record = await stub.authenticate(credentialHash);
  if (!record) throw new HttpError(401, "invalid_device_credential", "The device credential is invalid or revoked.");
  return { deviceId, credentialHash, record, stub };
}

export async function deviceRoute(request: Request, env: Env, deviceId: string, operation: string): Promise<Response> {
  // The sole operation accepting an already-revoked proof, so a lost success can be retried.
  if (operation === "revoke" && request.method === "POST") {
    const proof = await deviceProof(request, deviceId);
    fields(await objectBody(request), []);
    if (!await env.DEVICES.getByName(deviceId).revoke(proof.credentialHash)) throw new HttpError(401, "invalid_device_credential", "The device credential is invalid.");
    return json({ revoked: true });
  }
  const device = await authenticateDevice(request, env, deviceId);
  if (operation === "grants" && request.method === "GET") {
    return json({ grants: await device.stub.listBindings(device.credentialHash) });
  }
  if (request.method !== "POST") throw new HttpError(405, "method_not_allowed", "Use POST.");
  const body = await objectBody(request);
  if (operation === "availability") {
    fields(body, ["available"]);
    if (typeof body.available !== "boolean") throw new HttpError(400, "invalid_field", "available must be boolean.");
    if (!await device.stub.setAvailability(device.credentialHash, body.available)) throw new HttpError(401, "invalid_device_credential", "Device was revoked.");
    return json({ available: body.available });
  }
  if (operation === "revoke-grant") {
    fields(body, ["binding_id"]);
    const bindingId = stringField(body, "binding_id", 100);
    if (!await device.stub.revokeBinding(device.credentialHash, bindingId)) throw new HttpError(404, "grant_not_found", "No matching device grant.");
    return json({ revoked: true, binding_id: bindingId });
  }
  throw new HttpError(404, "not_found", "Unknown device operation.");
}
