import type { VercelRequest, VercelResponse } from "@vercel/node";
import { checkRateLimit } from "../../lib/cache.js";
import { getRawVodDetailCached, getSharedUpstreamSession } from "../../lib/catalog.js";
import { buildCdnHeaders, fetchAndPresignM3u8, signCdnUrl } from "../../lib/filmtv.js";
import { readBodyJson, requireAuth, sendError, sendJson } from "../../lib/http.js";

export default async function handler(req: VercelRequest, res: VercelResponse) {
  if (req.method !== "POST") {
    return sendError(res, 405, "Method not allowed");
  }

  const claims = await requireAuth(req, res);
  if (!claims) return;

  const rl = await checkRateLimit(`rl:sign:${claims.sub}`, 30, 60);
  if (!rl.allowed) {
    return sendError(res, 429, "Too many stream sign requests, please wait a moment");
  }

  try {
    const body = await readBodyJson<{
      vodId?: number;
      audioType?: number;
      epIndex?: number;
      useBackup?: boolean;
    }>(req);

    const vodId = Number(body.vodId || 0);
    const audioType = Number(body.audioType || 0);
    const epIndex = Math.max(0, Number(body.epIndex || 0));
    const useBackup = Boolean(body.useBackup);

    if (vodId <= 0) {
      return sendError(res, 400, "Invalid vodId");
    }

    const [detail, session] = await Promise.all([
      getRawVodDetailCached(vodId, audioType),
      getSharedUpstreamSession(),
    ]);

    if (!detail.episodes || epIndex >= detail.episodes.length) {
      return sendError(res, 404, "Episode not found");
    }

    const ep = detail.episodes[epIndex];
    const headers = buildCdnHeaders(session);
    const expiresAt = Date.now() + 3600 * 1000;

    if (ep.streamType === "m3u8") {
      const playlistText = await fetchAndPresignM3u8(ep.rawUrl, session, useBackup);
      return sendJson(res, 200, {
        ok: true,
        streamType: "m3u8",
        playlistText,
        headers,
        expiresAt,
      });
    }

    const primarySigned = signCdnUrl(ep.rawUrl, session, false);
    const backupSigned = session.backupDomain ? signCdnUrl(ep.rawUrl, session, true) : "";

    return sendJson(res, 200, {
      ok: true,
      streamType: ep.streamType,
      signedUrl: useBackup && backupSigned ? backupSigned : primarySigned,
      backupSignedUrl: useBackup ? primarySigned : backupSigned,
      headers,
      expiresAt,
    });
  } catch (e: any) {
    return sendError(res, 502, e?.message || "Failed to sign stream");
  }
}
