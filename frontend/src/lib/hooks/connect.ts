"use client";

import { useQuery } from "@tanstack/react-query";
import { connectApi } from "@/lib/api/connect";

/**
 * Read-only integration state for the signed-in CRM user. The backend applies
 * the same eligibility rules as the handoff issue, so this cannot claim a
 * handoff is possible when it would be refused.
 */
export function useConnectStatus() {
  return useQuery({
    queryKey: ["connect-integration-status"],
    queryFn: () => connectApi.getStatus(),
    staleTime: 30_000,
    retry: false,
  });
}
