package com.custom.naveenflix;

import android.text.TextUtils;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Subtitle lookup adapter (example provider endpoints in showcase) and SRT parser.
 */
public final class OpenSubHelper {
    private static final String TAG = "OpenSub";
    private static final Pattern SEASON_RE = Pattern.compile("(?i)\\s*[-–:]?\\s*(?:season|s)\\s*(\\d+)\\s*$");
    private static final Pattern NUM_RE = Pattern.compile("(\\d+)");
    private static final Pattern TIME_RE = Pattern.compile("(\\d{1,2}):(\\d{2}):(\\d{2})[,.](\\d{1,3})");

    public static class SubItem {
        public final String lang;
        public final String title;
        public final String url;

        public SubItem(String lang, String title, String url) {
            this.lang = lang;
            this.title = title;
            this.url = url;
        }
    }

    public static class Cue {
        public final long startMs;
        public final long endMs;
        public final String text;

        public Cue(long startMs, long endMs, String text) {
            this.startMs = startMs;
            this.endMs = endMs;
            this.text = text;
        }
    }

    private OpenSubHelper() {}

    public static List<SubItem> fetchSubtitles(String rawTitle, String year, String epLabel, boolean isSeries) throws Exception {
        return fetchSubtitles(rawTitle, year, 0, 0, epLabel, isSeries, null);
    }

    public static List<SubItem> fetchSubtitles(String rawTitle, String year, int seasonNum, int episodeNum, String epLabel, boolean isSeries, String explicitImdbId) throws Exception {
        int season = seasonNum > 0 ? seasonNum : 1;
        int ep = episodeNum > 0 ? episodeNum : 1;
        boolean hasSeason = seasonNum > 0;
        String cleanTitle = TorrentioApi.cleanTitle(rawTitle != null ? rawTitle : "");
        if (TextUtils.isEmpty(cleanTitle)) {
            cleanTitle = rawTitle != null ? rawTitle.trim() : "";
        }
        if (TextUtils.isEmpty(year)) {
            year = TorrentioApi.extractYearFromTitle(rawTitle != null ? rawTitle : "");
        }
        Matcher sm = SEASON_RE.matcher(rawTitle != null ? rawTitle.trim() : "");
        if (sm.find()) {
            hasSeason = true;
            if (seasonNum <= 0) {
                season = parseIntSafe(sm.group(1), 1);
            }
        }
        if (episodeNum <= 0 && !TextUtils.isEmpty(epLabel)) {
            Matcher sem = Pattern.compile("(?i)s\\s*\\d+[:\\s._-]*e(?:p|pisode)?\\s*(\\d+)").matcher(epLabel);
            if (sem.find()) {
                ep = parseIntSafe(sem.group(1), 1);
            } else {
                Matcher epm = Pattern.compile("(?i)\\b(?:ep|episode|e)\\s*(\\d+)\\b").matcher(epLabel);
                if (epm.find()) {
                    ep = parseIntSafe(epm.group(1), 1);
                } else {
                    Matcher em = NUM_RE.matcher(epLabel);
                    if (em.find()) {
                        ep = parseIntSafe(em.group(1), 1);
                    }
                }
            }
        }
        boolean seriesMode = isSeries || hasSeason || episodeNum > 0;

        String imdbId = explicitImdbId;
        if (TextUtils.isEmpty(imdbId)) {
            imdbId = lookupImdbId(cleanTitle, year, seriesMode ? "series" : "movie");
            if (TextUtils.isEmpty(imdbId)) {
                seriesMode = !seriesMode;
                imdbId = lookupImdbId(cleanTitle, year, seriesMode ? "series" : "movie");
            }
        }
        if (TextUtils.isEmpty(imdbId)) {
            return new ArrayList<SubItem>();
        }

        String subUrl = seriesMode
                ? ("https://subtitles.example.com/subtitles/series/" + imdbId + ":" + season + ":" + ep + ".json")
                : ("https://subtitles.example.com/subtitles/movie/" + imdbId + ".json");
        JSONObject obj = new JSONObject(httpGetText(subUrl));
        JSONArray arr = obj.optJSONArray("subtitles");
        List<SubItem> out = new ArrayList<SubItem>();
        if (arr == null) return out;

        for (int i = 0; i < arr.length(); i++) {
            JSONObject s = arr.optJSONObject(i);
            if (s == null) continue;
            String url = s.optString("url", "");
            if (TextUtils.isEmpty(url)) continue;
            String lang = s.optString("lang", "unk").toUpperCase(Locale.US);
            String name = s.optString("subtitleFileName", "");
            if (TextUtils.isEmpty(name)) {
                name = s.optString("movieReleaseName", "");
            }
            if (TextUtils.isEmpty(name)) {
                name = "Subtitle #" + (i + 1);
            }
            out.add(new SubItem(lang, "[" + lang + "] " + name, url));
        }

        Collections.sort(out, (a, b) -> {
            int pa = langPriority(a.lang);
            int pb = langPriority(b.lang);
            if (pa != pb) return Integer.compare(pa, pb);
            return a.lang.compareTo(b.lang);
        });
        return out;
    }

    private static int langPriority(String lang) {
        if ("ENG".equals(lang) || "EN".equals(lang)) return 0;
        if ("HIN".equals(lang) || "HI".equals(lang)) return 1;
        if ("TAM".equals(lang) || "TA".equals(lang)) return 2;
        if ("TEL".equals(lang) || "TE".equals(lang)) return 3;
        if ("MAL".equals(lang) || "ML".equals(lang)) return 4;
        return 10;
    }

    private static String lookupImdbId(String title, String year, String type) {
        if (TextUtils.isEmpty(title)) return "";
        try {
            String query = URLEncoder.encode(title + (!TextUtils.isEmpty(year) ? " " + year : ""), "UTF-8").replace("+", "%20");
            String url = "https://metadata.example.com/catalog/" + type + "/top/search=" + query + ".json";
            JSONArray metas = new JSONObject(httpGetText(url)).optJSONArray("metas");
            if ((metas == null || metas.length() == 0) && !TextUtils.isEmpty(year)) {
                String q2 = URLEncoder.encode(title, "UTF-8").replace("+", "%20");
                url = "https://metadata.example.com/catalog/" + type + "/top/search=" + q2 + ".json";
                metas = new JSONObject(httpGetText(url)).optJSONArray("metas");
            }
            if (metas == null || metas.length() == 0) return "";

            String bestId = "";
            for (int i = 0; i < metas.length(); i++) {
                JSONObject m = metas.optJSONObject(i);
                if (m == null) continue;
                String id = m.optString("id", "");
                if (TextUtils.isEmpty(id)) continue;
                if (TextUtils.isEmpty(bestId)) bestId = id;
                String name = m.optString("name", "");
                String rel = m.optString("releaseInfo", "");
                if (name.equalsIgnoreCase(title) && (TextUtils.isEmpty(year) || rel.contains(year))) {
                    return id;
                }
            }
            return bestId;
        } catch (Throwable t) {
            Log.w(TAG, "Metadata lookup failed: " + title, t);
            return "";
        }
    }

    public static List<Cue> downloadAndParseSrt(String url) throws Exception {
        String raw = httpGetText(url);
        return parseSrt(raw);
    }

    public static List<Cue> parseSrt(String raw) {
        List<Cue> cues = new ArrayList<Cue>();
        if (TextUtils.isEmpty(raw)) return cues;
        if (raw.charAt(0) == '\uFEFF') {
            raw = raw.substring(1);
        }
        String[] blocks = raw.replace("\r\n", "\n").replace('\r', '\n').split("\\n\\s*\\n");
        for (String block : blocks) {
            String[] lines = block.split("\\n");
            int tsLineIdx = -1;
            for (int i = 0; i < lines.length; i++) {
                if (lines[i].contains("-->")) {
                    tsLineIdx = i;
                    break;
                }
            }
            if (tsLineIdx < 0) continue;
            String[] span = lines[tsLineIdx].split("-->");
            if (span.length < 2) continue;
            long start = parseTimeMs(span[0]);
            long end = parseTimeMs(span[1]);
            if (start < 0 || end <= start) continue;

            StringBuilder txt = new StringBuilder();
            for (int i = tsLineIdx + 1; i < lines.length; i++) {
                String clean = lines[i].replaceAll("<[^>]+>", "").trim();
                if (!TextUtils.isEmpty(clean)) {
                    if (txt.length() > 0) txt.append('\n');
                    txt.append(clean);
                }
            }
            if (txt.length() > 0) {
                cues.add(new Cue(start, end, txt.toString()));
            }
        }
        Collections.sort(cues, (a, b) -> Long.compare(a.startMs, b.startMs));
        return cues;
    }

    public static String findActiveText(List<Cue> cues, long posMs) {
        if (cues == null || cues.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        int lo = 0;
        int hi = cues.size() - 1;
        int firstCandidate = 0;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (cues.get(mid).endMs < posMs) {
                lo = mid + 1;
                firstCandidate = lo;
            } else {
                hi = mid - 1;
            }
        }
        int startIdx = Math.max(0, firstCandidate - 4);
        for (int i = startIdx; i < cues.size(); i++) {
            Cue c = cues.get(i);
            if (c.startMs > posMs) break;
            if (posMs >= c.startMs && posMs <= c.endMs) {
                if (sb.length() > 0) sb.append('\n');
                sb.append(c.text);
            }
        }
        return sb.toString();
    }

    private static long parseTimeMs(String s) {
        Matcher m = TIME_RE.matcher(s);
        if (!m.find()) return -1L;
        long h = parseIntSafe(m.group(1), 0);
        long min = parseIntSafe(m.group(2), 0);
        long sec = parseIntSafe(m.group(3), 0);
        String msStr = m.group(4);
        while (msStr.length() < 3) msStr += "0";
        long ms = parseIntSafe(msStr.substring(0, 3), 0);
        return ((h * 3600L) + (min * 60L) + sec) * 1000L + ms;
    }

    private static int parseIntSafe(String s, int def) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Throwable ignored) {
            return def;
        }
    }

    public static String httpGetText(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        Ipv4SslSocketFactory.apply(c);
        c.setConnectTimeout(10000);
        c.setReadTimeout(12000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", "Mozilla/5.0");
        c.setRequestProperty("Accept-Encoding", "gzip");
        c.setRequestProperty("Connection", "close");
        try {
            int code = c.getResponseCode();
            if (code >= 400) {
                throw new IllegalStateException("HTTP " + code + " for " + url);
            }
            String enc = c.getContentEncoding();
            InputStream rawIs = c.getInputStream();
            InputStream is = "gzip".equalsIgnoreCase(enc) ? new GZIPInputStream(rawIs) : rawIs;
            try (InputStream in = is) {
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) != -1) {
                    bos.write(buf, 0, n);
                }
                return new String(bos.toByteArray(), "UTF-8");
            }
        } finally {
            c.disconnect();
        }
    }
}
