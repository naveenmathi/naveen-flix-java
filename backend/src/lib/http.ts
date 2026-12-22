import type { VercelRequest, VercelResponse } from "@vercel/node";
import { getUserApprovalStatus } from "./db.js";
import { getEnv } from "./env.js";
import { verifyAccessToken, type AccessTokenPayload } from "./jwt.js";

export function sendJson(res: VercelResponse, status: number, body: unknown, cacheControl?: string): void {
  res.status(status);
  res.setHeader("Content-Type", "application/json; charset=utf-8");
  if (cacheControl) {
    res.setHeader("Cache-Control", cacheControl);
  } else {
    res.setHeader("Cache-Control", "no-store");
  }
  res.send(JSON.stringify(body));
}

export function sendError(res: VercelResponse, status: number, error: string, code?: string): void {
  sendJson(res, status, { ok: false, error, code: code || `HTTP_${status}` });
}

export function sendHtml(res: VercelResponse, status: number, html: string): void {
  res.status(status);
  res.setHeader("Content-Type", "text/html; charset=utf-8");
  res.setHeader("Cache-Control", "no-store");
  res.send(html);
}

export async function readBodyJson<T = Record<string, any>>(req: VercelRequest): Promise<T> {
  if (req.body && typeof req.body === "object") {
    return req.body as T;
  }
  if (typeof req.body === "string" && req.body.trim()) {
    return JSON.parse(req.body) as T;
  }
  const chunks: Buffer[] = [];
  for await (const chunk of req) {
    chunks.push(Buffer.isBuffer(chunk) ? chunk : Buffer.from(chunk));
  }
  const raw = Buffer.concat(chunks).toString("utf8").trim();
  if (!raw) return {} as T;
  return JSON.parse(raw) as T;
}

export function getClientIp(req: VercelRequest): string {
  const xff = req.headers["x-forwarded-for"];
  if (typeof xff === "string" && xff) {
    return xff.split(",")[0].trim();
  }
  if (Array.isArray(xff) && xff.length > 0) {
    return xff[0].split(",")[0].trim();
  }
  return req.socket?.remoteAddress || "unknown";
}

export function getPublicBaseUrl(req: VercelRequest): string {
  const explicit = getEnv("APP_BASE_URL");
  if (explicit) return explicit.replace(/\/+$/, "");
  const protoHeader = req.headers["x-forwarded-proto"];
  const hostHeader = req.headers["x-forwarded-host"] || req.headers.host || "localhost:3000";
  const proto = (Array.isArray(protoHeader) ? protoHeader[0] : (protoHeader || "https")) === "http" ? "http" : "https";
  const rawHost = String(Array.isArray(hostHeader) ? hostHeader[0] : hostHeader).split(",")[0].trim();
  const host = /^[a-zA-Z0-9.-]+(?::\d{1,5})?$/.test(rawHost) ? rawHost : "localhost:3000";
  const effectiveProto = host.startsWith("localhost") || host.startsWith("127.0.0.1") ? "http" : proto;
  return `${effectiveProto}://${host}`;
}

export function getQueryString(req: VercelRequest, name: string, fallback = ""): string {
  const val = req.query?.[name];
  if (typeof val === "string") return val;
  if (Array.isArray(val) && val.length > 0) return String(val[0]);
  return fallback;
}

export async function requireAuth(
  req: VercelRequest,
  res: VercelResponse,
  opts?: { allowPending?: boolean },
): Promise<AccessTokenPayload | null> {
  const authHeader = req.headers.authorization;
  const raw = Array.isArray(authHeader) ? authHeader[0] : authHeader;
  if (!raw || !raw.startsWith("Bearer ")) {
    sendError(res, 401, "Authentication required", "UNAUTHORIZED");
    return null;
  }
  const token = raw.slice(7).trim();
  if (!token) {
    sendError(res, 401, "Missing bearer token", "UNAUTHORIZED");
    return null;
  }
  let claims: AccessTokenPayload;
  try {
    claims = await verifyAccessToken(token);
    if (!claims.sub) {
      sendError(res, 401, "Invalid session claims", "UNAUTHORIZED");
      return null;
    }
  } catch {
    sendError(res, 401, "Session expired or invalid", "TOKEN_EXPIRED");
    return null;
  }

  if (!opts?.allowPending) {
    const status = await getUserApprovalStatus(claims.sub);
    if (!status) {
      sendError(res, 401, "User account not found", "UNAUTHORIZED");
      return null;
    }
    if (status === "rejected") {
      sendError(res, 403, "Something went wrong. Please keep your app updated.", "ACCOUNT_REJECTED");
      return null;
    }
    if (status !== "approved") {
      sendError(res, 403, "Account pending admin approval", "ACCOUNT_PENDING_APPROVAL");
      return null;
    }
  }

  return claims;
}
