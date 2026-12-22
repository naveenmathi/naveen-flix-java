package com.custom.naveenflix;

import android.text.TextUtils;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.Serializable;
import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Data model representing a single P2P stream option returned by a stream aggregator.
 * Parses release name, quality (4K, 1080p, etc.), HDR/DV, size, seeders,
 * provider, audio/flag indicators, and constructs magnet links.
 */
public class TorrentStreamItem implements Serializable {
    private static final long serialVersionUID = 1L;

    public String name = "";
    public String title = "";
    public String releaseName = "";
    public String quality = "Unknown";
    public String hdr = "";
    public String codec = "";
    public String sizeFormatted = "";
    public long sizeBytes = 0L;
    public int seeds = 0;
    public String provider = "";
    public String audioLanguages = "";
    public String infoHash = "";
    public int fileIdx = -1;
    public String filename = "";
    public List<String> sources = new ArrayList<>();
    public String magnetUrl = "";

    private static final Pattern PATTERN_SEEDS = Pattern.compile("👤\\s*(\\d+)");
    private static final Pattern PATTERN_SIZE = Pattern.compile("💾\\s*([\\d\\.]+\\s*(?:TB|GB|MB|KB|B))", Pattern.CASE_INSENSITIVE);
    private static final Pattern PATTERN_PROVIDER = Pattern.compile("⚙️\\s*([^\\n\\r]+)");

    public static TorrentStreamItem fromJson(JSONObject obj) {
        if (obj == null) return null;
        TorrentStreamItem item = new TorrentStreamItem();
        item.name = obj.optString("name", "");
        item.title = obj.optString("title", "");
        item.infoHash = obj.optString("infoHash", "");
        item.fileIdx = obj.has("fileIdx") ? obj.optInt("fileIdx", -1) : -1;

        JSONObject behavior = obj.optJSONObject("behaviorHints");
        if (behavior != null) {
            item.filename = behavior.optString("filename", "");
        }

        JSONArray srcArr = obj.optJSONArray("sources");
        if (srcArr != null) {
            for (int i = 0; i < srcArr.length(); i++) {
                String s = srcArr.optString(i, "");
                if (!TextUtils.isEmpty(s)) item.sources.add(s);
            }
        }

        // 1. Parse name field (e.g. "Provider\n4k DV | HDR" or "Provider\n1080p")
        if (!TextUtils.isEmpty(item.name)) {
            String[] nLines = item.name.split("\n");
            if (nLines.length > 1) {
                String qLine = nLines[1].trim();
                String qLower = qLine.toLowerCase(Locale.ROOT);
                if (qLower.contains("4k") || qLower.contains("2160p")) item.quality = "4K UHD";
                else if (qLower.contains("1080p")) item.quality = "1080p FHD";
                else if (qLower.contains("720p")) item.quality = "720p HD";
                else if (qLower.contains("480p")) item.quality = "480p SD";
                else if (qLower.contains("cam") || qLower.contains("scr")) item.quality = "CAM/SCR";
                else item.quality = qLine;

                if (qLower.contains("dv") || qLower.contains("dolby vision")) item.hdr = "Dolby Vision";
                else if (qLower.contains("hdr10+")) item.hdr = "HDR10+";
                else if (qLower.contains("hdr")) item.hdr = "HDR";
            }
        }

        // 2. Parse title lines (Release name, Seeds, Size, Provider, Languages)
        if (!TextUtils.isEmpty(item.title)) {
            String[] tLines = item.title.split("\n");
            if (tLines.length > 0) {
                item.releaseName = tLines[0].trim();
            }

            for (int i = 1; i < tLines.length; i++) {
                String line = tLines[i].trim();
                if (line.isEmpty()) continue;

                Matcher mSeeds = PATTERN_SEEDS.matcher(line);
                if (mSeeds.find()) {
                    try { item.seeds = Integer.parseInt(mSeeds.group(1)); } catch (Exception ignored) {}
                }

                Matcher mSize = PATTERN_SIZE.matcher(line);
                if (mSize.find()) {
                    item.sizeFormatted = mSize.group(1).trim();
                    item.sizeBytes = parseBytes(item.sizeFormatted);
                }

                Matcher mProv = PATTERN_PROVIDER.matcher(line);
                if (mProv.find()) {
                    item.provider = mProv.group(1).trim();
                }

                // Filename or Languages / audio flags line
                String lowerLine = line.toLowerCase(Locale.ROOT);
                if (lowerLine.endsWith(".mkv") || lowerLine.endsWith(".mp4") || lowerLine.endsWith(".avi") || lowerLine.endsWith(".ts") || lowerLine.endsWith(".m4v")) {
                    item.filename = line;
                } else if (!line.contains("👤") && !line.contains("💾") && !line.contains("⚙️") &&
                    (line.contains("Dub") || line.contains("Audio") || containsEmojiFlag(line) || (line.contains("/") && !line.contains(".")))) {
                    item.audioLanguages = line;
                }
            }
        }

        // Detect codec from release name if not set
        String relLower = (item.releaseName + " " + item.filename).toLowerCase(Locale.ROOT);
        if (relLower.contains("hevc") || relLower.contains("x265") || relLower.contains("h265") || relLower.contains("h.265")) {
            item.codec = "HEVC / x265";
        } else if (relLower.contains("av01") || relLower.contains("av1")) {
            item.codec = "AV1";
        } else if (relLower.contains("x264") || relLower.contains("h264") || relLower.contains("h.264")) {
            item.codec = "x264 / AVC";
        }

        // Fallback quality detection if name didn't specify
        if ("Unknown".equals(item.quality)) {
            if (relLower.contains("2160p") || relLower.contains("4k")) item.quality = "4K UHD";
            else if (relLower.contains("1080p")) item.quality = "1080p FHD";
            else if (relLower.contains("720p")) item.quality = "720p HD";
            else if (relLower.contains("480p")) item.quality = "480p SD";
        }

        item.magnetUrl = item.buildMagnetUrl();
        return item;
    }

    private static boolean containsEmojiFlag(String s) {
        if (s == null) return false;
        for (int i = 0; i < s.length(); i++) {
            int cp = s.codePointAt(i);
            // Regional Indicator Symbol letters A-Z are U+1F1E6 to U+1F1FF
            if (cp >= 0x1F1E6 && cp <= 0x1F1FF) return true;
        }
        return false;
    }

    public static long parseBytes(String formatted) {
        if (TextUtils.isEmpty(formatted)) return 0L;
        String clean = formatted.trim().toUpperCase(Locale.ROOT);
        try {
            double multiplier = 1;
            if (clean.endsWith("TB")) multiplier = 1024L * 1024L * 1024L * 1024L;
            else if (clean.endsWith("GB")) multiplier = 1024L * 1024L * 1024L;
            else if (clean.endsWith("MB")) multiplier = 1024L * 1024L;
            else if (clean.endsWith("KB")) multiplier = 1024L;

            String numPart = clean.replaceAll("[^0-9\\.]", "").trim();
            double val = Double.parseDouble(numPart);
            return (long) (val * multiplier);
        } catch (Exception e) {
            return 0L;
        }
    }

    public String buildMagnetUrl() {
        if (TextUtils.isEmpty(infoHash)) return "";
        StringBuilder sb = new StringBuilder("magnet:?xt=urn:btih:").append(infoHash.toLowerCase(Locale.ROOT));

        String dn = !TextUtils.isEmpty(filename) ? filename : releaseName;
        if (!TextUtils.isEmpty(dn)) {
            try {
                sb.append("&dn=").append(URLEncoder.encode(dn, "UTF-8"));
            } catch (UnsupportedEncodingException ignored) {
                sb.append("&dn=").append(dn);
            }
        }

        boolean hasTrackers = false;
        if (sources != null && !sources.isEmpty()) {
            for (String src : sources) {
                if (src.startsWith("tracker:")) {
                    String tr = src.substring("tracker:".length());
                    try {
                        sb.append("&tr=").append(URLEncoder.encode(tr, "UTF-8"));
                        hasTrackers = true;
                    } catch (UnsupportedEncodingException ignored) {}
                }
            }
        }

        String[] topTrackers = {
            "udp://tracker.example.com:1337/announce",
            "https://tracker.example.org/announce"
        };
        for (String tr : topTrackers) {
            try {
                sb.append("&tr=").append(URLEncoder.encode(tr, "UTF-8"));
            } catch (UnsupportedEncodingException ignored) {}
        }

        return sb.toString();
    }

    /**
     * Estimated average bitrate in Megabits per second (Mbps).
     * @param durationMinutes e.g. 120 min for a 2 hour movie. Defaults to 120 if <= 0.
     */
    public double getEstimatedBitrateMbps(int durationMinutes) {
        if (sizeBytes <= 0) return 0.0;
        int mins = durationMinutes > 0 ? durationMinutes : 120;
        long totalBits = sizeBytes * 8L;
        long totalSecs = mins * 60L;
        return (double) totalBits / (totalSecs * 1_000_000.0);
    }

    /**
     * Feasibility health indicator:
     * 0 = Green (Smooth Playback Guaranteed)
     * 1 = Yellow (May Buffer Occasionally)
     * 2 = Red (Buffering Likely / Low seeds or high bitrate)
     */
    public int getBufferHealthCode(double currentSpeedMbps, int durationMinutes) {
        double requiredMbps = getEstimatedBitrateMbps(durationMinutes);
        if (seeds < 5) return 2; // critically low seeders

        if (currentSpeedMbps <= 0.0) {
            // If network speed unknown, judge purely on seeds and file size
            if (seeds >= 30 && sizeBytes < 15L * 1024 * 1024 * 1024) return 0;
            if (seeds >= 10) return 1;
            return 2;
        }

        if (currentSpeedMbps >= 1.35 * requiredMbps && seeds >= 20) {
            return 0; // Green
        } else if (currentSpeedMbps >= 0.9 * requiredMbps && seeds >= 8) {
            return 1; // Yellow
        } else {
            return 2; // Red
        }
    }

    public String getBufferHealthLabel(double currentSpeedMbps, int durationMinutes) {
        int code = getBufferHealthCode(currentSpeedMbps, durationMinutes);
        switch (code) {
            case 0: return "🟢 Smooth Playback";
            case 1: return "🟡 May Buffer";
            case 2:
            default: return "🔴 High Bitrate / Low Seeds";
        }
    }

    public String toJsonString() {
        try {
            JSONObject obj = new JSONObject();
            obj.put("name", name);
            obj.put("title", title);
            obj.put("releaseName", releaseName);
            obj.put("quality", quality);
            obj.put("hdr", hdr);
            obj.put("codec", codec);
            obj.put("sizeFormatted", sizeFormatted);
            obj.put("sizeBytes", sizeBytes);
            obj.put("seeds", seeds);
            obj.put("provider", provider);
            obj.put("audioLanguages", audioLanguages);
            obj.put("infoHash", infoHash);
            obj.put("fileIdx", fileIdx);
            obj.put("filename", filename);
            obj.put("magnetUrl", magnetUrl);
            if (sources != null && !sources.isEmpty()) {
                org.json.JSONArray sArr = new org.json.JSONArray();
                for (String s : sources) sArr.put(s);
                obj.put("sources", sArr);
            }
            return obj.toString();
        } catch (Exception e) {
            return "";
        }
    }

    public static TorrentStreamItem fromJsonString(String json) {
        if (TextUtils.isEmpty(json)) return null;
        try {
            JSONObject obj = new JSONObject(json);
            TorrentStreamItem item = new TorrentStreamItem();
            item.name = obj.optString("name", "");
            item.title = obj.optString("title", "");
            item.releaseName = obj.optString("releaseName", "");
            item.quality = obj.optString("quality", "Unknown");
            item.hdr = obj.optString("hdr", "");
            item.codec = obj.optString("codec", "");
            item.sizeFormatted = obj.optString("sizeFormatted", "");
            item.sizeBytes = obj.optLong("sizeBytes", 0L);
            item.seeds = obj.optInt("seeds", 0);
            item.provider = obj.optString("provider", "");
            item.audioLanguages = obj.optString("audioLanguages", "");
            item.infoHash = obj.optString("infoHash", "");
            item.fileIdx = obj.optInt("fileIdx", -1);
            item.filename = obj.optString("filename", "");
            item.magnetUrl = obj.optString("magnetUrl", "");
            org.json.JSONArray sArr = obj.optJSONArray("sources");
            if (sArr != null) {
                for (int i = 0; i < sArr.length(); i++) item.sources.add(sArr.optString(i));
            }
            if (TextUtils.isEmpty(item.magnetUrl)) item.magnetUrl = item.buildMagnetUrl();
            return item;
        } catch (Exception e) {
            return null;
        }
    }
}
