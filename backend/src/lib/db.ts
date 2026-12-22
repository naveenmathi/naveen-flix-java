import { neon, type NeonQueryFunction } from "@neondatabase/serverless";
import { isAdminEmail } from "./admin.js";
import { cacheDel, cacheGetJson, cacheSetJson } from "./cache.js";
import { requireEnv } from "./env.js";

let cachedSql: NeonQueryFunction<false, false> | null = null;

export function getSql(): NeonQueryFunction<false, false> {
  if (!cachedSql) {
    cachedSql = neon(requireEnv("DATABASE_URL"));
  }
  return cachedSql;
}

export type UserApprovalStatus = "pending" | "approved" | "rejected";

export interface DbUser {
  id: string;
  googleSub: string;
  email: string;
  displayName: string;
  avatarUrl: string;
  status: UserApprovalStatus;
  preferredLanguage: string;
}

export const SUPPORTED_LANGUAGES: Record<string, string> = {
  ta: "Tamil",
  en: "English",
  hi: "Hindi",
  te: "Telugu",
  ml: "Malayalam",
  kn: "Kannada",
};

export function normalizeLangCode(raw: unknown): string {
  const s = String(raw || "ta").trim().toLowerCase();
  return SUPPORTED_LANGUAGES[s] ? s : "ta";
}

export async function getUserPreferredLanguage(userId: string): Promise<string> {
  const cacheKey = `user:lang:${userId}`;
  const cached = await cacheGetJson<{ lang: string }>(cacheKey);
  if (cached?.lang) return normalizeLangCode(cached.lang);

  const sql = getSql();
  const rows = await sql`SELECT preferred_language FROM users WHERE id = ${userId} LIMIT 1`;
  const lang = rows.length ? normalizeLangCode(rows[0].preferred_language) : "ta";
  await cacheSetJson(cacheKey, { lang }, 120);
  return lang;
}

export async function setUserPreferredLanguage(userId: string, rawLang: string): Promise<string> {
  const lang = normalizeLangCode(rawLang);
  const sql = getSql();
  await sql`UPDATE users SET preferred_language = ${lang}, updated_at = NOW() WHERE id = ${userId}`;
  await cacheSetJson(`user:lang:${userId}`, { lang }, 120);
  return lang;
}

function normalizeStatus(raw: unknown): UserApprovalStatus {
  const s = String(raw || "pending").toLowerCase();
  if (s === "approved" || s === "rejected") return s;
  return "pending";
}

export async function getUserApprovalStatus(userId: string): Promise<UserApprovalStatus | null> {
  const cacheKey = `user:status:${userId}`;
  const cached = await cacheGetJson<{ status: UserApprovalStatus }>(cacheKey);
  if (cached?.status) return cached.status;

  const sql = getSql();
  const rows = await sql`SELECT status, email FROM users WHERE id = ${userId} LIMIT 1`;
  if (!rows.length) return null;
  const status = isAdminEmail(String(rows[0].email || ""))
    ? "approved"
    : normalizeStatus(rows[0].status);
  await cacheSetJson(cacheKey, { status }, 15);
  return status;
}

export async function invalidateUserStatusCache(userId: string): Promise<void> {
  await cacheDel(`user:status:${userId}`);
}

export async function upsertGoogleUser(params: {
  googleSub: string;
  email: string;
  displayName: string;
  avatarUrl: string;
}): Promise<DbUser> {
  const sql = getSql();
  const autoApprove = isAdminEmail(params.email);
  const initialStatus = autoApprove ? "approved" : "pending";
  const rows = await sql`
    INSERT INTO users (google_sub, email, display_name, avatar_url, status, approved_at, approved_by)
    VALUES (
      ${params.googleSub},
      ${params.email},
      ${params.displayName},
      ${params.avatarUrl},
      ${initialStatus},
      ${autoApprove ? new Date().toISOString() : null},
      ${autoApprove ? "auto-admin" : ""}
    )
    ON CONFLICT (google_sub) DO UPDATE SET
      email = EXCLUDED.email,
      display_name = EXCLUDED.display_name,
      avatar_url = EXCLUDED.avatar_url,
      status = CASE WHEN ${autoApprove} THEN 'approved' ELSE users.status END,
      approved_at = CASE WHEN ${autoApprove} AND users.approved_at IS NULL THEN NOW() ELSE users.approved_at END,
      approved_by = CASE WHEN ${autoApprove} AND users.approved_by = '' THEN 'auto-admin' ELSE users.approved_by END,
      updated_at = NOW()
    RETURNING id, google_sub, email, display_name, avatar_url, status, preferred_language
  `;
  const r = rows[0];
  const status = normalizeStatus(r.status);
  const preferredLanguage = normalizeLangCode(r.preferred_language);
  await cacheSetJson(`user:status:${r.id}`, { status }, 15);
  await cacheSetJson(`user:lang:${r.id}`, { lang: preferredLanguage }, 120);
  return {
    id: String(r.id),
    googleSub: String(r.google_sub),
    email: String(r.email),
    displayName: String(r.display_name || ""),
    avatarUrl: String(r.avatar_url || ""),
    status,
    preferredLanguage,
  };
}

export async function upsertDeviceAndRefreshToken(params: {
  userId: string;
  deviceId: string;
  deviceName: string;
  platform: string;
  appVersion: number;
  refreshTokenHash: string;
  expiresAtIso: string;
}): Promise<void> {
  const sql = getSql();
  await sql.transaction([
    sql`
      INSERT INTO devices (user_id, device_id, device_name, platform, app_version, last_seen_at)
      VALUES (${params.userId}, ${params.deviceId}, ${params.deviceName}, ${params.platform}, ${params.appVersion}, NOW())
      ON CONFLICT (user_id, device_id) DO UPDATE SET
        device_name = EXCLUDED.device_name,
        platform = EXCLUDED.platform,
        app_version = EXCLUDED.app_version,
        last_seen_at = NOW()
    `,
    sql`
      INSERT INTO refresh_tokens (user_id, device_id, token_hash, expires_at)
      VALUES (${params.userId}, ${params.deviceId}, ${params.refreshTokenHash}, ${params.expiresAtIso})
    `,
  ]);
}
