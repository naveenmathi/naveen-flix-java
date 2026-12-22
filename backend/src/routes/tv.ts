import type { VercelRequest, VercelResponse } from "@vercel/node";
import { getQueryString, sendHtml } from "../lib/http.js";

export default async function handler(req: VercelRequest, res: VercelResponse) {
  const code = getQueryString(req, "code").replace(/[^A-Za-z0-9]/g, "").toUpperCase();
  const safeCode = code.replace(/"/g, "");

  const html = `<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width,initial-scale=1" />
  <title>Link Android TV — NaveenFlix</title>
  <style>
    body{margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;background:#0a0708;color:#fff;font-family:system-ui,-apple-system,sans-serif;padding:20px}
    .card{max-width:420px;width:100%;background:#140e10;border:1px solid #35181c;border-radius:16px;padding:28px;text-align:center}
    .brand{color:#e50914;font-weight:800;font-size:20px;letter-spacing:1px;margin-bottom:14px}
    h1{font-size:20px;margin:0 0 8px}
    p{color:#b0b3b8;font-size:14px;line-height:1.5;margin:0 0 20px}
    input{width:100%;box-sizing:border-box;background:#0a0708;border:2px solid #35181c;border-radius:10px;color:#fff;font-size:24px;font-weight:700;letter-spacing:6px;text-align:center;text-transform:uppercase;padding:12px;margin-bottom:16px}
    button{width:100%;background:#e50914;color:#fff;border:0;border-radius:10px;font-size:16px;font-weight:700;padding:14px;cursor:pointer}
  </style>
</head>
<body>
  <div class="card">
    <div class="brand">◆ NAVEENFLIX</div>
    <h1>Link Your TV Device</h1>
    <p>Confirm the 6-character code displayed on your TV screen and sign in with Google.</p>
    <form method="GET" action="/api/auth/google/start">
      <input name="tvCode" maxlength="8" placeholder="ABC123" value="${safeCode}" required />
      <button type="submit">Continue with Google</button>
    </form>
  </div>
</body>
</html>`;

  sendHtml(res, 200, html);
}
