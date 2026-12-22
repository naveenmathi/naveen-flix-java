import crypto from "node:crypto";
import type { VercelRequest, VercelResponse } from "@vercel/node";
import { isAdminEmail, setAdminCookie, signAdminCookieValue } from "../../../lib/admin.js";
import { cacheGetJson, cachePopJson, cacheSetJson } from "../../../lib/cache.js";
import { upsertGoogleUser } from "../../../lib/db.js";
import { exchangeGoogleCodeForUser } from "../../../lib/google.js";
import { getPublicBaseUrl, getQueryString, sendHtml } from "../../../lib/http.js";
import { issueSessionForUser } from "../../../lib/session.js";
import type { OAuthStateRecord } from "./start.js";
import type { TvPairState } from "../tv/code.js";

function escHtml(s: string): string {
  return String(s || "").replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c] || c));
}

function renderPage(title: string, message: string, deepLinkUrl?: string) {
  const safeTitle = escHtml(title);
  const safeMsg = escHtml(message);
  return `<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width,initial-scale=1" />
  <title>${safeTitle} — NaveenFlix</title>
  <style>
    body{margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;background:#0a0708;color:#fff;font-family:system-ui,-apple-system,sans-serif;padding:20px}
    .card{max-width:420px;width:100%;background:#140e10;border:1px solid #35181c;border-radius:16px;padding:28px;text-align:center}
    .brand{color:#e50914;font-weight:800;font-size:20px;letter-spacing:1px;margin-bottom:16px}
    h1{font-size:20px;margin:0 0 10px}
    p{color:#b0b3b8;font-size:14px;line-height:1.5;margin:0 0 20px}
    .btn{display:inline-block;background:#e50914;color:#fff;text-decoration:none;font-weight:700;padding:12px 24px;border-radius:10px}
  </style>
  ${deepLinkUrl ? `<meta http-equiv="refresh" content="0;url=${deepLinkUrl}" />` : ""}
</head>
<body>
  <div class="card">
    <div class="brand">◆ NAVEENFLIX</div>
    <h1>${safeTitle}</h1>
    <p>${safeMsg}</p>
    ${deepLinkUrl ? `<a class="btn" href="${deepLinkUrl}">Return to NaveenFlix App</a>` : ""}
  </div>
</body>
</html>`;
}

export default async function handler(req: VercelRequest, res: VercelResponse) {
  const err = getQueryString(req, "error");
  if (err) {
    return sendHtml(res, 400, renderPage("Sign-In Cancelled", `Google sign-in returned: ${err}`));
  }

  const code = getQueryString(req, "code");
  const state = getQueryString(req, "state");
  if (!code || !state) {
    return sendHtml(res, 400, renderPage("Invalid Request", "Missing OAuth code or state parameter."));
  }

  const stateRecord = await cachePopJson<OAuthStateRecord>(`oauth:state:${state}`);
  if (!stateRecord) {
    return sendHtml(res, 400, renderPage("Session Expired", "Your sign-in link expired. Please try again in the app."));
  }

  try {
    const redirectUri = `${getPublicBaseUrl(req)}/api/auth/google/callback`;
    const gUser = await exchangeGoogleCodeForUser({ code, redirectUri });
    const dbUser = await upsertGoogleUser(gUser);

    if (stateRecord.mode === "admin") {
      if (!isAdminEmail(dbUser.email)) {
        return sendHtml(
          res,
          403,
          renderPage(
            "Access Denied",
            "Signed-in account is not authorized to access the admin panel.",
          ),
        );
      }
      const adminToken = await signAdminCookieValue(dbUser.email, dbUser.id);
      const isHttps = getPublicBaseUrl(req).startsWith("https://");
      setAdminCookie(res, adminToken, isHttps);
      res.status(302);
      res.setHeader("Location", "/admin");
      res.end();
      return;
    }

    if (stateRecord.mode === "tv" && stateRecord.tvCode) {
      const pairKey = `tv:pair:${stateRecord.tvCode}`;
      const pairState = await cacheGetJson<TvPairState>(pairKey);
      if (!pairState) {
        return sendHtml(res, 400, renderPage("TV Code Expired", "That TV pairing code expired. Generate a new code on your TV."));
      }
      const issued = await issueSessionForUser({
        user: dbUser,
        deviceId: pairState.deviceId,
        deviceName: pairState.deviceName || "Android TV",
        platform: "tv",
        appVersion: pairState.appVersion || 0,
      });
      await cacheSetJson<TvPairState>(
        pairKey,
        { ...pairState, status: "authorized", session: issued },
        180,
      );
      return sendHtml(
        res,
        200,
        renderPage(
          "TV Linked!",
          `Signed in as ${dbUser.email}. Your Android TV will log in automatically within a few seconds—you can close this tab.`,
        ),
      );
    }

    // Phone browser login -> redirect to naveenflix://auth?ticket=...
    const ticket = crypto.randomBytes(24).toString("base64url");
    await cacheSetJson(
      `oauth:ticket:${ticket}`,
      {
        user: dbUser,
        deviceId: stateRecord.deviceId,
        deviceName: stateRecord.deviceName,
        platform: stateRecord.platform || "phone",
        appVersion: stateRecord.appVersion || 0,
      },
      180,
    );

    const deepLink = `naveenflix://auth?ticket=${encodeURIComponent(ticket)}`;
    return sendHtml(
      res,
      200,
      renderPage("Signed In!", `Welcome ${dbUser.displayName || dbUser.email}. Returning you to NaveenFlix...`, deepLink),
    );
  } catch (e: any) {
    return sendHtml(res, 500, renderPage("Authentication Failed", e?.message || "Could not verify Google account."));
  }
}
