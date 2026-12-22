import type { VercelRequest, VercelResponse } from "@vercel/node";
import {
  getUserPreferredLanguage,
  normalizeLangCode,
  setUserPreferredLanguage,
  SUPPORTED_LANGUAGES,
} from "../../lib/db.js";
import { readBodyJson, requireAuth, sendError, sendJson } from "../../lib/http.js";

export default async function handler(req: VercelRequest, res: VercelResponse) {
  const user = await requireAuth(req, res);
  if (!user) return;

  try {
    if (req.method === "GET") {
      const language = await getUserPreferredLanguage(user.sub);
      return sendJson(res, 200, {
        ok: true,
        language,
        languageName: SUPPORTED_LANGUAGES[language] || "Tamil",
        supported: SUPPORTED_LANGUAGES,
      });
    }

    if (req.method === "POST") {
      const body = await readBodyJson<{ language?: string }>(req);
      const raw = String(body.language || "").trim().toLowerCase();
      if (!SUPPORTED_LANGUAGES[raw]) {
        return sendError(res, 400, "Unsupported language code");
      }
      const language = await setUserPreferredLanguage(user.sub, normalizeLangCode(raw));
      return sendJson(res, 200, {
        ok: true,
        language,
        languageName: SUPPORTED_LANGUAGES[language] || "Tamil",
      });
    }

    return sendError(res, 405, "Method not allowed");
  } catch (e: any) {
    return sendError(res, 500, e?.message || "Failed to update preferred language");
  }
}
