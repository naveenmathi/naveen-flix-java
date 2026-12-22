import { createRemoteJWKSet, jwtVerify } from "jose";
import { requireEnv } from "./env.js";

const GOOGLE_JWKS = createRemoteJWKSet(new URL("https://www.googleapis.com/oauth2/v3/certs"));

export interface GoogleProfile {
  googleSub: string;
  email: string;
  displayName: string;
  avatarUrl: string;
}

export function buildGoogleAuthUrl(params: {
  redirectUri: string;
  state: string;
}): string {
  const clientId = requireEnv("GOOGLE_CLIENT_ID");
  const u = new URL("https://accounts.google.com/o/oauth2/v2/auth");
  u.searchParams.set("client_id", clientId);
  u.searchParams.set("redirect_uri", params.redirectUri);
  u.searchParams.set("response_type", "code");
  u.searchParams.set("scope", "openid email profile");
  u.searchParams.set("state", params.state);
  u.searchParams.set("prompt", "select_account");
  return u.toString();
}

export async function exchangeGoogleCodeForUser(params: {
  code: string;
  redirectUri: string;
}): Promise<GoogleProfile> {
  const clientId = requireEnv("GOOGLE_CLIENT_ID");
  const clientSecret = requireEnv("GOOGLE_CLIENT_SECRET");

  const body = new URLSearchParams();
  body.set("code", params.code);
  body.set("client_id", clientId);
  body.set("client_secret", clientSecret);
  body.set("redirect_uri", params.redirectUri);
  body.set("grant_type", "authorization_code");

  const tokenRes = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: body.toString(),
    signal: AbortSignal.timeout(10000),
  });

  const tokenJson = (await tokenRes.json()) as Record<string, any>;
  if (!tokenRes.ok || !tokenJson.id_token) {
    throw new Error(`Google OAuth token exchange failed: ${tokenJson.error_description || tokenJson.error || tokenRes.status}`);
  }

  const { payload } = await jwtVerify(String(tokenJson.id_token), GOOGLE_JWKS, {
    audience: clientId,
    issuer: ["https://accounts.google.com", "accounts.google.com"],
  });

  const sub = String(payload.sub || "");
  const email = String(payload.email || "");
  if (!sub || !email) {
    throw new Error("Google ID token missing subject or email");
  }

  return {
    googleSub: sub,
    email,
    displayName: String(payload.name || email.split("@")[0]),
    avatarUrl: String(payload.picture || ""),
  };
}
