import type { VercelRequest, VercelResponse } from "@vercel/node";
import { getSql } from "../../lib/db.js";
import { hashToken } from "../../lib/jwt.js";
import { readBodyJson, sendError, sendJson } from "../../lib/http.js";

export default async function handler(req: VercelRequest, res: VercelResponse) {
  if (req.method !== "POST") {
    return sendError(res, 405, "Method not allowed");
  }
  try {
    const body = await readBodyJson<{ refreshToken?: string }>(req);
    const rawRefresh = String(body.refreshToken || "").trim();
    if (rawRefresh) {
      const sql = getSql();
      await sql`
        UPDATE refresh_tokens
        SET revoked_at = NOW()
        WHERE token_hash = ${hashToken(rawRefresh)} AND revoked_at IS NULL
      `;
    }
    return sendJson(res, 200, { ok: true });
  } catch (e: any) {
    return sendError(res, 500, e?.message || "Logout error");
  }
}
