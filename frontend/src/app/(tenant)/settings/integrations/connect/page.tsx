"use client";

import { AlertTriangle, CheckCircle2, ExternalLink, Info, XCircle } from "lucide-react";
import { SettingsLayout } from "@/components/settings/SettingsLayout";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { ConnectLaunchButton } from "@/components/connect/ConnectLaunchButton";
import { useConnectStatus } from "@/lib/hooks/connect";
import { apiErrorMessage } from "@/lib/api/api-utils";
import type { ConnectCapabilityState } from "@/lib/api/connect";

/**
 * CRM-side integration status for Sellpark Connect.
 *
 * It reports only what this deployment can establish. Connect's own records —
 * registered CRM tenants, linked identities, snapshot batches — are managed in
 * Connect and are not shown here as if the CRM knew them.
 */

const CAPABILITIES: { key: string; label: string; detail: string }[] = [
  {
    key: "handoffIssuance",
    label: "CRM handoff issuance",
    detail: "This CRM can sign a short-lived handoff token for a signed-in, eligible user.",
  },
  {
    key: "handoffExchange",
    label: "Connect handoff exchange",
    detail: "Checked by Connect when the token is exchanged. This CRM cannot observe the outcome of Connect's checks.",
  },
  {
    key: "directoryIngestion",
    label: "CRM directory snapshot ingestion",
    detail: "Snapshots are accepted by Connect and never grant access.",
  },
  {
    key: "directoryExporter",
    label: "CRM directory exporter",
    detail: "Implemented: CRM sends directory snapshots to Connect using a dedicated directory-read API key (manual trigger; scheduled job opt-in).",
  },
  {
    key: "serviceAuthentication",
    label: "CRM service-to-service authentication",
    detail: "Dedicated hashed, scoped directory-read API key (X-CRM-Directory-Key); Connect delivers batches with X-Connect-Secret.",
  },
  {
    key: "identityVerification",
    label: "Identity verification",
    detail: "Decided in Connect by an administrator of that platform. The verification policy is not yet approved.",
  },
  {
    key: "workspaceMembershipProvisioning",
    label: "Workspace membership provisioning",
    detail: "Decided in Connect. A linked tenant does not add members, and no membership policy is approved.",
  },
];

const STATE_LABEL: Record<ConnectCapabilityState, string> = {
  available: "Available",
  external: "Checked in Connect",
  not_implemented: "Not implemented",
  pending_decision: "Pending decision",
};

const STATE_CLASS: Record<ConnectCapabilityState, string> = {
  available: "border-emerald-200 bg-emerald-50 text-emerald-800",
  external: "border-slate-200 bg-slate-50 text-slate-700",
  not_implemented: "border-slate-200 bg-white text-slate-600",
  pending_decision: "border-amber-200 bg-amber-50 text-amber-800",
};

function StateBadge({ state }: { state: ConnectCapabilityState }) {
  return (
    <Badge variant="outline" className={STATE_CLASS[state] || STATE_CLASS.external}>
      {STATE_LABEL[state] || state}
    </Badge>
  );
}

function YesNo({ value, yes, no }: { value: boolean; yes: string; no: string }) {
  return value ? (
    <span className="inline-flex items-center gap-1.5 text-sm font-medium text-emerald-700">
      <CheckCircle2 className="h-4 w-4" aria-hidden="true" /> {yes}
    </span>
  ) : (
    <span className="inline-flex items-center gap-1.5 text-sm font-medium text-muted-foreground">
      <XCircle className="h-4 w-4" aria-hidden="true" /> {no}
    </span>
  );
}

export default function ConnectIntegrationPage() {
  const { data: status, isLoading, error, refetch } = useConnectStatus();

  return (
    <SettingsLayout>
      <div className="mx-auto max-w-3xl space-y-6">
        <div className="flex flex-wrap items-start justify-between gap-3">
          <div className="min-w-0">
            <h1 className="flex items-center gap-2 text-2xl font-semibold tracking-tight">
              <ExternalLink className="h-6 w-6 text-indigo-600" aria-hidden="true" />
              Sellpark Connect
            </h1>
            <p className="mt-1 text-sm text-muted-foreground">
              Open Sellpark Connect with your CRM account, and see which parts of the integration are actually configured here.
            </p>
          </div>
          <ConnectLaunchButton />
        </div>

        <Card>
          <CardHeader>
            <CardTitle className="text-base">Your sign-in status</CardTitle>
            <CardDescription>Checked when this page loads, with the same rules the handoff applies.</CardDescription>
          </CardHeader>
          <CardContent className="space-y-3">
            {isLoading ? (
              <div className="space-y-2">
                <Skeleton className="h-5 w-56" />
                <Skeleton className="h-5 w-44" />
                <Skeleton className="h-5 w-64" />
              </div>
            ) : error ? (
              <div className="flex flex-wrap items-center gap-2 text-sm text-destructive">
                <XCircle className="h-4 w-4" aria-hidden="true" />
                {apiErrorMessage(error, "Could not load the integration status")}
                <Button variant="outline" size="sm" onClick={() => refetch()}>Retry</Button>
              </div>
            ) : status ? (
              <>
                <div className="grid gap-3 sm:grid-cols-2">
                  <div>
                    <p className="text-xs font-medium uppercase tracking-wide text-muted-foreground">Signing key</p>
                    <YesNo value={status.signingConfigured} yes="Configured" no="Not configured" />
                  </div>
                  <div>
                    <p className="text-xs font-medium uppercase tracking-wide text-muted-foreground">Your CRM account</p>
                    <YesNo value={status.userEligible} yes="Eligible" no="Not eligible" />
                  </div>
                  <div>
                    <p className="text-xs font-medium uppercase tracking-wide text-muted-foreground">Your organisation</p>
                    <YesNo value={status.tenantEligible} yes="Active" no="Not active" />
                  </div>
                  <div>
                    <p className="text-xs font-medium uppercase tracking-wide text-muted-foreground">Handoff from this session</p>
                    <YesNo value={status.handoffAvailable} yes="Can be requested" no="Cannot be requested" />
                  </div>
                </div>

                {!status.handoffAvailable && (
                  <Alert>
                    <AlertTriangle className="h-4 w-4" aria-hidden="true" />
                    <AlertTitle>Connect cannot be opened right now</AlertTitle>
                    <AlertDescription>
                      {status.blocker === "SIGNING_UNAVAILABLE"
                        ? "This deployment has no Connect signing key, so no handoff can be issued. A platform administrator has to configure it."
                        : status.blocker === "PRINCIPAL_INELIGIBLE"
                          ? "Your CRM account or your organisation is not active, so an administrator has to restore it before you can use Connect."
                          : "Your session has no organisation context. Sign in again."}
                    </AlertDescription>
                  </Alert>
                )}

                {status.handoffAvailable && (
                  <p className="text-xs text-muted-foreground">
                    A handoff can be requested. Whether Connect accepts it also depends on your Connect identity being verified and on
                    an active membership of the linked workspace — Connect decides that, not this CRM.
                  </p>
                )}
              </>
            ) : null}
          </CardContent>
        </Card>

        <Card>
          <CardHeader>
            <CardTitle className="text-base">Integration capabilities</CardTitle>
            <CardDescription>What exists in this CRM, what Connect decides, and what is still undecided.</CardDescription>
          </CardHeader>
          <CardContent>
            {isLoading ? (
              <Skeleton className="h-32 w-full" />
            ) : (
              <ul className="divide-y">
                {CAPABILITIES.map((capability) => {
                  const state = (status?.capabilities?.[capability.key] || "external") as ConnectCapabilityState;
                  return (
                    <li key={capability.key} className="flex flex-wrap items-start gap-2 py-3 first:pt-0 last:pb-0">
                      <StateBadge state={state} />
                      <div className="min-w-0 flex-1">
                        <p className="text-sm font-medium text-foreground">{capability.label}</p>
                        <p className="text-xs text-muted-foreground">{capability.detail}</p>
                      </div>
                    </li>
                  );
                })}
              </ul>
            )}
          </CardContent>
        </Card>

        <Card>
          <CardHeader>
            <CardTitle className="text-base">Pending decisions</CardTitle>
            <CardDescription>These are not configuration you can change from the CRM settings.</CardDescription>
          </CardHeader>
          <CardContent>
            {isLoading ? (
              <Skeleton className="h-20 w-full" />
            ) : (
              <ul className="list-disc space-y-1.5 pl-5 text-xs text-muted-foreground">
                {(status?.pendingDecisions || []).map((decision) => <li key={decision}>{decision}</li>)}
              </ul>
            )}
          </CardContent>
        </Card>

        <Alert>
          <Info className="h-4 w-4" aria-hidden="true" />
          <AlertDescription className="text-xs">
            Signing keys, shared secrets and trusted-key material are never shown in this application. Platform-level key
            configuration is not editable by a tenant administrator, and Connect&apos;s own records — registered CRM tenants, linked
            identities, directory snapshots and lifecycle discrepancies — are managed in Connect&apos;s platform administration.
          </AlertDescription>
        </Alert>
      </div>
    </SettingsLayout>
  );
}
