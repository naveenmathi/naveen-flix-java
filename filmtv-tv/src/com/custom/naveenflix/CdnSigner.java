package com.custom.naveenflix;

import android.text.TextUtils;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Map;

/**
 * HTTP connection helper for server-signed CDN URLs.
 * Contains zero signing secrets or keys; all signing happens on the backend server.
 */
public final class CdnSigner {
    private static final CdnSigner INSTANCE = new CdnSigner();

    private CdnSigner() {}

    public static CdnSigner get() {
        return INSTANCE;
    }

    public HttpURLConnection openSignedConnection(String signedUrl, Map<String, String> headers, String rangeHeader) throws IOException {
        return openSignedConnection(signedUrl, headers, rangeHeader, 8000, 12000);
    }

    public HttpURLConnection openSignedConnection(String signedUrl, Map<String, String> headers, String rangeHeader,
                                                  int connectTimeoutMs, int readTimeoutMs) throws IOException {
        String current = signedUrl;
        for (int hop = 0; hop < 4; hop++) {
            HttpURLConnection conn = (HttpURLConnection) new URL(current).openConnection();
            Ipv4SslSocketFactory.apply(conn);
            conn.setConnectTimeout(connectTimeoutMs);
            conn.setReadTimeout(readTimeoutMs);
            conn.setInstanceFollowRedirects(false);
            if (headers != null) {
                for (Map.Entry<String, String> e : headers.entrySet()) {
                    if (!TextUtils.isEmpty(e.getKey()) && e.getValue() != null) {
                        conn.setRequestProperty(e.getKey(), e.getValue());
                    }
                }
            }
            if (headers == null || !headers.containsKey("User-Agent")) {
                conn.setRequestProperty("User-Agent", "NaveenFlix-MediaClient/1.0");
            }
            conn.setRequestProperty("Accept", "*/*");
            conn.setRequestProperty("Connection", "close");
            if (!TextUtils.isEmpty(rangeHeader)) {
                conn.setRequestProperty("Range", rangeHeader);
            }
            int code = conn.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String loc = conn.getHeaderField("Location");
                conn.disconnect();
                if (!TextUtils.isEmpty(loc)) {
                    current = new URL(new URL(current), loc).toString();
                    continue;
                }
            }
            return conn;
        }
        throw new IOException("Too many redirects");
    }
}
