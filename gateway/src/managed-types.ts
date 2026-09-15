export interface ManagedConfig {
  accountId: string;
  zoneId: string;
  zoneDomain: string;
  tunnelPrefix: string;
  apiOrigin: string;
  apiToken: string;
  capacity: number;
  tickets: { ticketHash: string; expiresAt: number }[];
}

export interface ManagedEnrollment {
  deviceId: string;
  ticketHash: string;
  credentialHash: string;
  nativeBearer: string;
  nativePort: number;
}

export interface TunnelConfiguration {
  provider: "CLOUDFLARE";
  mode: "TOKEN";
  token: string;
  public_url: string;
  local_port: number;
}

export type ProvisioningOutcome =
  | { ok: true; tunnel: TunnelConfiguration }
  | { ok: false; status: number; error: string; message: string };

export interface ManagedRecord extends ManagedEnrollment {
  accountId: string;
  zoneId: string;
  hostname: string;
  tunnelName: string;
  tunnelCreateAttempted: boolean;
  dnsCreateAttempted: boolean;
  tunnelId?: string;
  configured?: boolean;
  dnsId?: string;
  tunnel?: TunnelConfiguration;
}
