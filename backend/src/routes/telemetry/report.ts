import type { VercelRequest, VercelResponse } from "@vercel/node";
import { checkRateLimit } from "../../lib/cache.js";
import { getSql } from "../../lib/db.js";
import { readBodyJson, requireAuth, sendError, sendJson } from "../../lib/http.js";

let tableEnsured = false;

async function ensureTelemetryTable(): Promise<void> {
  if (tableEnsured) return;
  const sql = getSql();
  await sql`
    CREATE TABLE IF NOT EXISTS user_telemetry (
      id BIGSERIAL PRIMARY KEY,
      user_id TEXT NOT NULL,
      user_email TEXT NOT NULL DEFAULT '',
      event_type TEXT NOT NULL DEFAULT 'usage',
      title TEXT NOT NULL DEFAULT '',
      usage_seconds BIGINT NOT NULL DEFAULT 0,
      failure_count INT NOT NULL DEFAULT 0,
      os_version TEXT NOT NULL DEFAULT '',
      app_version TEXT NOT NULL DEFAULT '',
      device_model TEXT NOT NULL DEFAULT '',
      error_dump JSONB NOT NULL DEFAULT '{}'::jsonb,
      created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
      expires_at TIMESTAMPTZ NOT NULL DEFAULT (NOW() + INTERVAL '14 days')
    )
  `;
  await sql`CREATE INDEX IF NOT EXISTS idx_user_telemetry_user_created ON user_telemetry (user_id, created_at DESC)`;
  await sql`CREATE INDEX IF NOT EXISTS idx_user_telemetry_expires ON user_telemetry (expires_at)`;
  tableEnsured = true;
}

export default async function handler(req: VercelRequest, res: VercelResponse) {
  if (req.method !== "POST") {
    return sendError(res, 405, "Method not allowed");
  }
  const user = await requireAuth(req, res);
  if (!user) return;

  const rl = await checkRateLimit(`rl:telemetry:${user.sub}`, 30, 60);
  if (!rl.allowed) {
    return sendError(res, 429, "Too many telemetry requests");
  }

  try {
    await ensureTelemetryTable();
    const body = await readBodyJson<any>(req);
    const list: any[] = Array.isArray(body?.reports) ? body.reports : [body];
    if (list.length === 0) {
      return sendJson(res, 200, { ok: true, inserted: 0 });
    }

    const sql = getSql();
    const rowsToInsert = [];
    for (const r of list.slice(0, 50)) {
      if (!r || typeof r !== "object") continue;
      const dumpObj = r.errorDump && typeof r.errorDump === "object" ? r.errorDump : r;
      rowsToInsert.push({
        user_id: user.sub,
        user_email: user.email || "",
        event_type: String(r.eventType || "usage").slice(0, 40),
        title: String(r.title || "").slice(0, 200),
        usage_seconds: Math.max(0, Math.min(86400 * 14, Math.floor(Number(r.usageSeconds || 0)))),
        failure_count: Math.max(0, Math.min(10000, Math.floor(Number(r.failureCount || 0)))),
        os_version: String(r.osVersion || "").slice(0, 80),
        app_version: String(r.appVersion || "").slice(0, 60),
        device_model: String(r.deviceModel || "").slice(0, 120),
        error_dump: dumpObj,
      });
    }

    if (rowsToInsert.length > 0) {
      const payloadJson = JSON.stringify(rowsToInsert).slice(0, 450000);
      await sql`
        INSERT INTO user_telemetry (
          user_id, user_email, event_type, title, usage_seconds, failure_count,
          os_version, app_version, device_model, error_dump, expires_at
        )
        SELECT
          x.user_id, x.user_email, x.event_type, x.title, x.usage_seconds, x.failure_count,
          x.os_version, x.app_version, x.device_model, x.error_dump, NOW() + INTERVAL '14 days'
        FROM jsonb_to_recordset(${payloadJson}::jsonb) AS x(
          user_id TEXT,
          user_email TEXT,
          event_type TEXT,
          title TEXT,
          usage_seconds BIGINT,
          failure_count INT,
          os_version TEXT,
          app_version TEXT,
          device_model TEXT,
          error_dump JSONB
        )
      `;
    }

    return sendJson(res, 200, { ok: true, inserted: rowsToInsert.length });
  } catch (e: any) {
    return sendError(res, 500, e?.message || "Failed to store telemetry");
  }
}
