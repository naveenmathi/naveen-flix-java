import type { VercelRequest, VercelResponse } from "@vercel/node";
import { getSql, getUserApprovalStatus } from "../../lib/db.js";
import { getQueryString, requireAuth, sendError, sendJson } from "../../lib/http.js";

export default async function handler(req: VercelRequest, res: VercelResponse) {
  const claims = await requireAuth(req, res, { allowPending: true });
  if (!claims) return;
  try {
    if (getQueryString(req, "lite") === "1") {
      const status = await getUserApprovalStatus(claims.sub);
      if (!status) {
        return sendError(res, 404, "User not found");
      }
      return sendJson(res, 200, {
        ok: true,
        user: {
          id: claims.sub,
          email: claims.email,
          name: claims.name,
          status,
        },
      });
    }
    const sql = getSql();
    const [users, devices] = await sql.transaction([
      sql`
        SELECT id, email, display_name, avatar_url, status, preferred_language, created_at
        FROM users
        WHERE id = ${claims.sub}
        LIMIT 1
      `,
      sql`
        SELECT device_id, device_name, platform, app_version, last_seen_at
        FROM devices
        WHERE user_id = ${claims.sub}
        ORDER BY last_seen_at DESC
        LIMIT 20
      `,
    ]);
    if (!users.length) {
      return sendError(res, 404, "User not found");
    }
    const u = users[0];
    return sendJson(res, 200, {
      ok: true,
      user: {
        id: String(u.id),
        email: String(u.email),
        name: String(u.display_name || ""),
        avatarUrl: String(u.avatar_url || ""),
        status: String(u.status || "pending"),
        preferredLanguage: String(u.preferred_language || "ta"),
      },
      devices: devices.map((d: any) => ({
        deviceId: String(d.device_id),
        deviceName: String(d.device_name || ""),
        platform: String(d.platform || "phone"),
        appVersion: Number(d.app_version || 0),
        lastSeenAt: d.last_seen_at,
      })),
    });
  } catch (e: any) {
    return sendError(res, 500, e?.message || "Failed loading profile");
  }
}
