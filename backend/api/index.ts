import healthHandler from "../src/routes/health.js";
import tvPageHandler from "../src/routes/tv.js";
import googleStartHandler from "../src/routes/auth/google/start.js";
import googleCallbackHandler from "../src/routes/auth/google/callback.js";
import googleExchangeHandler from "../src/routes/auth/google/exchange.js";
import tvCodeHandler from "../src/routes/auth/tv/code.js";
import tvPollHandler from "../src/routes/auth/tv/poll.js";
import refreshHandler from "../src/routes/auth/refresh.js";
import logoutHandler from "../src/routes/auth/logout.js";
import logoutAllHandler from "../src/routes/auth/logout-all.js";
import meHandler from "../src/routes/auth/me.js";
import syncPullHandler from "../src/routes/sync/pull.js";
import syncPushHandler from "../src/routes/sync/push.js";
import channelsHandler from "../src/routes/catalog/channels.js";
import channelHandler from "../src/routes/catalog/channel.js";
import topicHandler from "../src/routes/catalog/topic.js";
import hotHandler from "../src/routes/catalog/hot.js";
import searchHandler from "../src/routes/catalog/search.js";
import vodHandler from "../src/routes/catalog/vod.js";
import tamilTrendingHandler from "../src/routes/catalog/tamil-trending.js";
import titleImagesHandler from "../src/routes/catalog/title-images.js";
import userLanguageHandler from "../src/routes/user/language.js";
import signStreamHandler from "../src/routes/stream/sign.js";
import telemetryReportHandler from "../src/routes/telemetry/report.js";
import {
  adminLogoutHandler,
  adminPageHandler,
  adminSetUserStatusHandler,
  adminTelemetryHandler,
  adminUsersHandler,
} from "../src/routes/admin.js";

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

export default async function handler(req: any, res: any): Promise<void> {
  const rawUrl = String(req.url || "/");
  const parsed = new URL(rawUrl, "http://localhost");
  const pathname = parsed.pathname.replace(/\/+$/, "") || "/";
  const routeHandler = ROUTES[pathname];
  if (!routeHandler) {
    res.statusCode = 404;
    res.setHeader("Content-Type", "application/json; charset=utf-8");
    res.end(JSON.stringify({ error: "not_found", path: pathname }));
    return;
  }
  await routeHandler(req, res);
}
