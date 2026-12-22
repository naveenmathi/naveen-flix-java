import assert from "node:assert/strict";
import { ensureLocalEnvLoaded } from "../src/lib/env.js";
import { getSql, invalidateUserStatusCache, upsertGoogleUser } from "../src/lib/db.js";
import { issueSessionForUser } from "../src/lib/session.js";
import { createLocalAppServer } from "../src/local-server.js";

ensureLocalEnvLoaded();

const server = createLocalAppServer();
await new Promise<void>((resolve) => server.listen(0, "127.0.0.1", () => resolve()));
const address = server.address();
if (!address || typeof address === "string") throw new Error("Unexpected server address");
const base = `http://127.0.0.1:${address.port}`;

let testUserId = "";

try {
  // 1. Health check (DB + Catalog)
  const hRes = await fetch(`${base}/api/health`);
  const hJson = (await hRes.json()) as any;
  assert.equal(hRes.status, 200, `Health check failed: ${JSON.stringify(hJson)}`);
  assert.equal(hJson.checks.db.ok, true);
  assert.equal(hJson.checks.catalog.ok, true);
  console.log("PASS /api/health -> DB + Catalog OK");

  // 2. Auth guards unauthenticated requests
  const unauthRes = await fetch(`${base}/api/catalog/channels`);
  assert.equal(unauthRes.status, 401);
  console.log("PASS /api/catalog/channels rejects unauthenticated caller");

  // 3. Upsert test Google user + issue session
  const user = await upsertGoogleUser({
    googleSub: "test_smoke_google_sub",
    email: "smoke-test@example.com",
    displayName: "Smoke Tester",
    avatarUrl: "",
  });
  testUserId = user.id;
  const session = await issueSessionForUser({
    user,
    deviceId: "smoke_dev_1",
    deviceName: "Test Runner",
    platform: "phone",
    appVersion: 20,
  });
  assert.ok(session.accessToken);
  assert.ok(session.refreshToken);

  const authHeaders = {
    Authorization: `Bearer ${session.accessToken}`,
    "Content-Type": "application/json",
  };

  // 3b. Pending user is blocked from catalog (403) until approved, while /api/auth/me works
  const pendingMeRes = await fetch(`${base}/api/auth/me`, { headers: authHeaders });
  const pendingMeJson = (await pendingMeRes.json()) as any;
  assert.equal(pendingMeRes.status, 200);
  assert.equal(pendingMeJson.user.status, "pending");
  const pendingCatalogRes = await fetch(`${base}/api/catalog/channels`, { headers: authHeaders });
  assert.equal(pendingCatalogRes.status, 403);
  const adminUnauthRes = await fetch(`${base}/api/admin/users`);
  assert.equal(adminUnauthRes.status, 401);
  console.log("PASS pending user blocked (403) & admin endpoint guarded (401)");

  await getSql()`UPDATE users SET status = 'approved', approved_at = NOW(), approved_by = 'smoke' WHERE id = ${testUserId}`;
  await invalidateUserStatusCache(testUserId);

  // 4. Refresh token rotation
  const refRes = await fetch(`${base}/api/auth/refresh`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ refreshToken: session.refreshToken, deviceId: "smoke_dev_1" }),
  });
  const refJson = (await refRes.json()) as any;
  assert.equal(refRes.status, 200);
  assert.ok(refJson.refreshToken && refJson.refreshToken !== session.refreshToken);
  console.log("PASS /api/auth/refresh token rotation OK");

  // 5. Sync push + pull + Last-Write-Wins timestamp guard
  const tNew = Date.now();
  const push1 = await fetch(`${base}/api/sync/push`, {
    method: "POST",
    headers: authHeaders,
    body: JSON.stringify({
      watchHistory: [
        {
          vodId: 1001,
          title: "Sample Series - Season 1",
          epIndex: 2,
          epTitle: "Episode 3",
          positionMs: 120000,
          durationMs: 2700000,
          updatedAt: tNew,
        },
      ],
      episodeProgress: [{ vodId: 1001, epIndex: 2, positionMs: 120000, durationMs: 2700000, updatedAt: tNew }],
      settings: { data: { bg_playback_enabled: true, torr_cache_limit_gb: 2 }, updatedAt: tNew },
    }),
  });
  assert.equal(push1.status, 200);

  // Older timestamp must NOT overwrite newer progress
  await fetch(`${base}/api/sync/push`, {
    method: "POST",
    headers: authHeaders,
    body: JSON.stringify({
      watchHistory: [
        {
          vodId: 1001,
          title: "Sample Series - Season 1",
          epIndex: 0,
          positionMs: 5000,
          durationMs: 2700000,
          updatedAt: tNew - 50000,
        },
      ],
    }),
  });

  const pullRes = await fetch(`${base}/api/sync/pull?since=0`, { headers: authHeaders });
  const pullJson = (await pullRes.json()) as any;
  assert.equal(pullRes.status, 200);
  assert.equal(pullJson.watchHistory[0].positionMs, 120000);
  assert.equal(pullJson.settings.data.torr_cache_limit_gb, 2);
  console.log("PASS /api/sync/push + /api/sync/pull + Last-Write-Wins OK");

  // 6. Catalog VOD hides raw upstream URLs
  const vodRes = await fetch(`${base}/api/catalog/vod?id=1001&audioType=0`, { headers: authHeaders });
  const vodJson = (await vodRes.json()) as any;
  assert.equal(vodRes.status, 200);
  assert.ok(vodJson.detail.episodes.length > 0);
  assert.equal(vodJson.detail.episodes[0].rawUrl, undefined, "rawUrl must NEVER leak in catalog VOD");
  console.log("PASS /api/catalog/vod sanitized cleanly");

  // 7. Server-side stream sign returns stream URL or HLS playlist
  const signRes = await fetch(`${base}/api/stream/sign`, {
    method: "POST",
    headers: authHeaders,
    body: JSON.stringify({ vodId: 1001, audioType: 0, epIndex: 0 }),
  });
  const signJson = (await signRes.json()) as any;
  assert.equal(signRes.status, 200);
  assert.ok(signJson.signedUrl || signJson.playlistText);
  console.log("PASS /api/stream/sign returned signed playback descriptor");

  // 8. TV Pairing flow endpoints
  const tvRes = await fetch(`${base}/api/auth/tv/code`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ deviceId: "tv_1", deviceName: "Test TV", appVersion: 20 }),
  });
  const tvJson = (await tvRes.json()) as any;
  assert.equal(tvRes.status, 200);
  assert.equal(tvJson.code.length, 6);
  const pollRes = await fetch(`${base}/api/auth/tv/poll?code=${tvJson.code}`);
  const pollJson = (await pollRes.json()) as any;
  assert.equal(pollJson.status, "pending");
  console.log("PASS /api/auth/tv/code + /api/auth/tv/poll OK");
} finally {
  if (testUserId) {
    const sql = getSql();
    await sql`DELETE FROM users WHERE id = ${testUserId}`;
  }
  server.close();
}
