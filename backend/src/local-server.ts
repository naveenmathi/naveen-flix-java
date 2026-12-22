import http from "node:http";
import { ensureLocalEnvLoaded } from "./lib/env.js";

import healthHandler from "./routes/health.js";
import tvPageHandler from "./routes/tv.js";
import googleStartHandler from "./routes/auth/google/start.js";
import googleCallbackHandler from "./routes/auth/google/callback.js";
import googleExchangeHandler from "./routes/auth/google/exchange.js";
import tvCodeHandler from "./routes/auth/tv/code.js";
import tvPollHandler from "./routes/auth/tv/poll.js";
import refreshHandler from "./routes/auth/refresh.js";
import logoutHandler from "./routes/auth/logout.js";
import logoutAllHandler from "./routes/auth/logout-all.js";
import meHandler from "./routes/auth/me.js";
import syncPullHandler from "./routes/sync/pull.js";
import syncPushHandler from "./routes/sync/push.js";
import channelsHandler from "./routes/catalog/channels.js";
import channelHandler from "./routes/catalog/channel.js";
import topicHandler from "./routes/catalog/topic.js";
import hotHandler from "./routes/catalog/hot.js";
import searchHandler from "./routes/catalog/search.js";
import vodHandler from "./routes/catalog/vod.js";
import tamilTrendingHandler from "./routes/catalog/tamil-trending.js";
import titleImagesHandler from "./routes/catalog/title-images.js";
import userLanguageHandler from "./routes/user/language.js";
import signStreamHandler from "./routes/stream/sign.js";
import telemetryReportHandler from "./routes/telemetry/report.js";
import {
  adminLogoutHandler,
  adminPageHandler,
  adminSetUserStatusHandler,
  adminTelemetryHandler,
  adminUsersHandler,
} from "./routes/admin.js";

ensureLocalEnvLoaded();

const ROUTES: Record<string, (req: any, res: any) => Promise<void>> = {
  "/api/health": healthHandler,
  "/tv": tvPageHandler,
  "/api/tv": tvPageHandler,
  "/api/auth/google/start": googleStartHandler,
  "/api/auth/google/callback": googleCallbackHandler,
  "/api/auth/google/exchange": googleExchangeHandler,
  "/api/auth/tv/code": tvCodeHandler,
  "/api/auth/tv/poll": tvPollHandler,
  "/api/auth/refresh": refreshHandler,
  "/api/auth/logout": logoutHandler,
  "/api/auth/logout-all": logoutAllHandler,
  "/api/auth/me": meHandler,
  "/api/sync/pull": syncPullHandler,
  "/api/sync/push": syncPushHandler,
  "/api/catalog/channels": channelsHandler,
  "/api/catalog/channel": channelHandler,
  "/api/catalog/topic": topicHandler,
  "/api/catalog/hot": hotHandler,
  "/api/catalog/search": searchHandler,
  "/api/catalog/vod": vodHandler,
  "/api/catalog/tamil-trending": tamilTrendingHandler,
  "/api/catalog/title-images": titleImagesHandler,
  "/api/user/language": userLanguageHandler,
  "/api/stream/sign": signStreamHandler,
  "/api/telemetry/report": telemetryReportHandler,
  "/admin": adminPageHandler,
  "/api/admin": adminPageHandler,
  "/api/admin/users": adminUsersHandler,
  "/api/admin/users/status": adminSetUserStatusHandler,
  "/api/admin/telemetry": adminTelemetryHandler,
  "/api/admin/logout": adminLogoutHandler,
};

function adaptResponse(nodeRes: http.ServerResponse) {
  const wrapper: any = nodeRes;
  wrapper.status = (code: number) => {
    nodeRes.statusCode = code;
    return wrapper;
  };
  wrapper.send = (body: any) => {
    if (!nodeRes.writableEnded) {
      nodeRes.end(typeof body === "string" || Buffer.isBuffer(body) ? body : JSON.stringify(body));
    }
    return wrapper;
  };
  return wrapper;
}

export function createLocalAppServer() {
  return http.createServer(async (req, res) => {
    const parsed = new URL(req.url || "/", `http://${req.headers.host || "127.0.0.1"}`);
    const pathname = parsed.pathname || "/";
    const handler = ROUTES[pathname];
    if (!handler) {
      res.statusCode = 404;
      res.setHeader("Content-Type", "application/json");
      res.end(JSON.stringify({ ok: false, error: `Not found: ${pathname}` }));
      return;
    }
    const adaptedReq: any = req;
    const queryObj: Record<string, string> = {};
    parsed.searchParams.forEach((v, k) => {
      queryObj[k] = v;
    });
    adaptedReq.query = queryObj;
    const adaptedRes = adaptResponse(res);
    try {
      await handler(adaptedReq, adaptedRes);
    } catch (e: any) {
      if (!res.writableEnded) {
        res.statusCode = 500;
        res.setHeader("Content-Type", "application/json");
        res.end(JSON.stringify({ ok: false, error: e?.message || "Internal error" }));
      }
    }
  });
}

if (process.argv[1]?.endsWith("local-server.ts") || process.argv[1]?.endsWith("local-server.js")) {
  const port = Number.parseInt(process.env.PORT || "3000", 10);
  createLocalAppServer().listen(port, "0.0.0.0", () => {
    console.log(`NaveenFlix local backend listening on http://127.0.0.1:${port}`);
  });
}
