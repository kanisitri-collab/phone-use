import { equalHash, HttpError } from "./http";
import type { ManagedConfig } from "./managed-types";
import type { ProvisionedDevice } from "./types";

export function publicOrigin(env: Env): string {
  const url = new URL(env.PUBLIC_ORIGIN);
  if (url.origin !== env.PUBLIC_ORIGIN || url.username || url.password) throw new HttpError(503, "invalid_configuration", "The gateway origin is not configured.");
  if (url.protocol !== "https:" && !(url.protocol === "http:" && ["127.0.0.1", "localhost", "[::1]"].includes(url.hostname))) {
    throw new HttpError(503, "invalid_configuration", "Use a pinned HTTPS origin, or HTTP on loopback for local development.");
  }
  if (!["local", "cloudflare"].includes(env.PROVISIONER_MODE)) throw new HttpError(503, "invalid_configuration", "Unknown provisioner mode.");
  return url.origin;
}

export function provisionedDevices(env: Env): ProvisionedDevice[] {
  publicOrigin(env);
  let raw: unknown;
  try { raw = JSON.parse(env.LOCAL_PROVISIONING_JSON); }
  catch { throw new HttpError(503, "invalid_configuration", "Invalid local provisioner JSON."); }
  if (!Array.isArray(raw)) throw new HttpError(503, "invalid_configuration", "Invalid local provisioner configuration.");
  const devices: ProvisionedDevice[] = [];
  const ids = new Set<string>();
  const tickets = new Set<string>();
  for (const value of raw) {
    if (!value || typeof value !== "object") throw new HttpError(503, "invalid_configuration", "Invalid local device configuration.");
    const record = value as Record<string, unknown>;
    if (typeof record.deviceId !== "string" || !/^[a-zA-Z0-9_-]{1,100}$/.test(record.deviceId) ||
        typeof record.ticketHash !== "string" || !/^[a-f0-9]{64}$/.test(record.ticketHash) ||
        typeof record.mcpUrl !== "string" || typeof record.nativeBearer !== "string" || record.nativeBearer.length < 32 ||
        ids.has(record.deviceId) || tickets.has(record.ticketHash)) throw new HttpError(503, "invalid_configuration", "Invalid local device configuration.");
    const url = new URL(record.mcpUrl);
    // This operator-only configuration is the sole destination source. Requests cannot override it.
    if (url.username || url.password || url.search || url.hash || url.pathname !== "/mcp" ||
        !(url.protocol === "https:" || (url.protocol === "http:" && ["127.0.0.1", "localhost", "[::1]"].includes(url.hostname)))) {
      throw new HttpError(503, "invalid_configuration", "Invalid local MCP destination.");
    }
    ids.add(record.deviceId); tickets.add(record.ticketHash);
    devices.push({ deviceId: record.deviceId, ticketHash: record.ticketHash, mcpUrl: url.href, nativeBearer: record.nativeBearer });
  }
  return devices;
}

export function provisionForTicket(env: Env, ticketHash: string): ProvisionedDevice | undefined {
  return provisionedDevices(env).find((device) => equalHash(device.ticketHash, ticketHash));
}

export async function provisionForDevice(env: Env, deviceId: string): Promise<ProvisionedDevice | undefined> {
  if (env.PROVISIONER_MODE === "cloudflare") return await env.PROVISIONING.getByName(deviceId).route() ?? undefined;
  return provisionedDevices(env).find((device) => device.deviceId === deviceId);
}

/** Only the operator supplies account/zone/domain/limits. Enrollment cannot choose destinations. */
export function managedConfig(env: Env): ManagedConfig {
  const origin = publicOrigin(env);
  const invalid = () => new HttpError(503, "invalid_configuration", "Managed provisioning is not configured correctly.");
  if (env.PROVISIONER_MODE !== "cloudflare" || !/^[a-f0-9]{32}$/.test(env.MANAGED_ACCOUNT_ID) || !/^[a-f0-9]{32}$/.test(env.MANAGED_ZONE_ID) ||
      !/^[a-z0-9][a-z0-9-]{0,30}$/.test(env.MANAGED_TUNNEL_PREFIX) || !env.CLOUDFLARE_API_TOKEN || !/^[\x21-\x7e]{32,4096}$/.test(env.CLOUDFLARE_API_TOKEN)) throw invalid();
  const domain = env.MANAGED_ZONE_DOMAIN;
  if (domain.length > 200 || domain.split(".").length < 2 || !domain.split(".").every((label) => /^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$/.test(label))) throw invalid();
  const capacity = Number(env.MANAGED_DEVICE_CAPACITY);
  if (!Number.isSafeInteger(capacity) || capacity < 0) throw invalid();
  const api = new URL(env.CLOUDFLARE_API_ORIGIN);
  if (api.origin !== env.CLOUDFLARE_API_ORIGIN || api.username || api.password) throw invalid();
  // A loopback-only test double is allowed only with a loopback local gateway.
  if (api.origin !== "https://api.cloudflare.com" && !(new URL(origin).protocol === "http:" && api.protocol === "http:" && ["127.0.0.1", "localhost", "[::1]"].includes(api.hostname))) throw invalid();
  let raw: unknown;
  try { raw = JSON.parse(env.MANAGED_ENROLLMENT_TICKETS_JSON); } catch { throw invalid(); }
  if (!Array.isArray(raw)) throw invalid();
  const tickets: ManagedConfig["tickets"] = [];
  const seen = new Set<string>();
  for (const value of raw) {
    if (!value || typeof value !== "object") throw invalid();
    const ticket = value as Record<string, unknown>;
    if (typeof ticket.ticketHash !== "string" || !/^[a-f0-9]{64}$/.test(ticket.ticketHash) || typeof ticket.expiresAt !== "number" || !Number.isSafeInteger(ticket.expiresAt) || seen.has(ticket.ticketHash)) throw invalid();
    tickets.push({ ticketHash: ticket.ticketHash, expiresAt: ticket.expiresAt }); seen.add(ticket.ticketHash);
  }
  return { accountId: env.MANAGED_ACCOUNT_ID, zoneId: env.MANAGED_ZONE_ID, zoneDomain: domain, tunnelPrefix: env.MANAGED_TUNNEL_PREFIX,
    apiOrigin: api.origin, apiToken: env.CLOUDFLARE_API_TOKEN, capacity, tickets };
}
