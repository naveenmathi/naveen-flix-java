import crypto from "node:crypto";
import type { VercelRequest, VercelResponse } from "@vercel/node";
import { cacheSetJson, checkRateLimit } from "../../../lib/cache.js";
import { buildGoogleAuthUrl } from "../../../lib/google.js";
import { getClientIp, getPublicBaseUrl, getQueryString, sendError } from "../../../lib/http.js";

export interface OAuthStateRecord {
  mode: "phone" | "tv" | "admin";
  deviceId: string;
  deviceName: string;
  platform: string;
  appVersion: number;
  tvCode?: string;
}

export default async function handler(req: VercelRequest, res: VercelResponse) {
  try {
    const ip = getClientIp(req);
    const rl = await checkRateLimit(`rl:oauth:${ip}`, 20, 60);
    if (!rl.allowed) {
      return sendError(res, 429, "Too many login attempts, please wait a minute");
    }

    const redirectTarget = getQueryString(req, "redirect");
    const tvCode = getQueryString(req, "tvCode").replace(/[^A-Za-z0-9]/g, "").toUpperCase();
    const deviceId = getQueryString(req, "deviceId", "phone_" + crypto.randomBytes(4).toString("hex")).slice(0, 128);
    const deviceName = getQueryString(req, "deviceName", "Android").slice(0, 80);
    const platform = getQueryString(req, "platform", "phone");
    const appVersion = Number.parseInt(getQueryString(req, "appVersion", "0"), 10) || 0;

    const state = crypto.randomBytes(24).toString("base64url");
    const stateRecord: OAuthStateRecord =
      redirectTarget === "/admin"
        ? { mode: "admin", deviceId: "admin-web", deviceName: "Web Browser", platform: "web", appVersion: 0 }
        : tvCode
          ? { mode: "tv", deviceId: "", deviceName: "", platform: "tv", appVersion: 0, tvCode }
          : { mode: "phone", deviceId, deviceName, platform, appVersion };

    await cacheSetJson(`oauth:state:${state}`, stateRecord, 300);

    const redirectUri = `${getPublicBaseUrl(req)}/api/auth/google/callback`;
    const authUrl = buildGoogleAuthUrl({ redirectUri, state });

    res.status(302);
    res.setHeader("Location", authUrl);
    res.end();
  } catch (e: any) {
    sendError(res, 500, e?.message || "Failed to initiate Google login");
  }
}
