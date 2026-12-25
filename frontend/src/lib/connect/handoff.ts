import axios, { AxiosError } from "axios";
import { connectApi } from "@/lib/api/connect";

/**
 * The browser leg of the CRM → Connect handoff.
 *
 *   1. the CRM backend signs a short-lived handoff token for the authenticated
 *      CRM user and its server-resolved tenant (POST /api/v1/connect/handoff);
 *   2. this page posts that token to Connect's existing exchange endpoint;
 *   3. Connect sets its own session cookies and the browser is sent to Connect.
 *
 * The token lives in this function's scope only: it is never written to
 * localStorage, a URL, a log line or React state. Identity is never taken from
 * anything the browser supplies — both servers derive it themselves.
 */

const trimSlash = (value: string) => value.replace(/\/+$/, "");

/** Where Connect is served. Override with NEXT_PUBLIC_CONNECT_URL. */
export const CONNECT_URL = trimSlash(
  process.env.NEXT_PUBLIC_CONNECT_URL || "https://meet.sellspark.in",
);

/** Where Connect's API is served. Production uses the same origin. */
export const CONNECT_API_URL = `${CONNECT_URL}/api`;

/** Validated Connect origin (protocol + host only). Null when misconfigured. */
let CONNECT_ORIGIN: string | null = null;
try {
  const u = new URL(CONNECT_URL);
  if (u.protocol === "https:" || u.protocol === "http:") {
    CONNECT_ORIGIN = u.origin;
  }
} catch { /* CONNECT_ORIGIN stays null */ }

/** Resolve a URL only when it is http(s) on the configured Connect origin. */
export function connectUrlTarget(url: string): string | null {
  if (!CONNECT_ORIGIN) return null;
  try {
    const u = new URL(url);
    if ((u.protocol !== "https:" && u.protocol !== "http:") || u.origin !== CONNECT_ORIGIN) {
      return null;
    }
    return u.toString();
  } catch {
    return null;
  }
}

export interface ConnectFailure {
  /** Backend code when the server sent one, otherwise a local category. */
  code: string;
  title: string;
  message: string;
  /** Set only for states an administrator controls. */
  adminAction?: string;
}

type ErrorBody = {
  // Connect answers { success: false, error: 'code', message }
  error?: string | { code?: string; message?: string };
  code?: string;
  message?: string;
};

function readBody(err: AxiosError<ErrorBody>): { code: string | null; message: string | null; status?: number } {
  const body = err.response?.data;
  const errorField = body?.error;
  const code =
    (typeof errorField === "object" ? errorField?.code : errorField) || body?.code || null;
  const message =
    (typeof errorField === "object" ? errorField?.message : undefined) || body?.message || null;
  return { code: code ? String(code) : null, message, status: err.response?.status };
}

/** Maps an actual backend outcome to guidance. Unknown codes stay generic. */
export function describeConnectFailure(err: unknown): ConnectFailure {
  if (!axios.isAxiosError(err)) {
    return {
      code: "unexpected_error",
      title: "Connect could not be opened",
      message: "Something went wrong before Connect was reached. Try again, and contact your administrator if it keeps happening.",
    };
  }

  if (!err.response) {
    return {
      code: "network_unavailable",
      title: "Connect is temporarily unavailable",
      message: "The request could not reach the service. Check your connection and try again.",
      adminAction: "If this persists, ask your administrator to confirm that Connect is running.",
    };
  }

  const { code, status } = readBody(err);

  switch (code) {
    case "UNAUTHORIZED":
      return {
        code,
        title: "Your session ended",
        message: "Sign in to the CRM again, then open Connect.",
      };
    case "PRINCIPAL_INELIGIBLE":
      return {
        code,
        title: "Your CRM account is not eligible for Connect",
        message: "Your CRM account or your organisation is not active, so Connect access cannot be requested.",
        adminAction: "Ask your CRM administrator to check that your account and organisation are active.",
      };
    case "SIGNING_UNAVAILABLE":
      return {
        code,
        title: "Connect is not configured",
        message: "This CRM deployment cannot issue a Connect sign-in right now.",
        adminAction: "Ask your CRM administrator to check the Connect integration configuration.",
      };
    case "IDENTITY_MISMATCH":
    case "INVALID_REQUEST":
      return {
        code,
        title: "Connect could not be opened",
        message: "The CRM could not confirm your identity for this request. Sign in again and retry.",
      };
    case "tenant_not_linked":
      return {
        code,
        title: "Your organisation is not connected to a workspace",
        message: "No Connect workspace is linked to your organization yet.",
        adminAction: "Ask your administrator to link your CRM organisation to a Connect workspace.",
      };
    case "unverified_identity":
      return {
        code,
        title: "Your Connect identity has not been verified",
        message: "Your CRM account is not linked and verified for Connect yet.",
        adminAction: "Ask your administrator to link your CRM user to a Connect account and verify it.",
      };
    case "inactive_principal":
      return {
        code,
        title: "Your Connect account is suspended",
        message: "This Connect account cannot sign in at the moment.",
        adminAction: "Contact your administrator.",
      };
    case "missing_membership":
      return {
        code,
        title: "You do not currently have access to a Connect workspace",
        message: "There is no active membership for you in the workspace your organisation uses.",
        adminAction: "Ask your administrator to add you to the Connect workspace.",
      };
    case "expired_handoff":
    case "replayed_handoff":
      return {
        code,
        title: "That sign-in link has expired",
        message: "The request is only valid for a short time. Open Connect again to get a new one.",
      };
    case "invalid_signature":
    case "invalid_service_authentication":
    case "invalid_claims":
      return {
        code,
        title: "Connect is temporarily unavailable",
        message: "Connect could not accept the CRM sign-in request.",
        adminAction: "Ask your administrator to check the CRM signing-key trust configuration.",
      };
    default:
      break;
  }

  if (status === 429) {
    return {
      code: code || "rate_limited",
      title: "Too many attempts",
      message: "Please wait a moment before trying again.",
    };
  }
  if (status && status >= 500) {
    return {
      code: code || "service_error",
      title: "Connect is temporarily unavailable",
      message: "The service could not complete the request. Try again shortly.",
    };
  }

  return {
    code: code || "unexpected_error",
    title: "Connect could not be opened",
    message: "The request was not accepted. Try again, and contact your administrator if it keeps happening.",
  };
}

/**
 * Requests a handoff from the CRM, exchanges it with Connect, then navigates.
 * Throws the original error so the caller can describe it; nothing is logged.
 */
export async function launchConnectSession(): Promise<void> {
  if (!CONNECT_ORIGIN) {
    throw new Error("CONNECT_NOT_CONFIGURED");
  }

  // Open a new tab synchronously from the user click to avoid popup blockers.
  // We open about:blank and navigate it ourselves after the handoff exchange,
  // so the handoff token never appears in the URL. noopener/noreferrer are
  // deliberately omitted: they can prevent the subsequent cross-origin
  // location.href assignment (leaving the tab stuck on about:blank), and we
  // own this window so there is no opener-relationship risk.
  const newTab = window.open("about:blank", "_blank");
  if (!newTab) {
    throw new Error("POPUP_BLOCKED");
  }

  try {
    const handoff = await connectApi.initiateHandoff();

    // Plain axios, not the CRM client: the CRM bearer token must not be sent to
    // Connect, and Connect's cookies belong to Connect's own origin.
    await axios.post(
      `${CONNECT_API_URL}/connect/exchange-crm-handoff`,
      { token: handoff.token },
      { withCredentials: true, timeout: 20_000, headers: { "Content-Type": "application/json" } },
    );

    // Navigate the already-opened tab to /chatapp; the handoff token never
    // appears in the URL. Connect's session cookies (set by the exchange,
    // sent with withCredentials: true) authenticate the new tab.
    newTab.location.href = CONNECT_ORIGIN + "/chatapp";
  } catch (e) {
    try { newTab.close(); } catch (_) { /* ignore */ }
    throw e;
  }
}
