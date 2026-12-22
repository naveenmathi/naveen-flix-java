import type { VercelRequest, VercelResponse } from "@vercel/node";
import { jwtVerify, SignJWT } from "jose";
import { getEnv, requireEnv } from "./env.js";

const ADMIN_COOKIE_NAME = "nf_admin";

export function getAdminEmail(): string {
  return getEnv("ADMIN_EMAIL", "admin@example.com").toLowerCase();
}

export function isAdminEmail(email: string): boolean {
  return email.trim().toLowerCase() === getAdminEmail();
}

function getAdminSecret(): Uint8Array {
  return new TextEncoder().encode(requireEnv("JWT_SECRET"));
}

export async function signAdminCookieValue(email: string, sub: string): Promise<string> {
  return new SignJWT({ email: email.toLowerCase(), role: "admin" })
    .setProtectedHeader({ alg: "HS256" })
    .setSubject(sub)
    .setIssuedAt()
    .setExpirationTime("24h")
    .sign(getAdminSecret());
}

export function setAdminCookie(res: VercelResponse, token: string, isHttps: boolean): void {
  const parts = [
    `${ADMIN_COOKIE_NAME}=${encodeURIComponent(token)}`,
    "Path=/",
    "HttpOnly",
    "SameSite=Lax",
    "Max-Age=86400",
  ];
  if (isHttps) parts.push("Secure");
  res.setHeader("Set-Cookie", parts.join("; "));
}

export function clearAdminCookie(res: VercelResponse, isHttps: boolean): void {
  const parts = [
    `${ADMIN_COOKIE_NAME}=`,
    "Path=/",
    "HttpOnly",
    "SameSite=Lax",
    "Max-Age=0",
  ];
  if (isHttps) parts.push("Secure");
  res.setHeader("Set-Cookie", parts.join("; "));
}

function parseCookies(req: VercelRequest): Record<string, string> {
  const raw = req.headers.cookie;
  const header = Array.isArray(raw) ? raw.join(";") : raw || "";
  const out: Record<string, string> = {};
  for (const part of header.split(";")) {
    const idx = part.indexOf("=");
    if (idx <= 0) continue;
    const k = part.slice(0, idx).trim();
    const v = part.slice(idx + 1).trim();
    if (k) out[k] = decodeURIComponent(v);
  }
  return out;
}

export async function verifyAdminRequest(
  req: VercelRequest,
): Promise<{ sub: string; email: string } | null> {
  const cookies = parseCookies(req);
  const token = cookies[ADMIN_COOKIE_NAME];
  if (!token) return null;
  try {
    const { payload } = await jwtVerify(token, getAdminSecret(), { algorithms: ["HS256"] });
    const email = String(payload.email || "").toLowerCase();
    if (payload.role !== "admin" || !isAdminEmail(email)) {
      return null;
    }
    return { sub: String(payload.sub || ""), email };
  } catch {
    return null;
  }
}
