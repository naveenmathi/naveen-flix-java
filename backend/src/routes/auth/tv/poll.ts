import type { VercelRequest, VercelResponse } from "@vercel/node";
import { cacheDel, cacheGetJson, checkRateLimit } from "../../../lib/cache.js";
import { getClientIp, getQueryString, sendError, sendJson } from "../../../lib/http.js";
import type { TvPairState } from "./code.js";

export default async function handler(req: VercelRequest, res: VercelResponse) {
  const rl = await checkRateLimit(`rl:tvpoll:${getClientIp(req)}`, 60, 60);
  if (!rl.allowed) {
    return sendError(res, 429, "Polling too fast");
  }

  const code = getQueryString(req, "code").replace(/[^A-Za-z0-9]/g, "").toUpperCase();
  if (!code) {
    return sendError(res, 400, "Missing code");
  }

  const key = `tv:pair:${code}`;
  const state = await cacheGetJson<TvPairState>(key);
  if (!state) {
    return sendJson(res, 200, { ok: true, status: "expired" });
  }
  if (state.status !== "authorized" || !state.session) {
    return sendJson(res, 200, { ok: true, status: "pending" });
  }

  await cacheDel(key);
  return sendJson(res, 200, {
    ok: true,
    status: "authorized",
    ...state.session,
  });
}
