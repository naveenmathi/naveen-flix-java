import type { VercelRequest, VercelResponse } from "@vercel/node";
import { getSql } from "../../lib/db.js";
import { requireAuth, sendError, sendJson } from "../../lib/http.js";

export default async function handler(req: VercelRequest, res: VercelResponse) {
  if (req.method !== "POST") {
    return sendError(res, 405, "Method not allowed");
  }
  const user = await requireAuth(req, res, { allowPending: true });
  if (!user) return;
  try {
    const sql = getSql();
    await sql`
      UPDATE refresh_tokens
      SET revoked_at = NOW()
      WHERE user_id = ${user.sub} AND revoked_at IS NULL
    `;
    return sendJson(res, 200, { ok: true });
  } catch (e: any) {
    return sendError(res, 500, e?.message || "Failed to revoke sessions");
  }
}
