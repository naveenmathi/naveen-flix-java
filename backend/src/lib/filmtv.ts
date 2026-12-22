/**
 * Pluggable Catalog & Stream Provider Interface (Showcase Stub).
 *
 * Production implementations connect to private catalog and CDN signing backends
 * via environment configuration. Replace these stubs with your own media source
 * adapter or public-domain HLS test streams.
 */

export interface FilmSession {
  deviceId: string;
  token: string;
  backupDomain: string;
}

export interface RawVodDetail {
  vodId: number;
  title: string;
  pic: string;
  year: string;
  score: string;
  lang: string;
  director: string;
  actor: string;
  blurb: string;
  tag: string;
  audioType: number;
  audioOptions: Array<{ type: number; name: string }>;
  episodes: Array<{
    index: number;
    title: string;
    duration: string;
    pic: string;
    streamType: "mp4" | "m3u8" | "ts";
    rawUrl: string;
  }>;
  seasons: Array<{ vodId: number; label: string; current: boolean }>;
}

export function createDefaultSession(): FilmSession {
  return {
    deviceId: "demo-device",
    token: "",
    backupDomain: "",
  };
}

export async function initFreshSession(): Promise<FilmSession> {
  return createDefaultSession();
}

export async function postWithSession(
  _path: string,
  _params: Record<string, string | number> | undefined,
  getSession: () => Promise<FilmSession>,
  _refreshSession: () => Promise<FilmSession>,
): Promise<{ data: Record<string, any>; session: FilmSession }> {
  const session = await getSession();
  return { data: { items: [] }, session };
}

export function parseVodSummary(o: any) {
  return {
    vodId: Number(o?.id || 0),
    title: String(o?.title || o?.name || ""),
    pic: String(o?.pic || o?.poster || ""),
    year: String(o?.year || ""),
    score: String(o?.score || ""),
    lang: String(o?.lang || ""),
    serial: String(o?.serial || ""),
  };
}

export function detectStreamType(rawUrl: string): "mp4" | "m3u8" | "ts" {
  const lower = String(rawUrl || "").toLowerCase();
  if (lower.includes(".m3u8")) return "m3u8";
  if (lower.includes(".ts")) return "ts";
  return "mp4";
}

export function parseVodDetailResponse(vodId: number, _res: Record<string, any>): RawVodDetail {
  return {
    vodId,
    title: "Demo Title",
    pic: "",
    year: "2026",
    score: "8.5",
    lang: "English",
    director: "",
    actor: "",
    blurb: "Configure a CatalogProvider implementation to load live metadata.",
    tag: "",
    audioType: 0,
    audioOptions: [{ type: 0, name: "Default" }],
    episodes: [
      {
        index: 0,
        title: "Demo Stream",
        duration: "00:10:00",
        pic: "",
        streamType: "m3u8",
        rawUrl: "https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8",
      },
    ],
    seasons: [],
  };
}

export function buildVodSignParams(_session: FilmSession, vodId: number, audioType: number): Record<string, string | number> {
  return { vodId, audioType };
}

export function signCdnUrl(rawUrl: string, _session: FilmSession, _useBackup = false): string {
  return rawUrl;
}

export function buildCdnHeaders(_session: FilmSession): Record<string, string> {
  return {};
}

export async function fetchAndPresignM3u8(rawUrl: string, _session: FilmSession, _useBackup = false): Promise<string> {
  return `#EXTM3U\n#EXT-X-VERSION:3\n#EXTINF:10.0,\n${rawUrl}\n#EXT-X-ENDLIST\n`;
}
