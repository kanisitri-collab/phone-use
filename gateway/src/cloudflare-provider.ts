import type { ManagedConfig } from "./managed-types";

/** Sanitized errors only. Provider response bodies can contain credentials. */
export class ProvisioningError extends Error {
  constructor(readonly code: string, message: string) { super(message); }
}

const uuid = /^[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}$/;
type RecordValue = Record<string, unknown>;

function record(value: unknown): RecordValue {
  if (!value || typeof value !== "object" || Array.isArray(value)) throw invalidResponse();
  return value as RecordValue;
}

function invalidResponse(): ProvisioningError {
  return new ProvisioningError("provider_response_invalid", "The tunnel provider returned an unexpected response. Resume the same enrollment request.");
}

/** Four Cloudflare API operations, with no SDK retry policy or caller-selected API host. */
export class CloudflareProvider {
  constructor(private config: ManagedConfig) {}

  private async request(path: string, method = "GET", body?: unknown): Promise<unknown> {
    let response: Response;
    try {
      response = await fetch(this.config.apiOrigin + "/client/v4" + path, {
        method, redirect: "manual", signal: AbortSignal.timeout(30_000),
        headers: { Authorization: `Bearer ${this.config.apiToken}`, "Content-Type": "application/json" },
        body: body === undefined ? undefined : JSON.stringify(body),
      });
    } catch {
      throw new ProvisioningError("provider_response_unavailable", "Tunnel setup could not be confirmed. Resume the same enrollment request; infrastructure writes are not blindly repeated.");
    }
    if (!response.ok) {
      await response.body?.cancel();
      throw new ProvisioningError("provider_request_failed", "The tunnel provider did not complete setup. Resume the same enrollment request or ask the operator to reconcile it.");
    }
    let envelope: RecordValue;
    try { envelope = record(await response.json()); }
    catch { throw invalidResponse(); }
    if (envelope.success !== true) throw invalidResponse();
    return envelope.result;
  }

  async findTunnel(name: string): Promise<string | undefined> {
    const query = new URLSearchParams({ name, is_deleted: "false", per_page: "2" });
    const result = await this.request(`/accounts/${this.config.accountId}/cfd_tunnel?${query}`);
    if (!Array.isArray(result)) throw invalidResponse();
    if (result.length > 1) throw new ProvisioningError("provider_resource_conflict", "More than one tunnel matches this installation. The operator must reconcile it.");
    if (result.length === 0) return undefined;
    const tunnel = record(result[0]);
    if (tunnel.name !== name || typeof tunnel.id !== "string" || !uuid.test(tunnel.id) || tunnel.deleted_at ||
        !(tunnel.config_src === "cloudflare" || tunnel.remote_config === true)) throw invalidResponse();
    return tunnel.id;
  }

  async createTunnel(name: string): Promise<string> {
    const tunnel = record(await this.request(`/accounts/${this.config.accountId}/cfd_tunnel`, "POST", { name, config_src: "cloudflare" }));
    if (typeof tunnel.id !== "string" || !uuid.test(tunnel.id)) throw invalidResponse();
    return tunnel.id;
  }

  async configureTunnel(id: string, hostname: string, port: number): Promise<void> {
    await this.request(`/accounts/${this.config.accountId}/cfd_tunnel/${id}/configurations`, "PUT", {
      config: { ingress: [{ hostname, service: `http://127.0.0.1:${port}` }, { service: "http_status:404" }] },
    });
  }

  async findDns(hostname: string, tunnelId: string): Promise<string | undefined> {
    const query = new URLSearchParams({ "name.exact": hostname, per_page: "2" });
    const result = await this.request(`/zones/${this.config.zoneId}/dns_records?${query}`);
    if (!Array.isArray(result)) throw invalidResponse();
    if (result.length === 0) return undefined;
    if (result.length !== 1) throw new ProvisioningError("provider_resource_conflict", "The device hostname has conflicting DNS records. The operator must reconcile it.");
    const dns = record(result[0]);
    if (dns.name !== hostname || dns.type !== "CNAME" || dns.content !== `${tunnelId}.cfargotunnel.com` || dns.proxied !== true || typeof dns.id !== "string" || !/^[a-f0-9]{32}$/.test(dns.id)) {
      throw new ProvisioningError("provider_resource_conflict", "The device hostname is already configured differently. No DNS record was overwritten.");
    }
    return dns.id;
  }

  async createDns(hostname: string, tunnelId: string): Promise<string> {
    const dns = record(await this.request(`/zones/${this.config.zoneId}/dns_records`, "POST", {
      type: "CNAME", proxied: true, name: hostname, content: `${tunnelId}.cfargotunnel.com`,
    }));
    if (typeof dns.id !== "string" || !/^[a-f0-9]{32}$/.test(dns.id)) throw invalidResponse();
    return dns.id;
  }

  async tunnelToken(id: string): Promise<string> {
    const token = await this.request(`/accounts/${this.config.accountId}/cfd_tunnel/${id}/token`);
    if (typeof token !== "string" || token.length < 32 || token.length > 8192 || !/^[A-Za-z0-9+/_=-]+$/.test(token)) throw invalidResponse();
    return token;
  }
}
