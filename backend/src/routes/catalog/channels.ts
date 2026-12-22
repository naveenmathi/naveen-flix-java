import type { VercelRequest, VercelResponse } from "@vercel/node";
import { getChannelsCached } from "../../lib/catalog.js";
import { requireAuth, sendError, sendJson } from "../../lib/http.js";

export default async function handler(req: VercelRequest, res: VercelResponse) {
  const claims = await requireAuth(req, res);
  if (!claims) return;
  try {
    const channels = await getChannelsCached();
    return sendJson(res, 200, { ok: true, channels });
  } catch (e: any) {
    return sendError(res, 502, e?.message || "Failed loading channels");
  }
}
