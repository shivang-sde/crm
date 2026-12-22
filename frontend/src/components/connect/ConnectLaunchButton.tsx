"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { AlertTriangle, ExternalLink, Loader2, X } from "lucide-react";
import { Button } from "@/components/ui/button";
import { useConnectStatus } from "@/lib/hooks/connect";
import { describeConnectFailure, launchConnectSession, type ConnectFailure } from "@/lib/connect/handoff";

/**
 * The CRM's Connect entry point.
 *
 * It starts the existing handoff flow (no token sharing, no password, no
 * client-supplied ids) and explains whatever the two backends actually answered.
 * When the status says the handoff is not available it says so and stays
 * disabled rather than sending the user into a refusal.
 */

const BLOCKER_TEXT: Record<string, string> = {
  SIGNING_UNAVAILABLE: "Connect is not configured for this CRM deployment.",
  PRINCIPAL_INELIGIBLE: "Your CRM account or organisation is not active.",
  INVALID_REQUEST: "Your session has no organisation context. Sign in again.",
};

export function ConnectLaunchButton({ className }: { className?: string }) {
  const [busy, setBusy] = useState(false);
  const [failure, setFailure] = useState<ConnectFailure | null>(null);
  const panelRef = useRef<HTMLDivElement | null>(null);
  const buttonRef = useRef<HTMLButtonElement | null>(null);

  const { data: status, isLoading } = useConnectStatus();
  const blocked = !!status && !status.handoffAvailable;
  const blockerText = status?.blocker ? BLOCKER_TEXT[status.blocker] : null;

  useEffect(() => {
    if (!failure) return;
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === "Escape") {
        setFailure(null);
        buttonRef.current?.focus();
      }
    };
    document.addEventListener("keydown", onKeyDown);
    return () => document.removeEventListener("keydown", onKeyDown);
  }, [failure]);

  const open = useCallback(async () => {
    setFailure(null);
    setBusy(true);
    try {
      // The handoff token and the exchange stay inside this call.
      await launchConnectSession();
    } catch (err) {
      if (err instanceof Error && err.message === "POPUP_BLOCKED") {
        setFailure({
          code: "POPUP_BLOCKED",
          title: "Popup blocked",
          message: "Your browser blocked the new tab. Allow popups for this site and try again.",
        });
      } else {
        setFailure(describeConnectFailure(err));
      }
      setBusy(false);
    }
  }, []);

  return (
    <div className={`relative ${className || ""}`}>
      <Button
        ref={buttonRef}
        type="button"
        variant="outline"
        onClick={open}
        disabled={busy || isLoading || blocked}
        title={blocked ? blockerText || "Connect is not available for your account." : "Open Sellpark Connect"}
        aria-describedby={failure ? "connect-launch-failure" : undefined}
        className="h-9 gap-1.5 px-3"
      >
        {busy ? <Loader2 className="h-4 w-4 animate-spin" aria-hidden="true" /> : <ExternalLink className="h-4 w-4" aria-hidden="true" />}
        <span className="hidden sm:inline">{busy ? "Opening Connect…" : "Connect"}</span>
        <span className="sr-only sm:hidden">Open Sellpark Connect</span>
      </Button>

      {blocked && blockerText && !failure && (
        <p className="mt-1 hidden max-w-[14rem] text-[11px] leading-tight text-amber-700 lg:block">{blockerText}</p>
      )}

      {failure && (
        <div
          ref={panelRef}
          id="connect-launch-failure"
          role="alert"
          className="absolute right-0 z-50 mt-2 w-[min(20rem,calc(100vw-2rem))] rounded-lg border border-amber-200 bg-white p-3 text-left shadow-xl"
        >
          <div className="flex items-start gap-2">
            <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0 text-amber-600" aria-hidden="true" />
            <div className="min-w-0 flex-1">
              <p className="text-sm font-semibold text-slate-900">{failure.title}</p>
              <p className="mt-1 text-xs text-slate-600">{failure.message}</p>
              {failure.adminAction && (
                <p className="mt-1.5 rounded bg-amber-50 px-2 py-1 text-xs text-amber-800">{failure.adminAction}</p>
              )}
              {failure.code !== "UNAUTHORIZED" && (
                <Button type="button" variant="outline" size="sm" className="mt-2" onClick={open} disabled={busy}>
                  Try again
                </Button>
              )}
            </div>
            <button
              type="button"
              onClick={() => { setFailure(null); buttonRef.current?.focus(); }}
              aria-label="Dismiss message"
              className="rounded p-1 text-slate-400 hover:bg-slate-100 hover:text-slate-700"
            >
              <X className="h-3.5 w-3.5" />
            </button>
          </div>
        </div>
      )}
    </div>
  );
}
