# NaveenFlix — Cross-Device Android TV & Mobile Streaming Architecture

> **Portfolio / Architecture Showcase Repository**  
> Built to demonstrate end-to-end systems architecture across **Android (TV + Mobile)**, **Pure-Java Local HTTP Range Proxying**, **Serverless Control Plane (Vercel + Neon Postgres + Upstash Redis)**, and **Real-Time Telemetry & Failure Diagnostics**.  
> *Upstream media source adapters and signing keys are abstracted behind pluggable provider interfaces (`backend/src/lib/filmtv.ts`, `AppConfigManager.java`).*

---

## System Architecture

```mermaid
flowchart LR
  subgraph Client["Android Client (TV D-Pad + Mobile Portrait/Landscape)"]
    UI["Programmatic Views\n(MainActivity, DetailActivity, SearchActivity)"]
    Player["PlayerActivity + MediaPlaybackService"]
    Proxy["LocalRangeProxy\n(512KB Header Cache + Resume)"]
    TLS["Ipv4SslSocketFactory\n(Multi-IP IPv4 Fallback)"]
    Tel["TelemetryManager\n(Offline Queue + 15s/40s Timeout)"]
  end

  subgraph ControlPlane["Serverless Control Plane (Vercel)"]
    API["REST API Router (/api/*)"]
    Auth["JWT + Google OAuth + QR TV Pairing"]
    Catalog["Catalog & Pluggable Stream Adapter"]
    Admin["/admin Web Dashboard\n(Approvals + Telemetry UI)"]
  end

  subgraph Data["Cloud Data Layer"]
    PG[("Neon Postgres\n(users, sync, user_telemetry)")]
    Redis[("Upstash Redis\n(rate limits, metadata cache)")]
  end

  UI --> API
  Player --> Proxy --> TLS
  Proxy --> API
  Tel --> API
  API --> Auth --> PG
  API --> Catalog --> Redis
  Admin --> PG
```

---

## Key Architectural Highlights

### 1. Pure-Java Local HTTP Range Proxy (`LocalRangeProxy.java` & `Ipv4SslSocketFactory.java`)
- **Zero-copy Range Streaming & 512 KB MP4 Header Cache**: Eliminates cold-seek stalls by serving MP4 `moov` atoms from memory (`LruCache`) and resuming mid-stream drops with exponential backoff.
- **IPv4 Multi-IP Fallback**: Resolves all `A` records and iterates with bounded per-IP connect timeouts to bypass ISP IPv6 PMTUD blackholes while preserving TLS SNI.

### 2. Serverless Control Plane & Cross-Device Sync (`backend/`)
- **Authentication & TV QR Pairing**: Google OAuth 2.0 + HS256 JWT access/refresh rotation + `/tv` browser-to-TV QR code pairing.
- **Multi-Device Watch History Sync**: Offline SQLite (`WatchHistoryDb.java`) synchronized incrementally with Neon Postgres (`/api/sync/pull`, `/api/sync/push`).
- **Two-Layer Caching & Rate Limiting**: Upstash Redis caches metadata/images (`24h` TTL) and enforces per-user stream-sign rate limits.

### 3. Production Telemetry & Admin Observability (`TelemetryManager.java`, `report.ts`, `admin.ts`)
- **Automatic Load-Failure Capture**: Triggers at `15s` (direct streams) / `40s` (P2P streams) if playback fails to prepare, capturing device model, OS version, app version, active network/DNS info, and scrubbed `logcat` lines (`Authorization`/tokens redacted).
- **Single-Query Batch Ingestion**: Uses `jsonb_to_recordset` in Neon Postgres to ingest offline-queued mobile/TV reports in a single round-trip with automatic **14-day TTL expiry**.
- **Admin Dashboard (`/admin`)**: Owner-authenticated web console for user approvals and live telemetry/failure inspection.

### 4. Adaptive Android TV & Mobile UI (Zero External UI Dependencies)
- **Android TV**: Left-hand auto-hiding navigation rail, top-half hero trailer preview with mute/pause controls, numbered Top 10 row, and D-pad-first seek acceleration.
- **Mobile**: Adaptive portrait/landscape player with single-tap center Play/Pause, gesture brightness/volume/seek scrubbing, and background audio notification controls (`MediaPlaybackService`).

---

## Screenshots

| Android TV — Home & Hero Preview | Android TV — Top 10 & Discovery |
|---|---|
| ![TV Home](docs/screenshots/tv_home_hero.png) | ![TV Top 10](docs/screenshots/tv_top10.png) |

| Android TV — Details Overlay | Mobile — Home | Mobile — Portrait Player |
|---|---|---|
| ![TV Detail](docs/screenshots/tv_detail_overlay.png) | ![Mobile Home](docs/screenshots/mobile_home.png) | ![Mobile Player](docs/screenshots/mobile_player.png) |

---

## Repository Structure

```text
├── backend/
│   ├── api/index.ts                  # Vercel serverless router
│   ├── src/
│   │   ├── lib/                      # Auth, JWT, Neon DB, Redis cache, pluggable catalog stub
│   │   └── routes/                   # Auth, catalog, stream sign, sync, telemetry, /admin UI
│   ├── package.json
│   └── tsconfig.json
├── filmtv-tv/
│   ├── AndroidManifest.xml
│   └── src/com/custom/naveenflix/    # Android TV & Mobile Java source
└── docs/screenshots/                 # Verified TV & Mobile UI captures
```

## Verification

- **Backend TypeScript**: `cd backend && npm run typecheck` (`tsc --noEmit`)
- **Android Java**: Compiles cleanly against Android SDK 35/37 (`javac --release 8`)
