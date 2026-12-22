import type { VercelRequest, VercelResponse } from "@vercel/node";
import { cacheGetJson, cacheSetJson } from "../../lib/cache.js";
import { requireEnv } from "../../lib/env.js";
import { getQueryString, readBodyJson, requireAuth, sendError, sendJson } from "../../lib/http.js";

const CACHE_TTL_SEC = 86400; // 24 hours

function stripSeasonSuffix(raw: string): string {
  return raw
    .replace(/\s*[-:]\s*season\s+\d+.*$/i, "")
    .replace(/\s+season\s+\d+.*$/i, "")
    .replace(/\s+s\d{1,2}(?:\s+e\d{1,3})?$/i, "")
    .replace(/\s*\(\d{4}\)\s*$/i, "")
    .trim();
}

function normTitle(s: string): string {
  return s.toLowerCase().replace(/[^a-z0-9]/g, "");
}

async function isEmbeddableYouTube(key: string): Promise<boolean> {
  try {
    const oe = await fetch(
      `https://www.youtube.com/oembed?url=${encodeURIComponent(`https://www.youtube.com/watch?v=${key}`)}&format=json`,
    );
    return oe.ok;
  } catch {
    return false;
  }
}

async function fetchJson(url: string): Promise<any> {
  const res = await fetch(url, { headers: { Accept: "application/json" } });
  if (!res.ok) throw new Error(`TMDB HTTP ${res.status}`);
  return res.json();
}

export default async function handler(req: VercelRequest, res: VercelResponse) {
  const user = await requireAuth(req, res);
  if (!user) return;

  if (req.method === "POST") {
    try {
      const body = await readBodyJson<{
        title?: string;
        year?: string;
        mediaType?: string;
        tmdbId?: number;
        trailerKey?: string;
      }>(req);
      const rawTitle = String(body?.title || "").trim();
      const year = String(body?.year || "").trim();
      const mediaTypeParam = String(body?.mediaType || "").trim().toLowerCase();
      const tmdbIdParam = Number(body?.tmdbId || 0);
      const trailerKey = String(body?.trailerKey || "").trim();
      if (!rawTitle || !/^[a-zA-Z0-9_-]{11}$/.test(trailerKey)) {
        return sendError(res, 400, "Invalid title or trailerKey");
      }
      if (!(await isEmbeddableYouTube(trailerKey))) {
        return sendError(res, 400, "YouTube video is not embeddable");
      }
      const cleanTitle = stripSeasonSuffix(rawTitle) || rawTitle;
      const mediaFilter = mediaTypeParam === "tv" || mediaTypeParam === "movie" ? mediaTypeParam : "";
      const cacheKey = `cat:images:${cleanTitle.toLowerCase()}:${year}:${mediaFilter || "any"}:${tmdbIdParam}:v3`;
      const existing = await cacheGetJson<{ ok: true; images: string[]; trailerKey?: string }>(cacheKey);
      const merged = {
        ok: true as const,
        images: Array.isArray(existing?.images) ? existing.images : [],
        trailerKey,
      };
      await cacheSetJson(cacheKey, merged, CACHE_TTL_SEC);
      return sendJson(res, 200, { ok: true, saved: true, trailerKey });
    } catch (e: any) {
      return sendError(res, 500, e?.message || "Failed to save trailerKey");
    }
  }

  const rawTitle = getQueryString(req, "title").trim();
  const year = getQueryString(req, "year").trim();
  const mediaTypeParam = getQueryString(req, "mediaType").trim().toLowerCase();
  const tmdbIdParam = Number(getQueryString(req, "tmdbId").trim() || "0");
  if (!rawTitle) {
    return sendError(res, 400, "Missing title");
  }
  const cleanTitle = stripSeasonSuffix(rawTitle) || rawTitle;
  const mediaFilter = mediaTypeParam === "tv" || mediaTypeParam === "movie" ? mediaTypeParam : "";

  const cacheKey = `cat:images:${cleanTitle.toLowerCase()}:${year}:${mediaFilter || "any"}:${tmdbIdParam}:v3`;
  try {
    const cached = await cacheGetJson<{ ok: true; images: string[]; trailerKey?: string }>(cacheKey);
    if (cached?.ok && Array.isArray(cached.images) && typeof cached.trailerKey === "string") {
      return sendJson(res, 200, cached, "private, max-age=3600");
    }

    const apiKey = requireEnv("TMDB_API_KEY");
    let matchId = tmdbIdParam > 0 ? tmdbIdParam : 0;
    let matchType: "movie" | "tv" = mediaFilter === "tv" ? "tv" : "movie";
    let matchBackdrop = "";

    if (matchId === 0) {
      const endpoint = mediaFilter ? `search/${mediaFilter}` : "search/multi";
      const searchUrl =
        `https://api.themoviedb.org/3/${endpoint}?api_key=${encodeURIComponent(apiKey)}` +
        `&query=${encodeURIComponent(cleanTitle)}&include_adult=false`;
      const searchData = await fetchJson(searchUrl);
      const results: any[] = Array.isArray(searchData?.results) ? searchData.results : [];
      const targetNorm = normTitle(cleanTitle);
      const targetYear = Number(year || "0");

      let bestScore = -1;
      let best: any = null;
      for (const r of results) {
        const mt = mediaFilter || String(r?.media_type || "");
        if (mt !== "movie" && mt !== "tv") continue;
        const candTitle = String(mt === "movie" ? r?.title || r?.original_title || "" : r?.name || r?.original_name || "").trim();
        const candNorm = normTitle(candTitle);
        const dateStr = String(r?.release_date || r?.first_air_date || "");
        const candYear = dateStr.length >= 4 ? Number(dateStr.slice(0, 4)) : 0;

        let score = 0;
        const exactTitle = candNorm === targetNorm;
        const partialTitle = !exactTitle && (candNorm.startsWith(targetNorm) || targetNorm.startsWith(candNorm));
        if (!exactTitle && !partialTitle) continue;

        if (exactTitle) score += 100;
        else score += 40;

        if (targetYear > 0 && candYear > 0) {
          const diff = Math.abs(targetYear - candYear);
          if (diff === 0) score += 60;
          else if (mt === "tv" && diff <= 10) score += Math.max(10, 45 - diff * 3);
          else if (diff <= 2) score += 25;
          else if (mt === "movie") continue;
        }
        if (r?.vote_count) score += Math.min(20, Math.log10(Number(r.vote_count) + 1) * 5);

        if (score > bestScore) {
          bestScore = score;
          best = { ...r, _mt: mt };
        }
      }
      if (best?.id && bestScore >= 65) {
        matchId = Number(best.id);
        matchType = best._mt === "tv" ? "tv" : "movie";
        matchBackdrop = String(best.backdrop_path || "");
      }
    }

    const images: string[] = [];
    let trailerKey = "";
    if (matchId > 0) {
      if (matchBackdrop) {
        images.push(`https://image.tmdb.org/t/p/w780${matchBackdrop}`);
      }
      const detailUrl = `https://api.themoviedb.org/3/${matchType}/${matchId}?api_key=${encodeURIComponent(apiKey)}&append_to_response=images,videos`;
      const detailData = await fetchJson(detailUrl);
      if (detailData?.backdrop_path) {
        const full = `https://image.tmdb.org/t/p/w780${detailData.backdrop_path}`;
        if (!images.includes(full)) images.unshift(full);
      }
      const backdrops: any[] = Array.isArray(detailData?.images?.backdrops) ? detailData.images.backdrops : [];
      for (const b of backdrops) {
        if (b?.file_path) {
          const full = `https://image.tmdb.org/t/p/w780${b.file_path}`;
          if (!images.includes(full)) images.push(full);
          if (images.length >= 6) break;
        }
      }
      if (images.length === 0 && Array.isArray(detailData?.images?.posters)) {
        for (const p of detailData.images.posters) {
          if (p?.file_path) {
            const full = `https://image.tmdb.org/t/p/w780${p.file_path}`;
            if (!images.includes(full)) images.push(full);
            if (images.length >= 4) break;
          }
        }
      }
      const vids: any[] = Array.isArray(detailData?.videos?.results) ? detailData.videos.results : [];
      const candidates: string[] = [];
      for (const v of vids) {
        if (v?.site === "YouTube" && v?.key && v?.type === "Trailer") candidates.push(String(v.key));
      }
      for (const v of vids) {
        if (v?.site === "YouTube" && v?.key && (v?.type === "Teaser" || v?.type === "Clip")) {
          const k = String(v.key);
          if (!candidates.includes(k)) candidates.push(k);
        }
      }
      for (const key of candidates.slice(0, 4)) {
        if (await isEmbeddableYouTube(key)) {
          trailerKey = key;
          break;
        }
      }
    }

    const payload = { ok: true as const, images, trailerKey };
    await cacheSetJson(cacheKey, payload, CACHE_TTL_SEC);
    return sendJson(res, 200, payload, "private, max-age=3600");
  } catch (e: any) {
    return sendError(res, 500, e?.message || "Failed to fetch title images");
  }
}
