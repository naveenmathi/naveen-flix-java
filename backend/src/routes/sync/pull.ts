import type { VercelRequest, VercelResponse } from "@vercel/node";
import { getSql } from "../../lib/db.js";
import { getQueryString, requireAuth, sendError, sendJson } from "../../lib/http.js";

export default async function handler(req: VercelRequest, res: VercelResponse) {
  const claims = await requireAuth(req, res);
  if (!claims) return;

  const since = Math.max(0, Number.parseInt(getQueryString(req, "since", "0"), 10) || 0);
  try {
    const sql = getSql();
    const [historyRows, epRows, settingRows] = await sql.transaction([
      sql`
        SELECT vod_id, title, pic, year, score, lang, audio_type, ep_index, ep_title,
               position_ms, duration_ms, is_torrent, stream_url, torrent_item_json,
               sub_name, sub_source_url, updated_at
        FROM watch_history
        WHERE user_id = ${claims.sub} AND updated_at > ${since}
        ORDER BY updated_at DESC
        LIMIT 100
      `,
      sql`
        SELECT vod_id, ep_index, position_ms, duration_ms, updated_at
        FROM episode_progress
        WHERE user_id = ${claims.sub} AND updated_at > ${since}
        ORDER BY updated_at DESC
        LIMIT 500
      `,
      sql`
        SELECT settings_json, updated_at
        FROM user_settings
        WHERE user_id = ${claims.sub} AND updated_at > ${since}
        LIMIT 1
      `,
    ]);

    return sendJson(res, 200, {
      ok: true,
      serverTimeMs: Date.now(),
      watchHistory: historyRows.map((r: any) => ({
        vodId: Number(r.vod_id),
        title: String(r.title || ""),
        pic: String(r.pic || ""),
        year: String(r.year || ""),
        score: String(r.score || ""),
        lang: String(r.lang || ""),
        audioType: Number(r.audio_type || 0),
        epIndex: Number(r.ep_index || 0),
        epTitle: String(r.ep_title || ""),
        positionMs: Number(r.position_ms || 0),
        durationMs: Number(r.duration_ms || 0),
        isTorrent: Boolean(r.is_torrent),
        streamUrl: String(r.stream_url || ""),
        torrentItemJson: String(r.torrent_item_json || ""),
        subName: String(r.sub_name || ""),
        subSourceUrl: String(r.sub_source_url || ""),
        updatedAt: Number(r.updated_at || 0),
      })),
      episodeProgress: epRows.map((r: any) => ({
        vodId: Number(r.vod_id),
        epIndex: Number(r.ep_index),
        positionMs: Number(r.position_ms || 0),
        durationMs: Number(r.duration_ms || 0),
        updatedAt: Number(r.updated_at || 0),
      })),
      settings: settingRows.length
        ? {
            data: settingRows[0].settings_json || {},
            updatedAt: Number(settingRows[0].updated_at || 0),
          }
        : null,
    });
  } catch (e: any) {
    return sendError(res, 500, e?.message || "Sync pull failed");
  }
}
