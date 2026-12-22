import type { VercelRequest, VercelResponse } from "@vercel/node";
import { checkRateLimit } from "../../lib/cache.js";
import { searchVodCached } from "../../lib/catalog.js";
import { getQueryString, requireAuth, sendError, sendJson } from "../../lib/http.js";

export default async function handler(req: VercelRequest, res: VercelResponse) {
  const claims = await requireAuth(req, res);
  if (!claims) return;

  const rl = await checkRateLimit(`rl:search:${claims.sub}`, 60, 60);
  if (!rl.allowed) {
    return sendError(res, 429, "Search rate limit exceeded");
  }

  const kw = getQueryString(req, "kw").trim();
  const page = Math.max(1, Number.parseInt(getQueryString(req, "page", "1"), 10) || 1);
  if (!kw) {
    return sendError(res, 400, "Missing search keyword");
  }
  try {
    const items = await searchVodCached(kw, page);
    return sendJson(res, 200, { ok: true, items });
  } catch (e: any) {
    return sendError(res, 502, e?.message || "Search failed");
  }
}
