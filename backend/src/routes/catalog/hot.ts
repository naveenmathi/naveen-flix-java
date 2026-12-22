import type { VercelRequest, VercelResponse } from "@vercel/node";
import { getHotSearchCached } from "../../lib/catalog.js";
import { requireAuth, sendError, sendJson } from "../../lib/http.js";

export default async function handler(req: VercelRequest, res: VercelResponse) {
  const claims = await requireAuth(req, res);
  if (!claims) return;
  try {
    const keywords = await getHotSearchCached();
    return sendJson(res, 200, { ok: true, keywords });
  } catch (e: any) {
    return sendError(res, 502, e?.message || "Failed loading hot search");
  }
}
