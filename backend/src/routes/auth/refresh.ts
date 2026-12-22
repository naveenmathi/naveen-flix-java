import type { VercelRequest, VercelResponse } from "@vercel/node";
import { getSql } from "../../lib/db.js";
import { generateRefreshToken, hashToken, signAccessToken } from "../../lib/jwt.js";
import { readBodyJson, sendError, sendJson } from "../../lib/http.js";

export default async function handler(req: VercelRequest, res: VercelResponse) {
  if (req.method !== "POST") {
    return sendError(res, 405, "Method not allowed");
  }
  try {
    const body = await readBodyJson<{ refreshToken?: string; deviceId?: string }>(req);
    const rawRefresh = String(body.refreshToken || "").trim();
    if (!rawRefresh) {
      return sendError(res, 400, "Missing refreshToken");
    }

    const oldHash = hashToken(rawRefresh);
    const sql = getSql();
    const rows = await sql`
      SELECT rt.id AS token_id, rt.user_id, rt.device_id, rt.revoked_at, rt.expires_at,
             u.email, u.display_name, u.avatar_url, u.status, u.preferred_language
      FROM refresh_tokens rt
      JOIN users u ON u.id = rt.user_id
      WHERE rt.token_hash = ${oldHash}
      LIMIT 1
    `;
    if (!rows.length) {
      return sendError(res, 401, "Invalid refresh token", "INVALID_REFRESH");
    }
    const row = rows[0];
    if (row.revoked_at) {
      await sql`
        UPDATE refresh_tokens
        SET revoked_at = NOW()
        WHERE user_id = ${row.user_id} AND revoked_at IS NULL
      `;
      return sendError(res, 401, "Refresh token reuse detected; sessions revoked", "REFRESH_REVOKED");
    }
    if (new Date(row.expires_at).getTime() <= Date.now()) {
      return sendError(res, 401, "Refresh token expired", "REFRESH_EXPIRED");
    }

    const deviceId = String(body.deviceId || row.device_id || "unknown");
    const newRefresh = generateRefreshToken();
    const newHash = hashToken(newRefresh);
    const expiresAtIso = new Date(Date.now() + 90 * 24 * 3600 * 1000).toISOString();

    await sql.transaction([
      sql`UPDATE refresh_tokens SET revoked_at = NOW() WHERE id = ${row.token_id}`,
      sql`
        INSERT INTO refresh_tokens (user_id, device_id, token_hash, expires_at)
        VALUES (${row.user_id}, ${deviceId}, ${newHash}, ${expiresAtIso})
      `,
      sql`
        UPDATE devices SET last_seen_at = NOW()
        WHERE user_id = ${row.user_id} AND device_id = ${deviceId}
      `,
    ]);

    const accessToken = await signAccessToken({
      sub: String(row.user_id),
      email: String(row.email),
      name: String(row.display_name || ""),
      deviceId,
    });

    return sendJson(res, 200, {
      ok: true,
      accessToken,
      refreshToken: newRefresh,
      user: {
        id: String(row.user_id),
        email: String(row.email),
        name: String(row.display_name || ""),
        avatarUrl: String(row.avatar_url || ""),
        status: String(row.status || "pending"),
        preferredLanguage: String(row.preferred_language || "ta"),
      },
    });
  } catch (e: any) {
    return sendError(res, 500, e?.message || "Failed to refresh token");
  }
}
