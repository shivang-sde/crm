import api from "./api";
import { unwrapResponse } from "./api-utils";
import type { ApiResponse } from "@/types/auth";

/**
 * CRM-side Connect integration API (Phase 3.2 handoff + Phase 3.5 status).
 *
 * Both calls are authenticated CRM calls: the backend resolves the user and the
 * tenant from the session, and the handoff endpoint refuses supplied ids that do
 * not match. No signing key, key id or token ever reaches this client except the
 * short-lived handoff token that is exchanged immediately.
 */

export type ConnectCapabilityState =
  | "available"
  | "external"
  | "not_implemented"
  | "pending_decision";

export interface ConnectIntegrationStatus {
  signingConfigured: boolean;
  tenantResolved: boolean;
  userEligible: boolean;
  tenantEligible: boolean;
  handoffAvailable: boolean;
  blocker: string | null;
  capabilities: Record<string, ConnectCapabilityState>;
  pendingDecisions: string[];
}

export interface CrmConnectHandoffToken {
  token: string;
  expiresAt: string;
  tokenId: string;
}

export const connectApi = {
  getStatus: async (): Promise<ConnectIntegrationStatus> => {
    const response = await api.get<ApiResponse<ConnectIntegrationStatus>>("/connect/status");
    return unwrapResponse(response);
  },

  initiateHandoff: async (): Promise<CrmConnectHandoffToken> => {
    const response = await api.post<ApiResponse<CrmConnectHandoffToken>>("/connect/handoff");
    return unwrapResponse(response);
  },
};
