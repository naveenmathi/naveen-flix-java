import type { VercelRequest, VercelResponse } from "@vercel/node";
import { getSql } from "../lib/db.js";
import { getRedis } from "../lib/cache.js";
import { getSharedUpstreamSession } from "../lib/catalog.js";
import { sendJson } from "../lib/http.js";

export default async function handler(_req: VercelRequest, res: VercelResponse) {
  const checks: Record<string, { ok: boolean; latencyMs: number }> = {};

  // 1. Check Postgres connectivity
  const tDb = Date.now();
  try {
    const sql = getSql();
    await sql`SELECT 1 AS ok`;
    checks.db = { ok: true, latencyMs: Date.now() - tDb };
  } catch {
    checks.db = { ok: false, latencyMs: Date.now() - tDb };
  }

  // 2. Check cache readiness
  const tRedis = Date.now();
  try {
    const redis = getRedis();
    if (!redis) {
      checks.cache = { ok: true, latencyMs: 0 };
    } else {
      const pong = await redis.ping();
      checks.cache = { ok: pong === "PONG", latencyMs: Date.now() - tRedis };
    }
  } catch {
    checks.cache = { ok: false, latencyMs: Date.now() - tRedis };
  }

  // 3. Check catalog provider adapter readiness
  const tUp = Date.now();
  try {
    const session = await getSharedUpstreamSession();
    checks.catalog = {
      ok: Boolean(session),
      latencyMs: Date.now() - tUp,
    };
  } catch {
    checks.catalog = { ok: false, latencyMs: Date.now() - tUp };
  }

  const allCoreOk = checks.db.ok && checks.catalog.ok;

  sendJson(res, allCoreOk ? 200 : 503, {
    ok: allCoreOk,
    checks,
  });
}
