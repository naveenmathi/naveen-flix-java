import type { VercelRequest, VercelResponse } from "@vercel/node";
import { getTopicVideosCached } from "../../lib/catalog.js";
import { getQueryString, requireAuth, sendError, sendJson } from "../../lib/http.js";

export default async function handler(req: VercelRequest, res: VercelResponse) {
  const claims = await requireAuth(req, res);
  if (!claims) return;

  const topicId = Number.parseInt(getQueryString(req, "id", "0"), 10) || 0;
  const page = Math.max(1, Number.parseInt(getQueryString(req, "page", "1"), 10) || 1);
  if (topicId <= 0) {
    return sendError(res, 400, "Invalid topic id");
  }
  try {
    const items = await getTopicVideosCached(topicId, page);
    return sendJson(res, 200, { ok: true, items });
  } catch (e: any) {
    return sendError(res, 502, e?.message || "Failed loading topic");
  }
}
