import type { VercelRequest, VercelResponse } from "@vercel/node";
import { cacheGetJson, cacheSetJson } from "../../lib/cache.js";
import { getUserPreferredLanguage, SUPPORTED_LANGUAGES } from "../../lib/db.js";
import { requireEnv } from "../../lib/env.js";
import { requireAuth, sendError, sendJson } from "../../lib/http.js";

export interface TamilTrendingItem {
  tmdbId: number;
  imdbId: string;
  mediaType: "movie" | "tv";
  isSeries: boolean;
  title: string;
  year: string;
  pic: string;
  backdrop?: string;
  score: string;
  overview: string;
}

interface TrendingPayload {
  ok: true;
  language: string;
  languageName: string;
  movies: TamilTrendingItem[];
  series: TamilTrendingItem[];
  tvShows: TamilTrendingItem[];
}

const CACHE_TTL_SEC = 21600; // 6 hours

async function fetchJson(url: string): Promise<any> {
  const res = await fetch(url, { headers: { Accept: "application/json" } });
  if (!res.ok) {
    throw new Error(`TMDB HTTP ${res.status}`);
  }
  return res.json();
}

async function fetchImdbId(apiKey: string, mediaType: "movie" | "tv", tmdbId: number): Promise<string> {
  try {
    const data = await fetchJson(
      `https://api.themoviedb.org/3/${mediaType}/${tmdbId}/external_ids?api_key=${encodeURIComponent(apiKey)}`,
    );
    return typeof data?.imdb_id === "string" ? data.imdb_id.trim() : "";
  } catch {
    return "";
  }
}

async function mapTmdbList(
  apiKey: string,
  rawList: any[],
  mediaType: "movie" | "tv",
): Promise<TamilTrendingItem[]> {
  const seen = new Set<number>();
  const deduped: any[] = [];
  for (const r of rawList) {
    const id = Number(r?.id || 0);
    if (!id || seen.has(id)) continue;
    seen.add(id);
    deduped.push(r);
  }

  const items = await Promise.all(
    deduped.slice(0, 36).map(async (r, idx): Promise<TamilTrendingItem | null> => {
      const tmdbId = Number(r?.id || 0);
      const title = String(
        mediaType === "movie" ? r?.title || r?.original_title || "" : r?.name || r?.original_name || "",
      ).trim();
      const posterPath = String(r?.poster_path || "").trim();
      if (!tmdbId || !title || !posterPath) return null;

      const dateStr = String(mediaType === "movie" ? r?.release_date || "" : r?.first_air_date || "").trim();
      const todayIso = new Date().toISOString().slice(0, 10);
      if (!dateStr || dateStr > todayIso) return null;
      const year = dateStr.length >= 4 ? dateStr.slice(0, 4) : "";
      const voteAvg = Number(r?.vote_average || 0);
      const score = voteAvg > 0 ? voteAvg.toFixed(1) : "";
      const imdbId = idx < 20 ? await fetchImdbId(apiKey, mediaType, tmdbId) : "";

      const backdropPath = String(r?.backdrop_path || "").trim();
      return {
        tmdbId,
        imdbId,
        mediaType,
        isSeries: mediaType === "tv",
        title,
        year,
        pic: `https://image.tmdb.org/t/p/w342${posterPath}`,
        backdrop: backdropPath ? `https://image.tmdb.org/t/p/w780${backdropPath}` : "",
        score,
        overview: String(r?.overview || "").trim(),
      };
    }),
  );

  return items.filter((x): x is TamilTrendingItem => x !== null);
}

async function fetchDiscoverPages(
  apiKey: string,
  mediaType: "movie" | "tv",
  lang: string,
  extraQuery = "",
): Promise<TamilTrendingItem[]> {
  const minVotes = mediaType === "movie" ? 5 : 2;
  const todayIso = new Date().toISOString().slice(0, 10);
  const dateFilter = mediaType === "movie" ? `&primary_release_date.lte=${todayIso}` : `&first_air_date.lte=${todayIso}`;
  const base =
    `https://api.themoviedb.org/3/discover/${mediaType}` +
    `?api_key=${encodeURIComponent(apiKey)}` +
    `&with_original_language=${encodeURIComponent(lang)}` +
    `&sort_by=popularity.desc` +
    `&include_adult=false` +
    `&vote_count.gte=${minVotes}` +
    dateFilter +
    extraQuery;

  const [p1, p2] = await Promise.all([
    fetchJson(`${base}&page=1`),
    fetchJson(`${base}&page=2`).catch(() => ({ results: [] })),
  ]);
  const combined = [...(Array.isArray(p1?.results) ? p1.results : []), ...(Array.isArray(p2?.results) ? p2.results : [])];
  return mapTmdbList(apiKey, combined, mediaType);
}

export default async function handler(req: VercelRequest, res: VercelResponse) {
  const user = await requireAuth(req, res);
  if (!user) return;

  try {
    const lang = await getUserPreferredLanguage(user.sub);
    const languageName = SUPPORTED_LANGUAGES[lang] || "Tamil";
    const cacheKey = `cat:trending:${lang}:v6`;

    const cached = await cacheGetJson<TrendingPayload>(cacheKey);
    if (cached?.ok && (cached.movies?.length || cached.series?.length || cached.tvShows?.length)) {
      return sendJson(res, 200, cached, "private, max-age=120");
    }

    const apiKey = requireEnv("TMDB_API_KEY");
    const [movies, series, tvShows] = await Promise.all([
      fetchDiscoverPages(apiKey, "movie", lang),
      fetchDiscoverPages(apiKey, "tv", lang, "&without_genres=10766,10767,10763,10764"),
      fetchDiscoverPages(apiKey, "tv", lang, "&with_genres=10766|10764"),
    ]);

    const payload: TrendingPayload = { ok: true, language: lang, languageName, movies, series, tvShows };
    if (movies.length > 0 || series.length > 0 || tvShows.length > 0) {
      await cacheSetJson(cacheKey, payload, CACHE_TTL_SEC);
    }
    return sendJson(res, 200, payload, "private, max-age=120");
  } catch (e: any) {
    return sendError(res, 500, e?.message || "Failed to fetch TMDB trending");
  }
}
