package com.custom.naveenflix;

import android.text.TextUtils;
import android.util.Base64;
import android.util.Log;
import android.util.LruCache;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Pure-Java local HTTP proxy that resolves server-signed CDN URLs (MP4 and HLS),
 * caches MP4 headers (first 512 KB) for instant start/seek, streams continuously, and resumes on drops.
 */
public final class LocalRangeProxy {
    private static final String TAG = "LocalRangeProxy";
    private static final int HEADER_CACHE_BYTES = 512 * 1024;
    private static final LocalRangeProxy INSTANCE = new LocalRangeProxy();

    private ServerSocket serverSocket;
    private volatile int port = -1;
    private final ExecutorService pool = Executors.newCachedThreadPool();
    private final Map<String, long[]> metaCache = new ConcurrentHashMap<String, long[]>();
    private final Map<String, Boolean> backupPref = new ConcurrentHashMap<String, Boolean>();
    private final Map<String, BackendApiClient.SignedStreamResult> signedCache =
            new ConcurrentHashMap<String, BackendApiClient.SignedStreamResult>();
    private final Map<String, Map<String, String>> tsHeaderCache =
            new ConcurrentHashMap<String, Map<String, String>>();

    private final LruCache<String, byte[]> headerCache = new LruCache<String, byte[]>(8 * 1024 * 1024) {
        @Override
        protected int sizeOf(String key, byte[] value) {
            return value.length;
        }
    };

    private LocalRangeProxy() {}

    public static LocalRangeProxy get() {
        return INSTANCE;
    }

    public synchronized int ensureStarted() {
        if (port > 0 && serverSocket != null && !serverSocket.isClosed()) {
            return port;
        }
        try {
            serverSocket = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"));
            port = serverSocket.getLocalPort();
            Log.i(TAG, "Started LocalRangeProxy on port=" + port);
            Thread acceptThread = new Thread(() -> {
                while (!serverSocket.isClosed()) {
                    try {
                        Socket client = serverSocket.accept();
                        pool.execute(() -> handleClient(client));
                    } catch (Throwable t) {
                        if (!serverSocket.isClosed()) Log.w(TAG, "Accept err", t);
                    }
                }
            }, "LocalRangeProxy-Accept");
            acceptThread.setDaemon(true);
            acceptThread.start();
        } catch (Throwable t) {
            Log.e(TAG, "Failed to start LocalRangeProxy", t);
        }
        return port;
    }

    public String wrap(String upstreamUrl) {
        if (TextUtils.isEmpty(upstreamUrl)) return upstreamUrl;
        if (upstreamUrl.startsWith("http://127.0.0.1:")) return upstreamUrl;
        int p = ensureStarted();
        if (p <= 0) return upstreamUrl;
        String b64 = Base64.encodeToString(upstreamUrl.getBytes(), Base64.URL_SAFE | Base64.NO_WRAP);
        String lower = upstreamUrl.toLowerCase(Locale.US);
        String pathOnly = lower.contains("?") ? lower.substring(0, lower.indexOf('?')) : lower;
        if (pathOnly.endsWith(".m3u8") || lower.endsWith("/m3u8")) {
            return "http://127.0.0.1:" + p + "/stream.m3u8?u=" + b64;
        }
        if (pathOnly.endsWith(".ts") || lower.endsWith("/ts")) {
            return "http://127.0.0.1:" + p + "/stream.ts?u=" + b64;
        }
        return "http://127.0.0.1:" + p + "/stream.mp4?u=" + b64;
    }

    public void invalidateStream(String streamRef, boolean preferBackup) {
        if (TextUtils.isEmpty(streamRef)) return;
        signedCache.remove(streamRef);
        metaCache.remove(streamRef);
        if (preferBackup) {
            Boolean cur = backupPref.get(streamRef);
            backupPref.put(streamRef, Boolean.valueOf(!Boolean.TRUE.equals(cur)));
        }
    }

    public BackendApiClient.SignedStreamResult resolveSignedStream(String streamRef, boolean forceRefresh) throws Exception {
        if (!forceRefresh) {
            BackendApiClient.SignedStreamResult cached = signedCache.get(streamRef);
            if (cached != null && (cached.expiresAt <= 0L || System.currentTimeMillis() < cached.expiresAt - 60_000L)) {
                return cached;
            }
        }
        if (streamRef != null && streamRef.startsWith("nflx://vod/")) {
            String[] parts = streamRef.substring("nflx://vod/".length()).split("/");
            if (parts.length >= 3) {
                int vodId = Integer.parseInt(parts[0]);
                int audioType = Integer.parseInt(parts[1]);
                int epIndex = Integer.parseInt(parts[2]);
                BackendApiClient.SignedStreamResult fresh = BackendApiClient.get().signStream(FilmApp.get(), vodId, audioType, epIndex, false);
                signedCache.put(streamRef, fresh);
                return fresh;
            }
        }
        // Fallback if already an HTTP URL
        BackendApiClient.SignedStreamResult direct = new BackendApiClient.SignedStreamResult();
        direct.signedUrl = streamRef;
        direct.expiresAt = System.currentTimeMillis() + 3600_000L;
        return direct;
    }

    private void handleClient(Socket sock) {
        try {
            sock.setSoTimeout(30000);
            BufferedReader br = new BufferedReader(new InputStreamReader(sock.getInputStream(), "US-ASCII"));
            String requestLine = br.readLine();
            if (requestLine == null) {
                sock.close();
                return;
            }
            String[] parts = requestLine.split(" ");
            String method = parts[0];
            String path = parts.length > 1 ? parts[1] : "/";
            String rangeHdr = null;
            String line;
            while ((line = br.readLine()) != null && line.length() > 0) {
                if (line.regionMatches(true, 0, "Range:", 0, 6)) {
                    rangeHdr = line.substring(6).trim();
                }
            }

            int ui = path.indexOf("u=");
            if (ui == -1) {
                sock.close();
                return;
            }
            String b64 = path.substring(ui + 2);
            int amp = b64.indexOf('&');
            if (amp != -1) b64 = b64.substring(0, amp);
            String upstream = new String(Base64.decode(b64, Base64.URL_SAFE), "UTF-8");

            if (path.startsWith("/stream.m3u8")) {
                handleM3u8(sock, method, upstream);
                return;
            }

            boolean isTs = path.startsWith("/stream.ts");
            long totalSize = probeTotalSize(upstream);
            if (totalSize <= 0) {
                if (isTs) {
                    streamDirect(sock, method, upstream);
                    return;
                }
                writeStatus(sock.getOutputStream(), "HTTP/1.1 502 Bad Gateway\r\nContent-Length: 0\r\nConnection: close\r\n\r\n");
                sock.close();
                return;
            }

            long start = 0;
            long end = totalSize - 1;
            boolean isPartial = false;
            if (!TextUtils.isEmpty(rangeHdr) && rangeHdr.startsWith("bytes=")) {
                isPartial = true;
                String spec = rangeHdr.substring(6).trim();
                int dash = spec.indexOf('-');
                if (dash >= 0) {
                    String sPart = spec.substring(0, dash).trim();
                    String ePart = spec.substring(dash + 1).trim();
                    if (!TextUtils.isEmpty(sPart)) start = Long.parseLong(sPart);
                    if (!TextUtils.isEmpty(ePart)) end = Math.min(totalSize - 1, Long.parseLong(ePart));
                }
            }
            if (start < 0 || start >= totalSize || end < start) {
                writeStatus(sock.getOutputStream(),
                        "HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */" + totalSize + "\r\nConnection: close\r\n\r\n");
                sock.close();
                return;
            }

            long contentLen = end - start + 1;
            OutputStream os = sock.getOutputStream();
            StringBuilder hdr = new StringBuilder();
            hdr.append(isPartial ? "HTTP/1.1 206 Partial Content\r\n" : "HTTP/1.1 200 OK\r\n");
            hdr.append("Content-Type: ").append(isTs ? "video/mp2t" : "video/mp4").append("\r\n");
            hdr.append("Accept-Ranges: bytes\r\n");
            hdr.append("Content-Length: ").append(contentLen).append("\r\n");
            if (isPartial) {
                hdr.append("Content-Range: bytes ").append(start).append('-').append(end).append('/').append(totalSize).append("\r\n");
            }
            hdr.append("Connection: close\r\n\r\n");
            os.write(hdr.toString().getBytes("US-ASCII"));
            os.flush();

            if ("HEAD".equalsIgnoreCase(method)) {
                sock.close();
                return;
            }

            long pos = start;
            byte[] cachedHdr = isTs ? null : headerCache.get(upstream);
            if (cachedHdr != null && pos < cachedHdr.length) {
                int off = (int) pos;
                int avail = cachedHdr.length - off;
                int toWrite = (int) Math.min(avail, (end - pos) + 1);
                os.write(cachedHdr, off, toWrite);
                os.flush();
                pos += toWrite;
            }

            if (pos <= end) {
                streamRangeWithResume(upstream, pos, end, os, !isTs && cachedHdr == null && pos == 0);
            }
        } catch (IOException ignored) {
        } catch (Throwable t) {
            Log.w(TAG, "Proxy client error: " + t.getMessage());
        } finally {
            try { sock.close(); } catch (Throwable ignored) {}
        }
    }

    private void streamRangeWithResume(String upstream, long start, long end, OutputStream os, boolean captureHeader)
            throws IOException {
        long cur = start;
        boolean pref = Boolean.TRUE.equals(backupPref.get(upstream));
        ByteArrayOutputStream hdrBuf = captureHeader ? new ByteArrayOutputStream(HEADER_CACHE_BYTES) : null;
        byte[] buf = new byte[65536];

        for (int attempt = 0; attempt < 8 && cur <= end; attempt++) {
            HttpURLConnection c = null;
            boolean clientClosed = false;
            long backoffMs = 150L * (1L << Math.min(attempt, 3));
            try {
                BackendApiClient.SignedStreamResult signed = resolveSignedStream(upstream, attempt == 3);
                boolean hasBackup = !TextUtils.isEmpty(signed.backupSignedUrl);
                boolean tryBackup = (attempt >= 1 && hasBackup) ? !pref : pref;
                String targetUrl = (tryBackup && hasBackup) ? signed.backupSignedUrl : signed.signedUrl;

                c = CdnSigner.get().openSignedConnection(targetUrl, signed.headers, "bytes=" + cur + "-" + end);
                int code = c.getResponseCode();
                Log.i("NaveenFlix", "PROXY_RANGE attempt=" + attempt + " cur=" + cur + " end=" + end + " code=" + code);
                if (code == 403 || code == 410) {
                    signedCache.remove(upstream);
                    Thread.sleep(backoffMs);
                    continue;
                }
                if (code != 200 && code != 206) {
                    Thread.sleep(backoffMs);
                    continue;
                }
                long upstreamOffset = (code == 200) ? 0L : cur;
                try (InputStream is = c.getInputStream()) {
                    int n;
                    while (cur <= end && (n = is.read(buf)) != -1) {
                        int off = 0;
                        int keep = 0;
                        if (upstreamOffset < cur) {
                            long skip = Math.min(n, cur - upstreamOffset);
                            upstreamOffset += skip;
                            if (skip >= n) continue;
                            off = (int) skip;
                            keep = (int) Math.min(n - off, (end - cur) + 1);
                        } else {
                            keep = (int) Math.min(n, (end - cur) + 1);
                        }
                        try {
                            os.write(buf, off, keep);
                        } catch (IOException writeErr) {
                            clientClosed = true;
                            throw writeErr;
                        }
                        if (hdrBuf != null && hdrBuf.size() < HEADER_CACHE_BYTES) {
                            int hKeep = Math.min(keep, HEADER_CACHE_BYTES - hdrBuf.size());
                            hdrBuf.write(buf, off, hKeep);
                        }
                        cur += keep;
                        upstreamOffset += keep;
                        if (hdrBuf != null && hdrBuf.size() >= HEADER_CACHE_BYTES) {
                            headerCache.put(upstream, hdrBuf.toByteArray());
                            hdrBuf = null;
                        }
                    }
                }
                if (cur > end) break;
            } catch (IOException ioe) {
                if (clientClosed) throw ioe;
                try { Thread.sleep(backoffMs); } catch (InterruptedException ignored) {}
            } catch (Throwable t) {
                try { Thread.sleep(backoffMs); } catch (InterruptedException ignored) {}
            } finally {
                if (c != null) c.disconnect();
            }
        }
        if (hdrBuf != null && hdrBuf.size() > 0) {
            headerCache.put(upstream, hdrBuf.toByteArray());
        }
        os.flush();
    }

    private void handleM3u8(Socket sock, String method, String upstream) throws IOException {
        byte[] body = null;
        try {
            BackendApiClient.SignedStreamResult signed = resolveSignedStream(upstream, true);
            String text = signed.playlistText;
            if (!TextUtils.isEmpty(text)) {
                StringBuilder out = new StringBuilder();
                for (String line : text.split("\\r?\\n")) {
                    String s = line.trim();
                    if (!TextUtils.isEmpty(s) && !s.startsWith("#")) {
                        tsHeaderCache.put(s, signed.headers);
                        String b64 = Base64.encodeToString(s.getBytes("UTF-8"), Base64.URL_SAFE | Base64.NO_WRAP);
                        out.append("http://127.0.0.1:").append(port).append("/stream.ts?u=").append(b64).append('\n');
                    } else {
                        out.append(line).append('\n');
                    }
                }
                body = out.toString().getBytes("UTF-8");
            }
        } catch (Throwable t) {
            Log.w(TAG, "M3U8 resolve failed: " + t.getMessage());
        }

        OutputStream os = sock.getOutputStream();
        if (body == null) {
            writeStatus(os, "HTTP/1.1 502 Bad Gateway\r\nContent-Length: 0\r\nConnection: close\r\n\r\n");
            return;
        }
        String hdr = "HTTP/1.1 200 OK\r\n"
                + "Content-Type: application/vnd.apple.mpegurl\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "Connection: close\r\n\r\n";
        os.write(hdr.getBytes("US-ASCII"));
        if (!"HEAD".equalsIgnoreCase(method)) {
            os.write(body);
        }
        os.flush();
    }

    private void streamDirect(Socket sock, String method, String upstream) throws IOException {
        HttpURLConnection c = null;
        try {
            Map<String, String> headers = tsHeaderCache.get(upstream);
            c = CdnSigner.get().openSignedConnection(upstream, headers, null);
            int code = c.getResponseCode();
            if (code >= 200 && code < 400) {
                OutputStream os = sock.getOutputStream();
                int cl = c.getContentLength();
                StringBuilder hdr = new StringBuilder("HTTP/1.1 200 OK\r\nContent-Type: video/mp2t\r\n");
                if (cl >= 0) hdr.append("Content-Length: ").append(cl).append("\r\n");
                hdr.append("Connection: close\r\n\r\n");
                os.write(hdr.toString().getBytes("US-ASCII"));
                if (!"HEAD".equalsIgnoreCase(method)) {
                    try (InputStream is = c.getInputStream()) {
                        byte[] buf = new byte[32768];
                        int n;
                        while ((n = is.read(buf)) != -1) {
                            os.write(buf, 0, n);
                        }
                    }
                }
                os.flush();
                return;
            }
        } catch (Throwable ignored) {
        } finally {
            if (c != null) c.disconnect();
        }
        writeStatus(sock.getOutputStream(), "HTTP/1.1 502 Bad Gateway\r\nContent-Length: 0\r\nConnection: close\r\n\r\n");
    }

    private long probeTotalSize(String upstream) {
        long[] cached = metaCache.get(upstream);
        if (cached != null && cached[0] > 0) return cached[0];
        try {
            BackendApiClient.SignedStreamResult signed = resolveSignedStream(upstream, false);
            boolean hasBackup = !TextUtils.isEmpty(signed.backupSignedUrl);
            boolean[] modes = hasBackup ? new boolean[]{false, true} : new boolean[]{false};
            for (boolean useBackup : modes) {
                String targetUrl = (useBackup && hasBackup) ? signed.backupSignedUrl : signed.signedUrl;
                HttpURLConnection c = null;
                try {
                    c = CdnSigner.get().openSignedConnection(targetUrl, signed.headers, "bytes=0-1", 5000, 6000);
                    int code = c.getResponseCode();
                    if (code == 206) {
                        String cr = c.getHeaderField("Content-Range");
                        if (cr != null) {
                            int slash = cr.lastIndexOf('/');
                            if (slash != -1) {
                                long total = Long.parseLong(cr.substring(slash + 1).trim());
                                if (total > 0) {
                                    metaCache.put(upstream, new long[]{total});
                                    backupPref.put(upstream, Boolean.valueOf(useBackup));
                                    return total;
                                }
                            }
                        }
                    } else if (code == 200) {
                        String cl = c.getHeaderField("Content-Length");
                        if (!TextUtils.isEmpty(cl)) {
                            long len = Long.parseLong(cl.trim());
                            if (len > 0) {
                                metaCache.put(upstream, new long[]{len});
                                backupPref.put(upstream, Boolean.valueOf(useBackup));
                                return len;
                            }
                        }
                    }
                } catch (Throwable ignored) {
                } finally {
                    if (c != null) c.disconnect();
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "probeTotalSize failed: " + t.getMessage());
        }
        return -1;
    }

    private static void writeStatus(OutputStream os, String msg) throws IOException {
        os.write(msg.getBytes("US-ASCII"));
        os.flush();
    }
}
