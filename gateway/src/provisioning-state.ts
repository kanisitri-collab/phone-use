import { DurableObject } from "cloudflare:workers";
import { CloudflareProvider, ProvisioningError } from "./cloudflare-provider";
import { equalHash } from "./http";
import type { ManagedEnrollment, ManagedRecord, ProvisioningOutcome } from "./managed-types";
import { managedConfig } from "./provisioner";
import type { ProvisionedDevice } from "./types";

interface Reservation { deviceId: string; credentialHash: string; ticketHash: string }

/** One object for enrollment capacity, never in the MCP request path. */
export class EnrollmentLedger extends DurableObject<Env> {
  reserve(input: Reservation): "reserved" | "invalid_ticket" | "conflict" | "capacity" {
    const config = managedConfig(this.env);
    return this.ctx.storage.transactionSync(() => {
      const byTicket = this.ctx.storage.kv.get<Reservation>(`ticket:${input.ticketHash}`);
      const byDevice = this.ctx.storage.kv.get<Reservation>(`device:${input.deviceId}`);
      const matches = (value: Reservation) => value.deviceId === input.deviceId && equalHash(value.credentialHash, input.credentialHash) && equalHash(value.ticketHash, input.ticketHash);
      // Reserved requests can finish after ticket expiry. They cannot change installation or proof.
      if (byTicket || byDevice) return byTicket && byDevice && matches(byTicket) && matches(byDevice) ? "reserved" : "conflict";
      const ticket = config.tickets.find((candidate) => equalHash(candidate.ticketHash, input.ticketHash));
      if (!ticket || ticket.expiresAt <= Date.now()) return "invalid_ticket";
      const allocated = this.ctx.storage.kv.get<number>("allocated") ?? 0;
      if (allocated >= config.capacity) return "capacity";
      this.ctx.storage.kv.put(`ticket:${input.ticketHash}`, input);
      this.ctx.storage.kv.put(`device:${input.deviceId}`, input);
      this.ctx.storage.kv.put("allocated", allocated + 1);
      return "reserved";
    });
  }
}

/** One object per managed installation; each provider step survives request/runtime loss. */
export class ProvisioningState extends DurableObject<Env> {
  private running = false;

  route(): ProvisionedDevice | null {
    const record = this.ctx.storage.kv.get<ManagedRecord>("provisioning");
    if (!record?.tunnel) return null;
    return { deviceId: record.deviceId, ticketHash: record.ticketHash, mcpUrl: `${record.tunnel.public_url}/mcp`, nativeBearer: record.nativeBearer };
  }

  async provision(input: ManagedEnrollment): Promise<ProvisioningOutcome> {
    const config = managedConfig(this.env);
    let record = this.ctx.storage.kv.get<ManagedRecord>("provisioning");
    if (record && (record.deviceId !== input.deviceId || !equalHash(record.ticketHash, input.ticketHash) ||
        !equalHash(record.credentialHash, input.credentialHash) || record.nativeBearer !== input.nativeBearer || record.nativePort !== input.nativePort)) {
      return failure(409, "enrollment_conflict", "Resume with the same persisted enrollment fields. An existing enrollment cannot be replaced.");
    }
    if (!record) {
      const suffix = input.deviceId.replaceAll("-", "");
      record = { ...input, accountId: config.accountId, zoneId: config.zoneId, hostname: `p-${suffix}.${config.zoneDomain}`,
        tunnelName: `${config.tunnelPrefix}-${suffix}`, tunnelCreateAttempted: false, dnsCreateAttempted: false };
      this.ctx.storage.kv.put("provisioning", record);
    }
    if (record.accountId !== config.accountId || record.zoneId !== config.zoneId || !record.hostname.endsWith(`.${config.zoneDomain}`)) {
      return failure(503, "provisioner_changed", "Existing device infrastructure belongs to the previous operator configuration. The operator must migrate it explicitly.");
    }
    if (this.running) return failure(202, "provisioning_pending", "Setup is already running. Resume the same enrollment request shortly.");
    this.running = true;
    try {
      if (!await this.env.DEVICES.getByName(input.deviceId).authenticate(input.credentialHash)) return revoked();
      if (record.tunnel) return { ok: true, tunnel: record.tunnel };
      const provider = new CloudflareProvider(config);
      if (!record.tunnelId) {
        const found = await provider.findTunnel(record.tunnelName);
        if (found && !record.tunnelCreateAttempted) throw new ProvisioningError("provider_resource_conflict", "A tunnel with this installation name already exists. The operator must reconcile it.");
        if (!found && record.tunnelCreateAttempted) return pending("The earlier tunnel creation has not been confirmed. No second tunnel was created.");
        if (found) record.tunnelId = found;
        else {
          // Persist BEFORE POST. A lost response is reconciled by exact name, never a second POST.
          record.tunnelCreateAttempted = true;
          this.ctx.storage.kv.put("provisioning", record);
          record.tunnelId = await provider.createTunnel(record.tunnelName);
        }
        this.ctx.storage.kv.put("provisioning", record);
      }
      if (!record.configured) {
        // PUT of the same complete configuration is idempotent on a resumed enrollment.
        await provider.configureTunnel(record.tunnelId, record.hostname, record.nativePort);
        record.configured = true;
        this.ctx.storage.kv.put("provisioning", record);
      }
      if (!record.dnsId) {
        const found = await provider.findDns(record.hostname, record.tunnelId);
        if (found && !record.dnsCreateAttempted) throw new ProvisioningError("provider_resource_conflict", "A DNS record for this installation already exists. The operator must reconcile it.");
        if (!found && record.dnsCreateAttempted) return pending("The earlier DNS creation has not been confirmed. No second DNS record was created.");
        if (found) record.dnsId = found;
        else {
          record.dnsCreateAttempted = true;
          this.ctx.storage.kv.put("provisioning", record);
          record.dnsId = await provider.createDns(record.hostname, record.tunnelId);
        }
        this.ctx.storage.kv.put("provisioning", record);
      }
      const token = await provider.tunnelToken(record.tunnelId);
      record.tunnel = { provider: "CLOUDFLARE", mode: "TOKEN", token, public_url: `https://${record.hostname}`, local_port: record.nativePort };
      this.ctx.storage.kv.put("provisioning", record);
      if (!await this.env.DEVICES.getByName(input.deviceId).authenticate(input.credentialHash)) return revoked();
      return { ok: true, tunnel: record.tunnel };
    } catch (error) {
      if (error instanceof ProvisioningError) return failure(503, error.code, error.message);
      return failure(503, "provisioning_unavailable", "Setup could not be confirmed. Resume the same enrollment request.");
    } finally { this.running = false; }
  }
}

const failure = (status: number, error: string, message: string): ProvisioningOutcome => ({ ok: false, status, error, message });
const pending = (message: string) => failure(202, "provisioning_pending", `${message} Resume this request later; persistent uncertainty needs operator reconciliation.`);
const revoked = () => failure(401, "invalid_device_credential", "This installation was revoked and cannot enroll again.");
