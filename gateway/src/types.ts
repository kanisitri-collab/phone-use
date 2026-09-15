import type { AuthRequest } from "@cloudflare/workers-oauth-provider";

export interface DeviceRecord {
  credentialHash: string;
  revoked: boolean;
  available: boolean;
  epoch: number;
}

export interface Binding {
  id: string;
  epoch: number;
  clientName: string;
  revoked: boolean;
}

export interface GrantProps {
  deviceId: string;
  epoch: number;
  bindingId: string;
  scopes: string[];
}

export interface PairingRecord {
  request: AuthRequest;
  clientName: string;
  browserHash: string;
  approvalHash: string;
  confirmationCode: string;
  expiresAt: number;
  status: "pending" | "approved" | "consumed";
  deviceId?: string;
  epoch?: number;
  bindingId?: string;
}

export interface ProvisionedDevice {
  deviceId: string;
  ticketHash: string;
  mcpUrl: string;
  nativeBearer: string;
}

export function grantProps(value: unknown): GrantProps | null {
  if (typeof value !== "object" || value === null) return null;
  const v = value as Record<string, unknown>;
  if (typeof v.deviceId !== "string" || !/^[a-zA-Z0-9_-]{1,100}$/.test(v.deviceId) ||
      typeof v.bindingId !== "string" || !/^[a-zA-Z0-9_-]{1,100}$/.test(v.bindingId) ||
      typeof v.epoch !== "number" || !Number.isSafeInteger(v.epoch) ||
      !Array.isArray(v.scopes) || !v.scopes.every((scope: unknown) => typeof scope === "string")) return null;
  return { deviceId: v.deviceId, bindingId: v.bindingId, epoch: v.epoch, scopes: v.scopes };
}
