import { DurableObject } from "cloudflare:workers";
import { equalHash } from "./http";
import type { Binding, DeviceRecord, PairingRecord } from "./types";

/** One object per installation. No network I/O inside storage transactions. */
export class DeviceState extends DurableObject<Env> {
  enrollOrResume(credentialHash: string): boolean {
    return this.ctx.storage.transactionSync(() => {
      const previous = this.ctx.storage.kv.get<DeviceRecord>("device");
      if (previous) return !previous.revoked && equalHash(previous.credentialHash, credentialHash);
      this.ctx.storage.kv.put<DeviceRecord>("device", { credentialHash, revoked: false, available: false, epoch: 1 });
      return true;
    });
  }

  enroll(credentialHash: string): boolean {
    return this.ctx.storage.transactionSync(() => {
      if (this.ctx.storage.kv.get("device")) return false;
      this.ctx.storage.kv.put<DeviceRecord>("device", { credentialHash, revoked: false, available: true, epoch: 1 });
      return true;
    });
  }

  authenticate(credentialHash: string): DeviceRecord | null {
    const device = this.ctx.storage.kv.get<DeviceRecord>("device");
    return device && !device.revoked && equalHash(device.credentialHash, credentialHash) ? device : null;
  }

  addBinding(binding: Binding): boolean {
    return this.ctx.storage.transactionSync(() => {
      const device = this.ctx.storage.kv.get<DeviceRecord>("device");
      if (!device || device.revoked || device.epoch !== binding.epoch || this.ctx.storage.kv.get(`binding:${binding.id}`)) return false;
      this.ctx.storage.kv.put(`binding:${binding.id}`, binding);
      return true;
    });
  }

  checkBinding(bindingId: string, epoch: number): "active" | "offline" | "revoked" {
    const device = this.ctx.storage.kv.get<DeviceRecord>("device");
    const binding = this.ctx.storage.kv.get<Binding>(`binding:${bindingId}`);
    if (!device || device.revoked || device.epoch !== epoch || !binding || binding.revoked || binding.epoch !== epoch) return "revoked";
    return device.available ? "active" : "offline";
  }

  listBindings(credentialHash: string): Binding[] | null {
    if (!this.authenticate(credentialHash)) return null;
    return [...this.ctx.storage.kv.list<Binding>({ prefix: "binding:" })].map(([, value]) => value);
  }

  setAvailability(credentialHash: string, available: boolean): boolean {
    return this.ctx.storage.transactionSync(() => {
      const device = this.authenticate(credentialHash);
      if (!device) return false;
      this.ctx.storage.kv.put("device", { ...device, available });
      return true;
    });
  }

  revokeBinding(credentialHash: string, bindingId: string): boolean {
    return this.ctx.storage.transactionSync(() => {
      if (!this.authenticate(credentialHash)) return false;
      const binding = this.ctx.storage.kv.get<Binding>(`binding:${bindingId}`);
      if (!binding) return false;
      this.ctx.storage.kv.put(`binding:${bindingId}`, { ...binding, revoked: true });
      return true;
    });
  }

  revoke(credentialHash: string): boolean {
    return this.ctx.storage.transactionSync(() => {
      const device = this.ctx.storage.kv.get<DeviceRecord>("device");
      if (!device || !equalHash(device.credentialHash, credentialHash)) return false;
      if (!device.revoked) this.ctx.storage.kv.put("device", { ...device, revoked: true, available: false, epoch: device.epoch + 1 });
      return true;
    });
  }
}

/** One object per OAuth pairing. Single-use transitions are atomic and persistent. */
export class PairingState extends DurableObject<Env> {
  async create(record: PairingRecord): Promise<boolean> {
    const created = this.ctx.storage.transactionSync(() => {
      if (this.ctx.storage.kv.get("pairing")) return false;
      this.ctx.storage.kv.put("pairing", record);
      return true;
    });
    if (created) await this.ctx.storage.setAlarm(record.expiresAt + 60_000);
    return created;
  }

  private live(): PairingRecord | null {
    const record = this.ctx.storage.kv.get<PairingRecord>("pairing");
    return record && record.expiresAt > Date.now() ? record : null;
  }

  details(approvalHash: string): { clientName: string; callbackOrigin: string; scope: string[]; confirmationCode: string; expiresAt: number; status: string } | null {
    const record = this.live();
    if (!record || !equalHash(record.approvalHash, approvalHash) || record.status !== "pending") return null;
    return { clientName: record.clientName, callbackOrigin: new URL(record.request.redirectUri).origin, scope: record.request.scope, confirmationCode: record.confirmationCode, expiresAt: record.expiresAt, status: record.status };
  }

  approve(approvalHash: string, confirmationCode: string, deviceId: string, epoch: number): string | null {
    return this.ctx.storage.transactionSync(() => {
      const record = this.live();
      if (!record || record.status !== "pending" || !equalHash(record.approvalHash, approvalHash) || record.confirmationCode !== confirmationCode) return null;
      const bindingId = crypto.randomUUID();
      this.ctx.storage.kv.put("pairing", { ...record, status: "approved", deviceId, epoch, bindingId });
      return bindingId;
    });
  }

  browserStatus(browserHash: string): { status: string; expiresAt: number } | null {
    const record = this.live();
    return record && equalHash(record.browserHash, browserHash) ? { status: record.status, expiresAt: record.expiresAt } : null;
  }

  consume(browserHash: string): PairingRecord | null {
    return this.ctx.storage.transactionSync(() => {
      const record = this.live();
      if (!record || record.status !== "approved" || !equalHash(record.browserHash, browserHash)) return null;
      this.ctx.storage.kv.put("pairing", { ...record, status: "consumed" });
      return record;
    });
  }

  async alarm(): Promise<void> { await this.ctx.storage.deleteAll(); }
}
