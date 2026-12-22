import { Redis } from "@upstash/redis";
import { getEnv } from "./env.js";

let redisClient: Redis | null = null;
const memoryFallback = new Map<string, { value: string; expiresAtMs: number }>();
const l1Cache = new Map<string, { value: string; expiresAtMs: number }>();

function l1TtlMsForKey(key: string): number {
  if (key.startsWith("user:status:")) return 10_000;
  if (key.startsWith("catalog:") || key.startsWith("cat:")) return 45_000;
  return 0;
}

function l1Get<T>(key: string): T | null {
  const hit = l1Cache.get(key);
  if (!hit) return null;
  if (Date.now() > hit.expiresAtMs) {
    l1Cache.delete(key);
    return null;
  }
  return JSON.parse(hit.value) as T;
}

function l1Set<T>(key: string, value: T, maxRedisTtlSec: number): void {
  const capMs = l1TtlMsForKey(key);
  if (capMs <= 0) return;
  const ttlMs = Math.min(capMs, Math.max(1000, maxRedisTtlSec * 1000));
  if (l1Cache.size >= 500) {
    const firstKey = l1Cache.keys().next().value;
    if (firstKey) l1Cache.delete(firstKey);
  }
  l1Cache.set(key, { value: JSON.stringify(value), expiresAtMs: Date.now() + ttlMs });
}

export function getRedis(): Redis | null {
  if (redisClient) return redisClient;
  const url = getEnv("UPSTASH_REDIS_REST_URL");
  const token = getEnv("UPSTASH_REDIS_REST_TOKEN");
  if (url && token) {
    redisClient = new Redis({ url, token });
    return redisClient;
  }
  return null;
}

export function isRedisConfigured(): boolean {
  return Boolean(getEnv("UPSTASH_REDIS_REST_URL") && getEnv("UPSTASH_REDIS_REST_TOKEN"));
}

export async function cacheGetJson<T>(key: string): Promise<T | null> {
  const l1 = l1Get<T>(key);
  if (l1 !== null) return l1;

  const r = getRedis();
  if (r) {
    const val = await r.get<T>(key);
    if (val !== null && val !== undefined) {
      l1Set(key, val, 45);
      return val;
    }
    return null;
  }
  const hit = memoryFallback.get(key);
  if (!hit) return null;
  if (Date.now() > hit.expiresAtMs) {
    memoryFallback.delete(key);
    return null;
  }
  return JSON.parse(hit.value) as T;
}

export async function cacheSetJson<T>(key: string, value: T, ttlSeconds: number): Promise<void> {
  l1Set(key, value, ttlSeconds);
  const r = getRedis();
  if (r) {
    await r.set(key, value, { ex: ttlSeconds });
    return;
  }
  memoryFallback.set(key, {
    value: JSON.stringify(value),
    expiresAtMs: Date.now() + ttlSeconds * 1000,
  });
}

export async function cacheDel(key: string): Promise<void> {
  l1Cache.delete(key);
  const r = getRedis();
  if (r) {
    await r.del(key);
    return;
  }
  memoryFallback.delete(key);
}

/**
 * Atomic get-and-delete for single-use OAuth exchange tickets.
 */
export async function cachePopJson<T>(key: string): Promise<T | null> {
  const r = getRedis();
  if (r) {
    const val = await r.getdel<T>(key);
    return val ?? null;
  }
  const val = await cacheGetJson<T>(key);
  if (val !== null) memoryFallback.delete(key);
  return val;
}

/**
 * Sliding/fixed-window rate limit counter (2 Upstash commands only on new window, 1 on hit).
 */
export async function checkRateLimit(
  bucketKey: string,
  maxRequests: number,
  windowSeconds: number,
): Promise<{ allowed: boolean; remaining: number }> {
  const r = getRedis();
  if (r) {
    const count = await r.incr(bucketKey);
    if (count === 1) {
      await r.expire(bucketKey, windowSeconds);
    }
    return {
      allowed: count <= maxRequests,
      remaining: Math.max(0, maxRequests - count),
    };
  }
  const now = Date.now();
  const cur = memoryFallback.get(bucketKey);
  if (!cur || now > cur.expiresAtMs) {
    memoryFallback.set(bucketKey, { value: "1", expiresAtMs: now + windowSeconds * 1000 });
    return { allowed: true, remaining: maxRequests - 1 };
  }
  const next = (Number.parseInt(cur.value, 10) || 0) + 1;
  cur.value = String(next);
  return { allowed: next <= maxRequests, remaining: Math.max(0, maxRequests - next) };
}
