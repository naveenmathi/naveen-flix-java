import crypto from "node:crypto";
import { SignJWT, jwtVerify } from "jose";
import { getEnv } from "./env.js";

export interface AccessTokenPayload {
  sub: string; // user_id UUID
  email: string;
  name: string;
  deviceId: string;
}

const EPHEMERAL_DEV_SECRET = crypto.randomBytes(32).toString("hex");

function getJwtSecretBytes(): Uint8Array {
  const configured = getEnv("JWT_SECRET");
  if (configured) {
    return new TextEncoder().encode(configured);
  }
  if (process.env.VERCEL === "1" || process.env.NODE_ENV === "production") {
    throw new Error("JWT_SECRET must be set in production environment variables");
  }
  return new TextEncoder().encode(EPHEMERAL_DEV_SECRET);
}

export async function signAccessToken(payload: AccessTokenPayload): Promise<string> {
  return new SignJWT({
    email: payload.email,
    name: payload.name,
    deviceId: payload.deviceId,
  })
    .setProtectedHeader({ alg: "HS256" })
    .setSubject(payload.sub)
    .setIssuer("naveenflix-api")
    .setIssuedAt()
    .setExpirationTime("7d")
    .sign(getJwtSecretBytes());
}

export async function verifyAccessToken(token: string): Promise<AccessTokenPayload> {
  const { payload } = await jwtVerify(token, getJwtSecretBytes(), {
    issuer: "naveenflix-api",
  });
  return {
    sub: String(payload.sub || ""),
    email: String(payload.email || ""),
    name: String(payload.name || ""),
    deviceId: String(payload.deviceId || ""),
  };
}

export function generateRefreshToken(): string {
  return crypto.randomBytes(36).toString("base64url");
}

export function hashToken(rawToken: string): string {
  return crypto.createHash("sha256").update(rawToken).digest("hex");
}
