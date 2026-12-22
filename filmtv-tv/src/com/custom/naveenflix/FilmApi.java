package com.custom.naveenflix;

import android.text.TextUtils;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Catalog and stream client backed exclusively by the authenticated cloud backend API.
 * Contains zero upstream URLs, AES keys, or signing secrets.
 */
public final class FilmApi {
    private FilmApi() {}

    public static class ChannelTab {
        public final int id;
        public final String name;
        public ChannelTab(int id, String name) {
            this.id = id;
            this.name = name;
        }
    }

    public static class VodItem {
        public final int vodId;
        public final String title;
        public final String pic;
        public final String year;
        public final String score;
        public final String lang;
        public final String serial;
        public final boolean isTopic;
        public final int topicId;
        public final String watchSubLabel;
        public final long watchPosMs;
        public final long watchDurMs;

        public VodItem(int vodId, String title, String pic, String year, String score, String lang, String serial) {
            this.vodId = vodId;
            this.title = title;
            this.pic = pic;
            this.year = year;
            this.score = score;
            this.lang = lang;
            this.serial = serial;
            this.isTopic = false;
            this.topicId = 0;
            this.watchSubLabel = "";
            this.watchPosMs = 0L;
            this.watchDurMs = 0L;
        }

        public static VodItem history(int vodId, String title, String pic, String year, String score, String lang,
                                      String watchSubLabel, long watchPosMs, long watchDurMs) {
            return new VodItem(vodId, title, pic, year, score, lang, watchSubLabel, watchPosMs, watchDurMs);
        }

        private VodItem(int vodId, String title, String pic, String year, String score, String lang,
                        String watchSubLabel, long watchPosMs, long watchDurMs) {
            this.vodId = vodId;
            this.title = title;
            this.pic = pic;
            this.year = year;
            this.score = score;
            this.lang = lang;
            this.serial = "";
            this.isTopic = false;
            this.topicId = 0;
            this.watchSubLabel = watchSubLabel != null ? watchSubLabel : "";
            this.watchPosMs = watchPosMs;
            this.watchDurMs = watchDurMs;
        }

        public static VodItem topic(int topicId, String title, String pic) {
            return new VodItem(topicId, title, pic, true);
        }

        private VodItem(int topicId, String title, String pic, boolean isTopic) {
            this.vodId = 0;
            this.topicId = topicId;
            this.title = title;
            this.pic = pic;
            this.year = "";
            this.score = "";
            this.lang = "";
            this.serial = "";
            this.isTopic = isTopic;
            this.watchSubLabel = "";
            this.watchPosMs = 0L;
            this.watchDurMs = 0L;
        }
    }

    public static class SectionRow {
        public final String title;
        public final List<VodItem> items;
        public SectionRow(String title, List<VodItem> items) {
            this.title = title;
            this.items = items;
        }
    }

    public static class EpisodeItem {
        public String title;
        public final String rawUrl;
        public final String duration;
        public String pic;
        public String overview = "";
        public String released = "";
        public EpisodeItem(String title, String rawUrl, String duration, String pic) {
            this.title = title;
            this.rawUrl = rawUrl;
            this.duration = duration;
            this.pic = pic != null ? pic : "";
            this.overview = "";
        }
        public EpisodeItem(String title, String rawUrl, String duration) {
            this(title, rawUrl, duration, "");
        }
    }

    public static class SeasonItem {
        public final int vodId;
        public final String label;
        public final boolean current;
        public SeasonItem(int vodId, String label, boolean current) {
            this.vodId = vodId;
            this.label = label;
            this.current = current;
        }
    }

    public static class AudioOption {
        public final int type;
        public final String name;
        public AudioOption(int type, String name) {
            this.type = type;
            this.name = name;
        }
    }

    public static class VodDetail {
        public int vodId;
        public String title = "";
        public String pic = "";
        public String year = "";
        public String score = "";
        public String lang = "";
        public String director = "";
        public String actor = "";
        public String blurb = "";
        public String tag = "";
        public int audioType = 1;
        public final List<AudioOption> audioOptions = new ArrayList<AudioOption>();
        public final List<EpisodeItem> episodes = new ArrayList<EpisodeItem>();
        public final List<SeasonItem> seasons = new ArrayList<SeasonItem>();
    }

    public static void ensureSessionReady() {
        LocalRangeProxy.get().ensureStarted();
    }

    public static List<ChannelTab> getChannels() throws Exception {
        JSONObject obj = BackendApiClient.get().getChannels(FilmApp.get());
        JSONArray arr = obj.optJSONArray("channels");
        List<ChannelTab> out = new ArrayList<ChannelTab>();
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null) {
                    out.add(new ChannelTab(o.optInt("id"), o.optString("name", "Channel")));
                }
            }
        }
        return out;
    }

    public static List<SectionRow> getChannelSections(int channelId, int page) throws Exception {
        JSONObject obj = BackendApiClient.get().getChannelSections(FilmApp.get(), channelId, page);
        JSONArray secs = obj.optJSONArray("sections");
        List<SectionRow> sections = new ArrayList<SectionRow>();
        if (secs == null) return sections;

        for (int i = 0; i < secs.length(); i++) {
            JSONObject sec = secs.optJSONObject(i);
            if (sec == null) continue;
            String title = sec.optString("title", "Videos");
            List<VodItem> items = parseVodArray(sec.optJSONArray("items"));
            if (!items.isEmpty()) {
                sections.add(new SectionRow(title, items));
            }
        }
        return sections;
    }

    public static List<VodItem> getTopicVideos(int topicId, int page) throws Exception {
        ensureSessionReady();
        JSONObject obj = BackendApiClient.get().getTopicVideos(FilmApp.get(), topicId, page);
        return parseVodArray(obj.optJSONArray("items"));
    }

    public static List<VodItem> search(String keyword, int page) throws Exception {
        ensureSessionReady();
        JSONObject obj = BackendApiClient.get().search(FilmApp.get(), keyword, page);
        return parseVodArray(obj.optJSONArray("items"));
    }

    public static List<String> getHotSearch() {
        List<String> out = new ArrayList<String>();
        try {
            JSONObject obj = BackendApiClient.get().getHotSearch(FilmApp.get());
            JSONArray arr = obj.optJSONArray("keywords");
            if (arr != null) {
                for (int i = 0; i < arr.length() && i < 12; i++) {
                    String kw = arr.optString(i, "");
                    if (!TextUtils.isEmpty(kw)) out.add(kw);
                }
            }
        } catch (Throwable ignored) {}
        return out;
    }

    public static VodDetail getVodDetail(int vodId, int audioType) throws Exception {
        ensureSessionReady();
        JSONObject obj = BackendApiClient.get().getVodDetail(FilmApp.get(), vodId, audioType);
        JSONObject r = obj.getJSONObject("detail");

        VodDetail d = new VodDetail();
        d.vodId = r.optInt("vodId", vodId);
        d.title = r.optString("title", "");
        d.pic = r.optString("pic", "");
        d.year = r.optString("year", "");
        d.score = r.optString("score", "");
        d.lang = r.optString("lang", "");
        d.director = r.optString("director", "");
        d.actor = r.optString("actor", "");
        d.blurb = r.optString("blurb", "");
        d.tag = r.optString("tag", "");
        d.audioType = r.optInt("audioType", audioType);

        JSONArray aopts = r.optJSONArray("audioOptions");
        if (aopts != null) {
            for (int i = 0; i < aopts.length(); i++) {
                JSONObject a = aopts.optJSONObject(i);
                if (a != null) {
                    d.audioOptions.add(new AudioOption(a.optInt("type", 1), a.optString("name", "Audio " + (i + 1))));
                }
            }
        }

        JSONArray eps = r.optJSONArray("episodes");
        if (eps != null) {
            for (int i = 0; i < eps.length(); i++) {
                JSONObject ep = eps.optJSONObject(i);
                if (ep == null) continue;
                int epIdx = ep.optInt("index", i);
                String st = ep.optString("streamType", "mp4");
                String opaqueRef = buildStreamRef(d.vodId, d.audioType, epIdx, st);
                String epPic = ep.optString("pic", "");
                if (TextUtils.isEmpty(epPic)) epPic = d.pic;
                d.episodes.add(new EpisodeItem(ep.optString("title", String.valueOf(i + 1)), opaqueRef, ep.optString("duration", ""), epPic));
            }
        }

        JSONArray sers = r.optJSONArray("seasons");
        if (sers != null) {
            for (int i = 0; i < sers.length(); i++) {
                JSONObject s = sers.optJSONObject(i);
                if (s != null) {
                    d.seasons.add(new SeasonItem(s.optInt("vodId"), s.optString("label", "Season"), s.optBoolean("current", false)));
                }
            }
        }
        return d;
    }

    public static String buildStreamRef(int vodId, int audioType, int epIndex, String streamType) {
        return "nflx://vod/" + vodId + "/" + audioType + "/" + epIndex + "/" + (TextUtils.isEmpty(streamType) ? "mp4" : streamType);
    }

    public static String proxyStreamUrl(String rawUrl) {
        return LocalRangeProxy.get().wrap(rawUrl);
    }

    private static List<VodItem> parseVodArray(JSONArray arr) {
        List<VodItem> list = new ArrayList<VodItem>();
        if (arr == null) return list;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            if (o.optBoolean("isTopic", false) && o.optInt("topicId", 0) > 0) {
                list.add(VodItem.topic(o.optInt("topicId"), o.optString("title", ""), o.optString("pic", "")));
            } else if (o.optInt("vodId", 0) > 0) {
                list.add(new VodItem(
                        o.optInt("vodId", 0),
                        o.optString("title", ""),
                        o.optString("pic", ""),
                        o.optString("year", ""),
                        o.optString("score", ""),
                        o.optString("lang", ""),
                        o.optString("serial", "")
                ));
            }
        }
        return list;
    }
}
