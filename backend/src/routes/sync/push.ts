import type { VercelRequest, VercelResponse } from "@vercel/node";
import { getSql } from "../../lib/db.js";
import { readBodyJson, requireAuth, sendError, sendJson } from "../../lib/http.js";

interface WatchHistoryPushItem {
  vodId: number;
  title?: string;
  pic?: string;
  year?: string;
  score?: string;
  lang?: string;
  audioType?: number;
  epIndex?: number;
  epTitle?: string;
  positionMs?: number;
  durationMs?: number;
  isTorrent?: boolean;
  streamUrl?: string;
  torrentItemJson?: string;
  subName?: string;
  subSourceUrl?: string;
  updatedAt?: number;
}

interface EpProgressPushItem {
  vodId: number;
  epIndex: number;
  positionMs: number;
  durationMs: number;
  updatedAt?: number;
}

export default async function handler(req: VercelRequest, res: VercelResponse) {
  if (req.method !== "POST") {
    return sendError(res, 405, "Method not allowed");
  }
  const claims = await requireAuth(req, res);
  if (!claims) return;

  try {
    const body = await readBodyJson<{
      watchHistory?: WatchHistoryPushItem[];
      episodeProgress?: EpProgressPushItem[];
      deletedVodIds?: number[];
      settings?: { data: Record<string, unknown>; updatedAt?: number };
    }>(req);

    const sql = getSql();
    const nowMs = Date.now();
    const queries: any[] = [];

    const deletedVodIds = Array.isArray(body.deletedVodIds) ? body.deletedVodIds.slice(0, 50) : [];
    for (const rawId of deletedVodIds) {
      const vodId = Number(rawId || 0);
      if (vodId <= 0) continue;
      queries.push(sql`DELETE FROM watch_history WHERE user_id = ${claims.sub} AND vod_id = ${vodId}`);
      queries.push(sql`DELETE FROM episode_progress WHERE user_id = ${claims.sub} AND vod_id = ${vodId}`);
    }

    const historyItems = Array.isArray(body.watchHistory) ? body.watchHistory.slice(0, 50) : [];
    for (const h of historyItems) {
      const vodId = Number(h.vodId || 0);
      if (vodId <= 0) continue;
      const updatedAt = Math.min(nowMs + 60_000, Math.max(1, Number(h.updatedAt || nowMs)));
      queries.push(sql`
        INSERT INTO watch_history (
          user_id, vod_id, title, pic, year, score, lang, audio_type,
          ep_index, ep_title, position_ms, duration_ms, is_torrent,
          stream_url, torrent_item_json, sub_name, sub_source_url, updated_at
        ) VALUES (
          ${claims.sub}, ${vodId}, ${String(h.title || "")}, ${String(h.pic || "")},
          ${String(h.year || "")}, ${String(h.score || "")}, ${String(h.lang || "")}, ${Number(h.audioType || 0)},
          ${Number(h.epIndex || 0)}, ${String(h.epTitle || "")}, ${Math.max(0, Number(h.positionMs || 0))},
          ${Math.max(0, Number(h.durationMs || 0))}, ${Boolean(h.isTorrent)},
          ${String(h.streamUrl || "")}, ${String(h.torrentItemJson || "")},
          ${String(h.subName || "")}, ${String(h.subSourceUrl || "")}, ${updatedAt}
        )
        ON CONFLICT (user_id, vod_id) DO UPDATE SET
          title = EXCLUDED.title,
          pic = EXCLUDED.pic,
          year = EXCLUDED.year,
          score = EXCLUDED.score,
          lang = EXCLUDED.lang,
          audio_type = EXCLUDED.audio_type,
          ep_index = EXCLUDED.ep_index,
          ep_title = EXCLUDED.ep_title,
          position_ms = EXCLUDED.position_ms,
          duration_ms = EXCLUDED.duration_ms,
          is_torrent = EXCLUDED.is_torrent,
          stream_url = EXCLUDED.stream_url,
          torrent_item_json = EXCLUDED.torrent_item_json,
          sub_name = CASE WHEN EXCLUDED.sub_name <> '' THEN EXCLUDED.sub_name ELSE watch_history.sub_name END,
          sub_source_url = CASE WHEN EXCLUDED.sub_source_url <> '' THEN EXCLUDED.sub_source_url ELSE watch_history.sub_source_url END,
          updated_at = EXCLUDED.updated_at
        WHERE EXCLUDED.updated_at >= watch_history.updated_at
      `);
    }

    const epItems = Array.isArray(body.episodeProgress) ? body.episodeProgress.slice(0, 100) : [];
    for (const ep of epItems) {
      const vodId = Number(ep.vodId || 0);
      const epIndex = Number(ep.epIndex ?? -1);
      if (vodId <= 0 || epIndex < 0) continue;
      const updatedAt = Math.min(nowMs + 60_000, Math.max(1, Number(ep.updatedAt || nowMs)));
      queries.push(sql`
        INSERT INTO episode_progress (user_id, vod_id, ep_index, position_ms, duration_ms, updated_at)
        VALUES (
          ${claims.sub}, ${vodId}, ${epIndex},
          ${Math.max(0, Number(ep.positionMs || 0))},
          ${Math.max(0, Number(ep.durationMs || 0))},
          ${updatedAt}
        )
        ON CONFLICT (user_id, vod_id, ep_index) DO UPDATE SET
          position_ms = EXCLUDED.position_ms,
          duration_ms = EXCLUDED.duration_ms,
          updated_at = EXCLUDED.updated_at
        WHERE EXCLUDED.updated_at >= episode_progress.updated_at
      `);
    }

    if (body.settings && body.settings.data && typeof body.settings.data === "object") {
      const updatedAt = Math.min(nowMs + 60_000, Math.max(1, Number(body.settings.updatedAt || nowMs)));
      queries.push(sql`
        INSERT INTO user_settings (user_id, settings_json, updated_at)
        VALUES (${claims.sub}, ${JSON.stringify(body.settings.data)}::jsonb, ${updatedAt})
        ON CONFLICT (user_id) DO UPDATE SET
          settings_json = EXCLUDED.settings_json,
          updated_at = EXCLUDED.updated_at
        WHERE EXCLUDED.updated_at >= user_settings.updated_at
      `);
    }

    if (historyItems.length > 0) {
      queries.push(sql`
        DELETE FROM watch_history
        WHERE user_id = ${claims.sub}
          AND vod_id NOT IN (
            SELECT vod_id FROM watch_history
            WHERE user_id = ${claims.sub}
            ORDER BY updated_at DESC
            LIMIT 100
          )
      `);
      queries.push(sql`
        DELETE FROM episode_progress
        WHERE user_id = ${claims.sub}
          AND vod_id NOT IN (
            SELECT vod_id FROM watch_history WHERE user_id = ${claims.sub}
          )
      `);
    }

    if (epItems.length > 0) {
      queries.push(sql`
        DELETE FROM episode_progress
        WHERE user_id = ${claims.sub}
          AND (vod_id, ep_index) NOT IN (
            SELECT vod_id, ep_index FROM episode_progress
            WHERE user_id = ${claims.sub}
            ORDER BY updated_at DESC
            LIMIT 500
          )
      `);
    }

    if (queries.length > 0) {
      await sql.transaction(queries);
    }

    return sendJson(res, 200, { ok: true, serverTimeMs: nowMs, applied: queries.length });
  } catch (e: any) {
    return sendError(res, 500, e?.message || "Sync push failed");
  }
}
