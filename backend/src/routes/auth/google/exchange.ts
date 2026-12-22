import type { VercelRequest, VercelResponse } from "@vercel/node";
import { cachePopJson, checkRateLimit } from "../../../lib/cache.js";
import type { DbUser } from "../../../lib/db.js";
import { getClientIp, readBodyJson, sendError, sendJson } from "../../../lib/http.js";
import { issueSessionForUser } from "../../../lib/session.js";

interface TicketRecord {
  user: DbUser;
  deviceId: string;
  deviceName: string;
  platform: string;
  appVersion: number;
}

export default async function handler(req: VercelRequest, res: VercelResponse) {
  if (req.method !== "POST") {
    return sendError(res, 405, "Method not allowed");
  }

  const rl = await checkRateLimit(`rl:exchange:${getClientIp(req)}`, 20, 60);
  if (!rl.allowed) {
    return sendError(res, 429, "Too many requests");
  }

  try {
    const body = await readBodyJson<{
      ticket?: string;
      deviceId?: string;
      deviceName?: string;
      platform?: string;
      appVersion?: number;
    }>(req);

    const ticket = String(body.ticket || "").trim();
    if (!ticket) {
      return sendError(res, 400, "Missing ticket");
    }

    const rec = await cachePopJson<TicketRecord>(`oauth:ticket:${ticket}`);
    if (!rec || !rec.user) {
      return sendError(res, 401, "Invalid or expired login ticket");
    }

    const session = await issueSessionForUser({
      user: rec.user,
      deviceId: body.deviceId || rec.deviceId,
      deviceName: body.deviceName || rec.deviceName,
      platform: body.platform || rec.platform || "phone",
      appVersion: Number(body.appVersion ?? rec.appVersion ?? 0),
    });

    return sendJson(res, 200, { ok: true, ...session });
  } catch (e: any) {
    return sendError(res, 500, e?.message || "Failed to exchange ticket");
  }
}
