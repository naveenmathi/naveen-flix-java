import { upsertDeviceAndRefreshToken, type DbUser, type UserApprovalStatus } from "./db.js";
import { generateRefreshToken, hashToken, signAccessToken } from "./jwt.js";

export interface IssuedAuthResponse {
  accessToken: string;
  refreshToken: string;
  user: {
    id: string;
    email: string;
    name: string;
    avatarUrl: string;
    status: UserApprovalStatus;
    preferredLanguage: string;
  };
}

export async function issueSessionForUser(params: {
  user: DbUser;
  deviceId: string;
  deviceName: string;
  platform: string;
  appVersion: number;
}): Promise<IssuedAuthResponse> {
  const safeDeviceId = (params.deviceId || "unknown").slice(0, 128);
  const accessToken = await signAccessToken({
    sub: params.user.id,
    email: params.user.email,
    name: params.user.displayName,
    deviceId: safeDeviceId,
  });
  const refreshToken = generateRefreshToken();
  const refreshHash = hashToken(refreshToken);
  const expiresAtIso = new Date(Date.now() + 90 * 24 * 3600 * 1000).toISOString();

  await upsertDeviceAndRefreshToken({
    userId: params.user.id,
    deviceId: safeDeviceId,
    deviceName: (params.deviceName || "Android").slice(0, 80),
    platform: params.platform === "tv" ? "tv" : "phone",
    appVersion: Number.isFinite(params.appVersion) ? params.appVersion : 0,
    refreshTokenHash: refreshHash,
    expiresAtIso,
  });

  return {
    accessToken,
    refreshToken,
    user: {
      id: params.user.id,
      email: params.user.email,
      name: params.user.displayName,
      avatarUrl: params.user.avatarUrl,
      status: params.user.status,
      preferredLanguage: params.user.preferredLanguage || "ta",
    },
  };
}
