import type { VercelRequest, VercelResponse } from "@vercel/node";
import { checkRateLimit } from "../../lib/cache.js";
import { getRawVodDetailCached, sanitizeVodDetailForClient } from "../../lib/catalog.js";
import { getQueryString, requireAuth, sendError, sendJson } from "../../lib/http.js";

export default async function handler(req: VercelRequest, res: VercelResponse) {
  const claims = await requireAuth(req, res);
  if (!claims) return;

  const rl = await checkRateLimit(`rl:vod:${claims.sub}`, 45, 60);
  if (!rl.allowed) {
    return sendError(res, 429, "Rate limit exceeded");
  }

  const vodId = Number.parseInt(getQueryString(req, "id", "0"), 10) || 0;
  const audioType = Number.parseInt(getQueryString(req, "audioType", "0"), 10) || 0;
  if (vodId <= 0) {
    return sendError(res, 400, "Invalid vod id");
  }
  try {
    const raw = await getRawVodDetailCached(vodId, audioType);
    return sendJson(res, 200, { ok: true, detail: sanitizeVodDetailForClient(raw) });
  } catch (e: any) {
    return sendError(res, 502, e?.message || "Failed loading VOD detail");
  }
}
