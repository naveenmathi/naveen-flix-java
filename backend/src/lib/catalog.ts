import crypto from "node:crypto";
import { cacheGetJson, cacheSetJson } from "./cache.js";
import {
  buildVodSignParams,
  initFreshSession,
  parseVodDetailResponse,
  parseVodSummary,
  postWithSession,
  type FilmSession,
  type RawVodDetail,
} from "./filmtv.js";

const SESSION_KEY = "catalog:session";
const SESSION_TTL_SEC = 12 * 3600;

export async function getSharedUpstreamSession(): Promise<FilmSession> {
  const cached = await cacheGetJson<FilmSession>(SESSION_KEY);
  if (cached && cached.token && cached.deviceId) {
    return cached;
  }
  return refreshSharedUpstreamSession();
}

export async function refreshSharedUpstreamSession(): Promise<FilmSession> {
  const fresh = await initFreshSession();
  await cacheSetJson(SESSION_KEY, fresh, SESSION_TTL_SEC);
  return fresh;
}

async function callUpstream(path: string, params?: Record<string, string | number>): Promise<{ data: Record<string, any>; session: FilmSession }> {
  return postWithSession(path, params, getSharedUpstreamSession, refreshSharedUpstreamSession);
}

export async function getChannelsCached() {
  const key = "catalog:channels";
  const hit = await cacheGetJson<Array<{ id: number; name: string }>>(key);
  if (hit) return hit;

  const { data } = await callUpstream("/provider/channels");
  const arr = Array.isArray(data?.items) ? data.items : [];
  const out = arr
    .filter((o: any) => o && Number(o.id) > 0)
    .map((o: any) => ({
      id: Number(o.id),
      name: String(o.name || "Channel"),
    }));
  if (out.length > 0) {
    await cacheSetJson(key, out, 1800);
  }
  return out;
}

export async function getChannelSectionsCached(channelId: number, page: number) {
  const key = `catalog:channel:${channelId}:p${page}`;
  const hit = await cacheGetJson<Array<{ title: string; items: any[] }>>(key);
  if (hit) return hit;

  const { data } = await callUpstream("/provider/channel", {
    channelId,
    pageSize: 20,
    page,
  });
  const mods = Array.isArray(data?.sections) ? data.sections : [];
  const sections: Array<{ title: string; items: any[] }> = [];

  for (const mod of mods) {
    if (!mod) continue;
    const type = Number(mod.type || 0);
    const modName = String(mod.title || "");
    const blocks = Array.isArray(mod.blocks) ? mod.blocks : [];
    if (blocks.length === 0) continue;

    if (type === 1) {
      const list: any[] = [];
      for (const blk of blocks) {
        const vi = blk?.item;
        if (vi && Number(vi.id) > 0) {
          const item = parseVodSummary(vi);
          if (!item.pic && blk.bannerUrl) {
            item.pic = String(blk.bannerUrl);
          }
          list.push(item);
        }
      }
      if (list.length > 0) sections.push({ title: "Featured", items: list });
    } else if (type === 10) {
      const list: any[] = [];
      for (const blk of blocks) {
        const topicId = Number(blk?.collectionId || 0);
        const title = String(blk?.title || "");
        const pic = String(blk?.bannerUrl || "");
        if (topicId > 0 && title) {
          list.push({
            vodId: 0,
            topicId,
            isTopic: true,
            title,
            pic,
            year: "",
            score: "",
            lang: "",
            serial: "",
          });
        }
      }
      if (list.length > 0) sections.push({ title: modName || "Collections", items: list });
    } else {
      for (const blk of blocks) {
        if (!blk) continue;
        const title = String(blk.title || modName || "Videos");
        const vods = Array.isArray(blk.items) ? blk.items : [];
        const list = vods.filter((o: any) => o && Number(o.id) > 0).map(parseVodSummary);
        if (list.length > 0) sections.push({ title, items: list });
      }
    }
  }

  if (sections.length > 0) {
    await cacheSetJson(key, sections, 900);
  }
  return sections;
}

export async function getTopicVideosCached(topicId: number, page: number) {
  const key = `catalog:topic:${topicId}:p${page}`;
  const hit = await cacheGetJson<any[]>(key);
  if (hit) return hit;

  const { data } = await callUpstream("/provider/collection", {
    collectionId: topicId,
    page,
    pageSize: 20,
  });
  const arr = Array.isArray(data?.items) ? data.items : [];
  const list = arr.filter((o: any) => o && Number(o.id) > 0).map(parseVodSummary);
  if (list.length > 0) {
    await cacheSetJson(key, list, 1200);
  }
  return list;
}

export async function getHotSearchCached() {
  const key = "catalog:hot";
  const hit = await cacheGetJson<string[]>(key);
  if (hit) return hit;

  const { data } = await callUpstream("/provider/trending");
  const arr = Array.isArray(data?.items) ? data.items : [];
  const out: string[] = [];
  for (let i = 0; i < arr.length && i < 12; i++) {
    const o = arr[i];
    const kw = typeof o === "object" && o !== null
      ? String(o.name || o.title || "")
      : String(o || "");
    if (kw) out.push(kw);
  }
  if (out.length > 0) {
    await cacheSetJson(key, out, 1800);
  }
  return out;
}

export async function searchVodCached(kw: string, page: number) {
  const norm = kw.trim().toLowerCase();
  const qHash = crypto.createHash("sha1").update(norm).digest("hex").slice(0, 16);
  const key = `catalog:search:${qHash}:p${page}`;
  const hit = await cacheGetJson<any[]>(key);
  if (hit) return hit;

  const { data } = await callUpstream("/provider/search", { q: kw.trim(), page });
  const arr = Array.isArray(data?.items) ? data.items : [];
  const out = arr.filter((o: any) => o && Number(o.id) > 0).map(parseVodSummary);
  await cacheSetJson(key, out, 900);
  return out;
}

export async function getRawVodDetailCached(vodId: number, audioType: number): Promise<RawVodDetail> {
  const key = `catalog:vod:${vodId}:a${audioType}`;
  const hit = await cacheGetJson<RawVodDetail>(key);
  if (hit && hit.vodId > 0) return hit;

  const session = await getSharedUpstreamSession();
  const params = buildVodSignParams(session, vodId, audioType);
  const { data } = await callUpstream("/provider/item", params);
  const detail = parseVodDetailResponse(vodId, data);
  await cacheSetJson(key, detail, 1800);
  return detail;
}

export function sanitizeVodDetailForClient(raw: RawVodDetail) {
  return {
    vodId: raw.vodId,
    title: raw.title,
    pic: raw.pic,
    year: raw.year,
    score: raw.score,
    lang: raw.lang,
    director: raw.director,
    actor: raw.actor,
    blurb: raw.blurb,
    tag: raw.tag,
    audioType: raw.audioType,
    audioOptions: raw.audioOptions,
    episodes: raw.episodes.map((ep) => ({
      index: ep.index,
      title: ep.title,
      duration: ep.duration,
      pic: ep.pic,
      streamType: ep.streamType,
    })),
    seasons: raw.seasons,
  };
}
