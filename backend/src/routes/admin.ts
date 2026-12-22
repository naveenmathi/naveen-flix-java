import type { VercelRequest, VercelResponse } from "@vercel/node";
import {
  clearAdminCookie,
  getAdminEmail,
  isAdminEmail,
  verifyAdminRequest,
} from "../lib/admin.js";
import { getSql, invalidateUserStatusCache, type UserApprovalStatus } from "../lib/db.js";
import {
  getPublicBaseUrl,
  readBodyJson,
  sendError,
  sendHtml,
  sendJson,
} from "../lib/http.js";

function renderLoginHtml(_adminEmail: string): string {
  return `<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width,initial-scale=1" />
  <title>Admin Login — NaveenFlix</title>
  <style>
    *{box-sizing:border-box}
    body{margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;background:#0a0708;color:#fff;font-family:system-ui,-apple-system,sans-serif;padding:24px}
    .card{max-width:420px;width:100%;background:#140e10;border:1px solid #35181c;border-radius:16px;padding:32px;text-align:center;box-shadow:0 20px 60px rgba(0,0,0,.6)}
    .brand{color:#e50914;font-weight:800;font-size:20px;letter-spacing:1.2px;margin-bottom:14px}
    h1{font-size:22px;margin:0 0 10px}
    p{color:#b0b3b8;font-size:14px;line-height:1.55;margin:0 0 24px}
    .btn{display:inline-flex;align-items:center;justify-content:center;gap:10px;width:100%;background:#e50914;color:#fff;text-decoration:none;font-weight:700;font-size:15px;padding:13px 20px;border-radius:10px;transition:background .15s}
    .btn:hover{background:#f40612}
    .note{margin-top:16px;font-size:12px;color:#7a7e85}
  </style>
</head>
<body>
  <div class="card">
    <div class="brand">◆ NAVEENFLIX ADMIN</div>
    <h1>Owner Sign-In Required</h1>
    <p>Sign in with Google to review and approve new user access requests.</p>
    <a class="btn" href="/api/auth/google/start?redirect=%2Fadmin">Continue with Google</a>
    <div class="note">Restricted to authorized administrator account</div>
  </div>
</body>
</html>`;
}

function renderDashboardHtml(adminEmail: string): string {
  const safeEmail = adminEmail.replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c] || c));
  return `<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width,initial-scale=1" />
  <title>User Approvals — NaveenFlix Admin</title>
  <style>
    *{box-sizing:border-box}
    body{margin:0;background:#0a0708;color:#f3f4f6;font-family:system-ui,-apple-system,sans-serif;min-height:100vh}
    header{display:flex;flex-wrap:wrap;align-items:center;justify-content:space-between;gap:12px;padding:18px 24px;background:#120b0d;border-bottom:1px solid #2b1518}
    .brand{color:#e50914;font-weight:800;font-size:18px;letter-spacing:1px}
    .sub{font-size:13px;color:#9ca3af;margin-left:10px}
    .hdr-right{display:flex;align-items:center;gap:10px}
    button{cursor:pointer;border:0;border-radius:8px;font-weight:600;font-size:13px;padding:8px 14px;transition:opacity .15s,background .15s}
    button:disabled{opacity:.5;cursor:not-allowed}
    .btn-ghost{background:#231417;color:#e5e7eb;border:1px solid #3c2025}
    .btn-ghost:hover{background:#2f1b1f}
    main{max-width:1040px;margin:0 auto;padding:24px}
    .stats{display:grid;grid-template-columns:repeat(auto-fit,minmax(160px,1fr));gap:12px;margin-bottom:22px}
    .stat{background:#140e10;border:1px solid #2c171b;border-radius:12px;padding:14px 16px}
    .stat-label{font-size:12px;color:#9ca3af;text-transform:uppercase;letter-spacing:.6px}
    .stat-val{font-size:26px;font-weight:800;margin-top:4px}
    .tabs{display:flex;flex-wrap:wrap;gap:8px;margin-bottom:18px}
    .tab{background:#191013;color:#cbd5e1;border:1px solid #2e1a1e;padding:8px 14px;border-radius:999px}
    .tab.active{background:#e50914;color:#fff;border-color:#e50914}
    .list{display:flex;flex-direction:column;gap:10px}
    .card{display:flex;flex-wrap:wrap;align-items:center;justify-content:space-between;gap:14px;background:#140e10;border:1px solid #2c171b;border-radius:12px;padding:14px 18px}
    .user-left{display:flex;align-items:center;gap:14px;min-width:240px}
    .avatar{width:44px;height:44px;border-radius:50%;background:#261619;object-fit:cover;flex-shrink:0;display:flex;align-items:center;justify-content:center;font-weight:700;color:#e50914}
    .name{font-weight:700;font-size:15px}
    .email{font-size:13px;color:#9ca3af;margin-top:2px}
    .meta{font-size:12px;color:#6b7280;margin-top:4px}
    .actions{display:flex;align-items:center;gap:8px;flex-wrap:wrap}
    .badge{font-size:12px;font-weight:700;padding:4px 10px;border-radius:999px;text-transform:capitalize}
    .badge-pending{background:rgba(245,158,11,.15);color:#fbbf24;border:1px solid rgba(245,158,11,.35)}
    .badge-approved{background:rgba(16,185,129,.15);color:#34d399;border:1px solid rgba(16,185,129,.35)}
    .badge-rejected{background:rgba(239,68,68,.15);color:#f87171;border:1px solid rgba(239,68,68,.35)}
    .btn-approve{background:#16a34a;color:#fff}
    .btn-approve:hover{background:#15803d}
    .btn-reject{background:#dc2626;color:#fff}
    .btn-reject:hover{background:#b91c1c}
    .empty{padding:40px;text-align:center;color:#9ca3af;background:#140e10;border:1px dashed #2e1a1e;border-radius:12px}
    .tel-controls{display:flex;flex-wrap:wrap;align-items:center;justify-content:space-between;gap:10px;margin-bottom:14px}
    .tel-search{background:#140e10;color:#f3f4f6;border:1px solid #3c2025;border-radius:8px;padding:8px 12px;font-size:13px;min-width:240px}
    .badge-fail{background:rgba(239,68,68,.18);color:#fca5a5;border:1px solid rgba(239,68,68,.45)}
    .badge-usage{background:rgba(59,130,246,.16);color:#93c5fd;border:1px solid rgba(59,130,246,.4)}
    details{width:100%;margin-top:8px}
    summary{cursor:pointer;color:#fca5a5;font-size:12px;font-weight:600;user-select:none}
    pre.dump{background:#090607;border:1px solid #2b1518;border-radius:8px;padding:12px;margin:8px 0 0;font-size:11.5px;line-height:1.45;color:#e5e7eb;overflow:auto;max-height:360px;white-space:pre-wrap;word-break:break-word}
  </style>
</head>
<body>
  <header>
    <div><span class="brand">◆ NAVEENFLIX ADMIN</span><span class="sub">Signed in as ${safeEmail}</span></div>
    <div class="hdr-right">
      <button class="btn-ghost" onclick="refreshAll()">↻ Refresh</button>
      <button class="btn-ghost" onclick="signOut()">Sign Out</button>
    </div>
  </header>
  <main>
    <div class="stats" id="stats"></div>
    <div class="tabs" id="tabs">
      <button class="tab active" data-filter="pending" onclick="setFilter('pending', this)">Pending</button>
      <button class="tab" data-filter="approved" onclick="setFilter('approved', this)">Approved</button>
      <button class="tab" data-filter="rejected" onclick="setFilter('rejected', this)">Rejected</button>
      <button class="tab" data-filter="all" onclick="setFilter('all', this)">All Users</button>
      <button class="tab" data-filter="telemetry" onclick="setFilter('telemetry', this)">Telemetry & Failures</button>
    </div>
    <div class="tel-controls" id="telControls" style="display:none">
      <div style="display:flex;gap:8px;flex-wrap:wrap">
        <button class="tab active" data-tfilter="all" onclick="setTelFilter('all', this)">All Events</button>
        <button class="tab" data-tfilter="load_failure" onclick="setTelFilter('load_failure', this)">Load Failures</button>
        <button class="tab" data-tfilter="usage" onclick="setTelFilter('usage', this)">Usage</button>
      </div>
      <input class="tel-search" id="telSearch" type="text" placeholder="Filter by email, title, model, OS..." oninput="render()" />
    </div>
    <div class="list" id="list"><div class="empty">Loading users...</div></div>
  </main>
  <script>
    let allUsers = [];
    let allTelemetry = [];
    let telemetrySummary = { totalEvents: 0, failureEvents: 0, totalUsageHours: 0, uniqueUsers: 0 };
    let currentFilter = 'pending';
    let currentTelFilter = 'all';

    function esc(s) {
      return String(s || '').replace(/[&<>"']/g, c => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
    }

    function fmtDate(iso) {
      if (!iso) return '—';
      try { return new Date(iso).toLocaleString(); } catch { return iso; }
    }

    function fmtDur(sec) {
      const s = Math.max(0, Math.floor(Number(sec || 0)));
      const h = Math.floor(s / 3600);
      const m = Math.floor((s % 3600) / 60);
      const rem = s % 60;
      if (h > 0) return h + 'h ' + m + 'm';
      if (m > 0) return m + 'm ' + rem + 's';
      return rem + 's';
    }

    function setFilter(f, btn) {
      currentFilter = f;
      document.querySelectorAll('#tabs .tab').forEach(t => t.classList.remove('active'));
      if (btn) btn.classList.add('active');
      document.getElementById('telControls').style.display = f === 'telemetry' ? 'flex' : 'none';
      if (f === 'telemetry' && !allTelemetry.length) {
        loadTelemetry();
      } else {
        render();
      }
    }

    function setTelFilter(tf, btn) {
      currentTelFilter = tf;
      document.querySelectorAll('#telControls .tab').forEach(t => t.classList.remove('active'));
      if (btn) btn.classList.add('active');
      render();
    }

    function renderTelemetry() {
      document.getElementById('stats').innerHTML =
        '<div class="stat"><div class="stat-label">Usage Hours (14d)</div><div class="stat-val" style="color:#60a5fa">' + Number(telemetrySummary.totalUsageHours || 0).toFixed(2) + 'h</div></div>' +
        '<div class="stat"><div class="stat-label">15s Load Failures</div><div class="stat-val" style="color:#f87171">' + Number(telemetrySummary.failureEvents || 0) + '</div></div>' +
        '<div class="stat"><div class="stat-label">Total Events</div><div class="stat-val">' + Number(telemetrySummary.totalEvents || 0) + '</div></div>' +
        '<div class="stat"><div class="stat-label">Active Users</div><div class="stat-val" style="color:#34d399">' + Number(telemetrySummary.uniqueUsers || 0) + '</div></div>';

      const q = (document.getElementById('telSearch').value || '').trim().toLowerCase();
      let rows = currentTelFilter === 'all' ? allTelemetry : allTelemetry.filter(r => r.eventType === currentTelFilter);
      if (q) {
        rows = rows.filter(r => (
          (r.userEmail || '') + ' ' + (r.title || '') + ' ' + (r.deviceModel || '') + ' ' + (r.osVersion || '') + ' ' + (r.appVersion || '')
        ).toLowerCase().includes(q));
      }
      const list = document.getElementById('list');
      if (!rows.length) {
        list.innerHTML = '<div class="empty">No telemetry records found.</div>';
        return;
      }

      list.innerHTML = rows.map(r => {
        const isFail = r.eventType === 'load_failure';
        const badgeCls = isFail ? 'badge-fail' : 'badge-usage';
        const heading = isFail
          ? (esc(r.title || 'Unknown Title') + ' <span style="color:#9ca3af;font-weight:400">• ' + esc(r.userEmail) + '</span>')
          : (esc(r.userEmail || r.userId) + ' <span style="color:#9ca3af;font-weight:400">• ' + fmtDur(r.usageSeconds) + '</span>');
        const dumpText = esc(JSON.stringify(r.errorDump || {}, null, 2));
        return '<div class="card">' +
          '<div style="width:100%">' +
            '<div style="display:flex;flex-wrap:wrap;justify-content:space-between;align-items:center;gap:10px">' +
              '<div>' +
                '<div class="name">' + heading + '</div>' +
                '<div class="meta">' + esc(fmtDate(r.createdAt)) + ' • ' + esc(r.deviceModel || 'Unknown device') + ' • ' + esc(r.osVersion || '') + ' • v' + esc(r.appVersion || '') + ' • Failures: ' + Number(r.failureCount || 0) + '</div>' +
              '</div>' +
              '<span class="badge ' + badgeCls + '">' + esc(r.eventType) + '</span>' +
            '</div>' +
            '<details><summary>View JSON Dump & Logs</summary><pre class="dump">' + dumpText + '</pre></details>' +
          '</div>' +
        '</div>';
      }).join('');
    }

    function render() {
      if (currentFilter === 'telemetry') {
        renderTelemetry();
        return;
      }
      const counts = { pending: 0, approved: 0, rejected: 0, all: allUsers.length };
      for (const u of allUsers) {
        if (counts[u.status] !== undefined) counts[u.status]++;
      }
      document.getElementById('stats').innerHTML =
        '<div class="stat"><div class="stat-label">Pending</div><div class="stat-val" style="color:#fbbf24">' + counts.pending + '</div></div>' +
        '<div class="stat"><div class="stat-label">Approved</div><div class="stat-val" style="color:#34d399">' + counts.approved + '</div></div>' +
        '<div class="stat"><div class="stat-label">Rejected</div><div class="stat-val" style="color:#f87171">' + counts.rejected + '</div></div>' +
        '<div class="stat"><div class="stat-label">Total Users</div><div class="stat-val">' + counts.all + '</div></div>';

      const rows = currentFilter === 'all' ? allUsers : allUsers.filter(u => u.status === currentFilter);
      const list = document.getElementById('list');
      if (!rows.length) {
        list.innerHTML = '<div class="empty">No users in "' + esc(currentFilter) + '".</div>';
        return;
      }

      list.innerHTML = rows.map(u => {
        const initial = esc((u.name || u.email || '?').slice(0, 1).toUpperCase());
        const avatar = (u.avatarUrl && /^https:\/\//i.test(u.avatarUrl))
          ? '<img class="avatar" src="' + esc(u.avatarUrl) + '" alt="" />'
          : '<div class="avatar">' + initial + '</div>';
        const approveBtn = u.status !== 'approved'
          ? '<button class="btn-approve" onclick="setStatus(\\'' + esc(u.id) + '\\', \\'approved\\', this)">Approve</button>'
          : '';
        const rejectBtn = (!u.isAdmin && u.status !== 'rejected')
          ? '<button class="btn-reject" onclick="setStatus(\\'' + esc(u.id) + '\\', \\'rejected\\', this)">' + (u.status === 'approved' ? 'Revoke' : 'Reject') + '</button>'
          : '';
        return '<div class="card">' +
          '<div class="user-left">' + avatar +
            '<div>' +
              '<div class="name">' + esc(u.name || u.email) + (u.isAdmin ? ' <span style="color:#e50914;font-size:12px">(Owner)</span>' : '') + '</div>' +
              '<div class="email">' + esc(u.email) + '</div>' +
              '<div class="meta">Joined: ' + esc(fmtDate(u.createdAt)) + ' • Devices: ' + Number(u.deviceCount || 0) + ' • Last active: ' + esc(fmtDate(u.lastSeenAt || u.updatedAt)) + '</div>' +
            '</div>' +
          '</div>' +
          '<div class="actions">' +
            '<span class="badge badge-' + esc(u.status) + '">' + esc(u.status) + '</span>' +
            approveBtn + rejectBtn +
          '</div>' +
        '</div>';
      }).join('');
    }

    async function loadUsers() {
      const res = await fetch('/api/admin/users', { credentials: 'same-origin' });
      if (res.status === 401) { location.reload(); return; }
      const data = await res.json();
      if (!data.ok) { alert(data.error || 'Failed to load users'); return; }
      allUsers = data.users || [];
      render();
    }

    async function setStatus(userId, status, btn) {
      if (btn) btn.disabled = true;
      try {
        const res = await fetch('/api/admin/users/status', {
          method: 'POST',
          credentials: 'same-origin',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({ userId, status })
        });
        const data = await res.json();
        if (!data.ok) { alert(data.error || 'Update failed'); return; }
        await loadUsers();
      } finally {
        if (btn) btn.disabled = false;
      }
    }

    async function loadTelemetry() {
      const res = await fetch('/api/admin/telemetry', { credentials: 'same-origin' });
      if (res.status === 401) { location.reload(); return; }
      const data = await res.json();
      if (!data.ok) { alert(data.error || 'Failed to load telemetry'); return; }
      allTelemetry = data.rows || [];
      telemetrySummary = data.summary || telemetrySummary;
      render();
    }

    async function refreshAll() {
      await loadUsers();
      if (currentFilter === 'telemetry') await loadTelemetry();
    }

    async function signOut() {
      await fetch('/api/admin/logout', { method: 'POST', credentials: 'same-origin' });
      location.reload();
    }

    loadUsers();
  </script>
</body>
</html>`;
}

export async function adminPageHandler(req: VercelRequest, res: VercelResponse) {
  const admin = await verifyAdminRequest(req);
  if (!admin) {
    return sendHtml(res, 200, renderLoginHtml(getAdminEmail()));
  }
  return sendHtml(res, 200, renderDashboardHtml(admin.email));
}

export async function adminUsersHandler(req: VercelRequest, res: VercelResponse) {
  const admin = await verifyAdminRequest(req);
  if (!admin) {
    return sendError(res, 401, "Admin sign-in required", "ADMIN_UNAUTHORIZED");
  }
  try {
    const sql = getSql();
    const rows = await sql`
      SELECT u.id, u.email, u.display_name, u.avatar_url, u.status, u.approved_at, u.approved_by,
             u.created_at, u.updated_at,
             COUNT(d.id)::int AS device_count,
             MAX(d.last_seen_at) AS last_seen_at
      FROM users u
      LEFT JOIN devices d ON d.user_id = u.id
      GROUP BY u.id
      ORDER BY
        CASE u.status WHEN 'pending' THEN 0 WHEN 'approved' THEN 1 ELSE 2 END,
        u.created_at DESC
      LIMIT 200
    `;
    return sendJson(res, 200, {
      ok: true,
      users: rows.map((r: any) => ({
        id: String(r.id),
        email: String(r.email),
        name: String(r.display_name || ""),
        avatarUrl: String(r.avatar_url || ""),
        status: String(r.status || "pending"),
        isAdmin: isAdminEmail(String(r.email || "")),
        approvedAt: r.approved_at ? new Date(r.approved_at).toISOString() : null,
        approvedBy: String(r.approved_by || ""),
        createdAt: r.created_at ? new Date(r.created_at).toISOString() : null,
        updatedAt: r.updated_at ? new Date(r.updated_at).toISOString() : null,
        deviceCount: Number(r.device_count || 0),
        lastSeenAt: r.last_seen_at ? new Date(r.last_seen_at).toISOString() : null,
      })),
    });
  } catch (e: any) {
    return sendError(res, 500, e?.message || "Failed to list users");
  }
}

export async function adminSetUserStatusHandler(req: VercelRequest, res: VercelResponse) {
  if (req.method !== "POST") {
    return sendError(res, 405, "Method not allowed");
  }
  const admin = await verifyAdminRequest(req);
  if (!admin) {
    return sendError(res, 401, "Admin sign-in required", "ADMIN_UNAUTHORIZED");
  }
  try {
    const body = await readBodyJson<{ userId?: string; status?: string }>(req);
    const userId = String(body.userId || "").trim();
    const status = String(body.status || "").trim().toLowerCase() as UserApprovalStatus;
    if (!userId || !["approved", "rejected", "pending"].includes(status)) {
      return sendError(res, 400, "Invalid userId or status");
    }

    const sql = getSql();
    const existing = await sql`SELECT id, email FROM users WHERE id = ${userId} LIMIT 1`;
    if (!existing.length) {
      return sendError(res, 404, "User not found");
    }
    if (isAdminEmail(String(existing[0].email || "")) && status !== "approved") {
      return sendError(res, 400, "Cannot revoke owner account");
    }

    await sql`
      UPDATE users
      SET status = ${status},
          approved_at = ${status === "approved" ? new Date().toISOString() : null},
          approved_by = ${status === "approved" ? admin.email : ""},
          updated_at = NOW()
      WHERE id = ${userId}
    `;

    if (status === "rejected") {
      await sql`
        UPDATE refresh_tokens
        SET revoked_at = NOW()
        WHERE user_id = ${userId} AND revoked_at IS NULL
      `;
    }

    await invalidateUserStatusCache(userId);
    return sendJson(res, 200, { ok: true, userId, status });
  } catch (e: any) {
    return sendError(res, 500, e?.message || "Failed to update user status");
  }
}

export async function adminTelemetryHandler(req: VercelRequest, res: VercelResponse) {
  const admin = await verifyAdminRequest(req);
  if (!admin) {
    return sendError(res, 401, "Admin sign-in required", "ADMIN_UNAUTHORIZED");
  }
  try {
    const sql = getSql();
    const check = await sql`SELECT to_regclass('public.user_telemetry') AS tbl`;
    if (!check.length || !check[0].tbl) {
      return sendJson(res, 200, {
        ok: true,
        summary: { totalEvents: 0, failureEvents: 0, totalUsageHours: 0, uniqueUsers: 0 },
        rows: [],
      });
    }
    await sql`DELETE FROM user_telemetry WHERE expires_at < NOW() OR created_at < NOW() - INTERVAL '14 days'`;
    const sumRows = await sql`
      SELECT
        COUNT(*)::int AS total_events,
        COUNT(*) FILTER (WHERE event_type = 'load_failure')::int AS failure_events,
        COALESCE(SUM(usage_seconds), 0)::bigint AS total_usage_sec,
        COUNT(DISTINCT user_id)::int AS unique_users
      FROM user_telemetry
    `;
    const rows = await sql`
      SELECT id, user_id, user_email, event_type, title, usage_seconds, failure_count,
             os_version, app_version, device_model, error_dump, created_at, expires_at
      FROM user_telemetry
      ORDER BY created_at DESC
      LIMIT 200
    `;
    const s = sumRows[0] || {};
    return sendJson(res, 200, {
      ok: true,
      summary: {
        totalEvents: Number(s.total_events || 0),
        failureEvents: Number(s.failure_events || 0),
        totalUsageHours: Number(s.total_usage_sec || 0) / 3600,
        uniqueUsers: Number(s.unique_users || 0),
      },
      rows: rows.map((r: any) => ({
        id: Number(r.id),
        userId: String(r.user_id || ""),
        userEmail: String(r.user_email || ""),
        eventType: String(r.event_type || "usage"),
        title: String(r.title || ""),
        usageSeconds: Number(r.usage_seconds || 0),
        failureCount: Number(r.failure_count || 0),
        osVersion: String(r.os_version || ""),
        appVersion: String(r.app_version || ""),
        deviceModel: String(r.device_model || ""),
        errorDump: r.error_dump || {},
        createdAt: r.created_at ? new Date(r.created_at).toISOString() : null,
        expiresAt: r.expires_at ? new Date(r.expires_at).toISOString() : null,
      })),
    });
  } catch (e: any) {
    return sendError(res, 500, e?.message || "Failed to load telemetry");
  }
}

export async function adminLogoutHandler(req: VercelRequest, res: VercelResponse) {
  if (req.method !== "POST") {
    return sendError(res, 405, "Method not allowed");
  }
  const isHttps = getPublicBaseUrl(req).startsWith("https://");
  clearAdminCookie(res, isHttps);
  return sendJson(res, 200, { ok: true });
}
