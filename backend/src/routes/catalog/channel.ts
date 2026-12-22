import type { VercelRequest, VercelResponse } from "@vercel/node";
import { getChannelSectionsCached } from "../../lib/catalog.js";
import { getQueryString, requireAuth, sendError, sendJson } from "../../lib/http.js";

export default async function handler(req: VercelRequest, res: VercelResponse) {
  const claims = await requireAuth(req, res);
  if (!claims) return;

  const channelId = Number.parseInt(getQueryString(req, "id", "520"), 10) || 520;
  const page = Math.max(1, Number.parseInt(getQueryString(req, "page", "1"), 10) || 1);
  try {
    const sections = await getChannelSectionsCached(channelId, page);
    return sendJson(res, 200, { ok: true, sections });
  } catch (e: any) {
    return sendError(res, 502, e?.message || "Failed loading channel");
  }
}
