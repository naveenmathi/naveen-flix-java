import crypto from "node:crypto";
import QRCode from "qrcode";
import type { VercelRequest, VercelResponse } from "@vercel/node";
import { cacheSetJson, checkRateLimit } from "../../../lib/cache.js";
import { getClientIp, getPublicBaseUrl, readBodyJson, sendError, sendJson } from "../../../lib/http.js";
import type { IssuedAuthResponse } from "../../../lib/session.js";

export interface TvPairState {
  status: "pending" | "authorized";
  deviceId: string;
  deviceName: string;
  appVersion: number;
  session?: IssuedAuthResponse;
}

const CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

function generatePairCode(): string {
  const bytes = crypto.randomBytes(6);
  let out = "";
  for (let i = 0; i < 6; i++) {
    out += CHARS[bytes[i] % CHARS.length];
  }
  return out;
}

export default async function handler(req: VercelRequest, res: VercelResponse) {
  if (req.method !== "POST") {
    return sendError(res, 405, "Method not allowed");
  }
  const rl = await checkRateLimit(`rl:tvcode:${getClientIp(req)}`, 15, 60);
  if (!rl.allowed) {
    return sendError(res, 429, "Too many pairing code requests");
  }

  try {
    const body = await readBodyJson<{
      deviceId?: string;
      deviceName?: string;
      appVersion?: number;
    }>(req);

    const code = generatePairCode();
    const pairState: TvPairState = {
      status: "pending",
      deviceId: String(body.deviceId || "tv_" + code).slice(0, 128),
      deviceName: String(body.deviceName || "Android TV").slice(0, 80),
      appVersion: Number(body.appVersion || 0),
    };

    await cacheSetJson(`tv:pair:${code}`, pairState, 300);

    const base = getPublicBaseUrl(req);
    const shortUrl = `${base}/tv`;
    const verifyUrl = `${base}/tv?code=${code}`;
    const dataUrl = await QRCode.toDataURL(verifyUrl, {
      width: 320,
      margin: 2,
      color: { dark: "#000000", light: "#FFFFFF" },
    });
    const qrPngBase64 = dataUrl.replace(/^data:image\/png;base64,/, "");

    return sendJson(res, 200, {
      ok: true,
      code,
      shortUrl,
      verifyUrl,
      qrPngBase64,
      expiresInSec: 300,
    });
  } catch (e: any) {
    return sendError(res, 500, e?.message || "Failed to generate TV code");
  }
}
