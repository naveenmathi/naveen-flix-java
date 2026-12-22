package com.custom.naveenflix;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Movie / series detail screen with season, audio-version, and episode selection for landscape TV.
 */
public class DetailActivity extends Activity {
    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private final ExecutorService trailerBg = Executors.newSingleThreadExecutor();
    private Runnable pendingTrailerStart = null;
    private android.content.BroadcastReceiver volumeReceiver = null;
    private int lastMusicVolume = -1;

    private void registerVolumeSync() {
        if (volumeReceiver != null) return;
        volumeReceiver = new android.content.BroadcastReceiver() {
            @Override
            public void onReceive(android.content.Context context, Intent intent) {
                syncMuteFromSystem();
            }
        };
        android.content.IntentFilter filter = new android.content.IntentFilter();
        filter.addAction("android.media.VOLUME_CHANGED_ACTION");
        filter.addAction("android.media.STREAM_MUTE_CHANGED_ACTION");
        try {
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                registerReceiver(volumeReceiver, filter, android.content.Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(volumeReceiver, filter);
            }
        } catch (Throwable ignored) {}
    }

    private void syncMuteFromSystem() {
        try {
            android.media.AudioManager am = (android.media.AudioManager) getSystemService(android.content.Context.AUDIO_SERVICE);
            if (am == null) return;
            int curVol = am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC);
            boolean sysMuted = curVol == 0;
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
                sysMuted = sysMuted || am.isStreamMute(android.media.AudioManager.STREAM_MUSIC);
            }
            if (lastMusicVolume < 0) {
                lastMusicVolume = curVol;
                if (sysMuted != trailerMuted && trailerWebView != null) {
                    setTrailerMuted(sysMuted);
                }
                return;
            }
            int prev = lastMusicVolume;
            lastMusicVolume = curVol;
            if (trailerWebView == null) return;
            if (sysMuted || curVol < prev) {
                if (!trailerMuted) setTrailerMuted(true);
            } else if (curVol > prev) {
                if (trailerMuted) setTrailerMuted(false);
            }
        } catch (Throwable ignored) {}
    }
    private int vodId;
    private int audioType = 0;
    private ImageView poster;
    private ProgressBar posterLoader;
    private TextView tvTitle, tvMeta, tvCast, tvDesc, btnBack;
    private LinearLayout seasonsRow, audioRow, episodesBox;
    private TextView btnPlay, btnRestart, btnExternal, btnTorrents, btnDownload;
    private ProgressBar progress;
    private FilmApi.VodDetail currentDetail;
    private int resumeEpIndex = 0;
    private long resumePosMs = 0L;
    private List<TorrentioApi.EpisodeMetadata> specialsList = null;
    private boolean isShowingSpecials = false;
    private TextView btnSpecialsPill = null;
    private HorizontalScrollView heroScroll;
    private LinearLayout heroRow;
    private FrameLayout outerRoot;
    private FrameLayout heroWrap;
    private View heroScrim;
    private View leftScrim;
    private android.webkit.WebView trailerWebView;
    private View trailerScrim;
    private TextView btnTrailerMute;
    private TextView btnTrailerPlayPause;
    private boolean trailerMuted = false;
    private boolean trailerPaused = false;
    private String activeTrailerKey = "";
    private FrameLayout posterFrameRef;
    private LinearLayout overviewTabBox;
    private LinearLayout episodesTabBox;
    private LinearLayout tabOverviewBtn;
    private LinearLayout tabEpisodesBtn;
    private int activeDetailTab = 0; // 0 = overview, 1 = episodes
    private int lastOrientation = 0;
    private View mainContentView;
    private ScrollView mainScrollView;
    private boolean trailerExpanded = false;
    private float touchDownY = 0f;
    private boolean touchSwipedTrailer = false;
    private final android.os.Handler heroHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private int heroIndex = 0;
    private int heroCount = 0;
    private int heroSlideW = 0;
    private final Runnable heroScrollTask = new Runnable() {
        @Override
        public void run() {
            if (isFinishing() || heroScroll == null || heroCount <= 1 || heroSlideW <= 0) return;
            heroIndex = (heroIndex + 1) % heroCount;
            heroScroll.smoothScrollTo(heroIndex * heroSlideW, 0);
            heroHandler.postDelayed(this, 3500L);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        UiHelper.applyBrowserOrientation(this);
        lastOrientation = getResources().getConfiguration().orientation;
        final boolean phone = UiHelper.isCompactPortrait(this);

        vodId = getIntent().getIntExtra("vod_id", 0);
        WatchHistoryDb.WatchEntry saved = WatchHistoryDb.get(this).getLatestForVod(vodId);
        if (saved != null && saved.audioType > 0) {
            audioType = saved.audioType;
        }
        String initialTitle = getIntent().getStringExtra("title");
        String initialPic = getIntent().getStringExtra("pic");
        final String initialBackdrop = getIntent().getStringExtra("backdrop");
        final String initialYear = getIntent().getStringExtra("year");
        final String initialScore = getIntent().getStringExtra("score");
        final String initialOverview = getIntent().getStringExtra("overview");
        final String initialImdbId = getIntent().getStringExtra("imdb_id");
        final boolean initialIsSeries = getIntent().getBooleanExtra("is_series", false);
        final String initialLang = getIntent().getStringExtra("lang");

        btnBack = UiHelper.createPillButton(this, "");
        PlayerIcons.setIconOnly(btnBack, PlayerIcons.BACK, 22, Color.WHITE);
        btnBack.setOnClickListener(v -> finish());

        float density = getResources().getDisplayMetrics().density;
        int screenHdp = Math.round(getResources().getDisplayMetrics().heightPixels / (density > 0 ? density : 1f));
        int posterHdp = phone ? 168 : Math.max(200, Math.min(340, screenHdp - 110));
        int posterWdp = Math.round(posterHdp * (240f / 340f));

        FrameLayout posterFrame = new FrameLayout(this);
        posterFrameRef = posterFrame;
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(UiHelper.dp(this, posterWdp), UiHelper.dp(this, posterHdp));
        if (!phone) {
            plp.setMargins(0, UiHelper.dp(this, 14), 0, 0);
        }
        posterFrame.setLayoutParams(plp);

        poster = new ImageView(this);
        poster.setScaleType(ImageView.ScaleType.CENTER_CROP);
        poster.setBackgroundColor(Color.parseColor("#14161A"));
        posterFrame.addView(poster, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        posterLoader = new ProgressBar(this, null, android.R.attr.progressBarStyleSmall);
        posterFrame.addView(posterLoader, new FrameLayout.LayoutParams(UiHelper.dp(this, 28), UiHelper.dp(this, 28), Gravity.CENTER));
        ImageLoader.load(poster, initialPic, UiHelper.dp(this, posterWdp), posterLoader);

        tvTitle = new TextView(this);
        tvTitle.setText(initialTitle != null ? initialTitle : "Loading...");
        tvTitle.setTextColor(Color.WHITE);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, phone ? 20 : 24);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvTitle.setShadowLayer(10f, 0f, 2f, Color.parseColor("#EE000000"));

        tvMeta = new TextView(this);
        tvMeta.setTextColor(Color.parseColor("#FF6B6B"));
        tvMeta.setTextSize(TypedValue.COMPLEX_UNIT_SP, phone ? 13 : 14);
        tvMeta.setShadowLayer(8f, 0f, 2f, Color.parseColor("#EE000000"));
        tvMeta.setPadding(0, UiHelper.dp(this, 6), 0, UiHelper.dp(this, 4));

        tvCast = new TextView(this);
        tvCast.setTextColor(Color.parseColor("#B8C8DC"));
        tvCast.setTextSize(TypedValue.COMPLEX_UNIT_SP, phone ? 12 : 13);
        tvCast.setShadowLayer(8f, 0f, 2f, Color.parseColor("#EE000000"));
        tvCast.setPadding(0, UiHelper.dp(this, 2), 0, UiHelper.dp(this, 8));

        tvDesc = new TextView(this);
        tvDesc.setTextColor(Color.parseColor("#E6EEF8"));
        tvDesc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tvDesc.setShadowLayer(8f, 0f, 2f, Color.parseColor("#EE000000"));
        tvDesc.setMaxLines(phone ? 6 : 4);
        tvDesc.setEllipsize(TextUtils.TruncateAt.END);
        tvDesc.setPadding(0, 0, 0, UiHelper.dp(this, 12));

        btnPlay = UiHelper.createPrimaryPlayButton(this, "\u25B6  Play Fullscreen");
        btnPlay.setOnClickListener(v -> playEpisode(resumeEpIndex, resumePosMs > 0 ? resumePosMs : -1L));

        btnRestart = UiHelper.createPillButton(this, "\u21BA  Start Over");
        LinearLayout.LayoutParams rslp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rslp.setMargins(UiHelper.dp(this, 8), 0, 0, 0);
        btnRestart.setLayoutParams(rslp);
        btnRestart.setVisibility(View.GONE);
        btnRestart.setOnClickListener(v -> playEpisode(resumeEpIndex, 0L));

        btnExternal = UiHelper.createPillButton(this, phone ? "External Player" : "Open in MX / External Player");
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        if (!phone) elp.setMargins(UiHelper.dp(this, 10), 0, 0, 0);
        btnExternal.setLayoutParams(elp);
        btnExternal.setOnClickListener(v -> openExternal(resumeEpIndex));

        btnTorrents = UiHelper.createPillButton(this, "Torrents / 4K*");
        PlayerIcons.setStartIcon(btnTorrents, PlayerIcons.MAGNET, 15, PlayerIcons.ICON_LIGHT_RED);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tlp.setMargins(UiHelper.dp(this, 10), 0, 0, 0);
        btnTorrents.setLayoutParams(tlp);
        btnTorrents.setOnClickListener(v -> showTorrentPicker());

        btnDownload = UiHelper.createPillButton(this, "Download");
        PlayerIcons.setStartIcon(btnDownload, PlayerIcons.DOWNLOAD, 15, PlayerIcons.ICON_LIGHT_RED);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        dlp.setMargins(UiHelper.dp(this, 10), 0, 0, 0);
        btnDownload.setLayoutParams(dlp);
        btnDownload.setOnClickListener(v -> showDownloadOptions());

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleSmall);
        progress.setPadding(UiHelper.dp(this, 12), 0, 0, 0);

        android.widget.HorizontalScrollView seasonsScroll = new android.widget.HorizontalScrollView(this);
        seasonsScroll.setHorizontalScrollBarEnabled(false);
        seasonsScroll.setPadding(0, UiHelper.dp(this, 12), 0, 0);
        seasonsRow = new LinearLayout(this);
        seasonsRow.setOrientation(LinearLayout.HORIZONTAL);
        seasonsScroll.addView(seasonsRow);

        android.widget.HorizontalScrollView audioScroll = new android.widget.HorizontalScrollView(this);
        audioScroll.setHorizontalScrollBarEnabled(false);
        audioScroll.setPadding(0, UiHelper.dp(this, 8), 0, 0);
        audioRow = new LinearLayout(this);
        audioRow.setOrientation(LinearLayout.HORIZONTAL);
        audioScroll.addView(audioRow);

        episodesBox = new LinearLayout(this);
        episodesBox.setOrientation(LinearLayout.VERTICAL);
        episodesBox.setPadding(0, UiHelper.dp(this, 12), 0, 0);

        outerRoot = new FrameLayout(this);
        outerRoot.setBackgroundColor(Color.parseColor("#0A0708"));

        int screenW = getResources().getDisplayMetrics().widthPixels;
        int screenH = getResources().getDisplayMetrics().heightPixels;
        int heroW = phone ? screenW : Math.round(screenW * 0.65f);
        int heroH = phone ? Math.max(UiHelper.dp(this, 220), screenH / 2) : Math.round(screenH * 0.65f);
        heroSlideW = heroW;

        heroWrap = new FrameLayout(this);
        heroScroll = new HorizontalScrollView(this);
        heroScroll.setHorizontalScrollBarEnabled(false);
        heroScroll.setFocusable(false);
        heroRow = new LinearLayout(this);
        heroRow.setOrientation(LinearLayout.HORIZONTAL);
        heroScroll.addView(heroRow, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, heroH));
        heroWrap.addView(heroScroll, new FrameLayout.LayoutParams(heroW, heroH));

        heroScrim = new View(this);
        GradientDrawable scrimGd = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.parseColor("#330A0708"), Color.parseColor("#990A0708"), Color.parseColor("#FF0A0708")}
        );
        heroScrim.setBackground(scrimGd);
        heroWrap.addView(heroScrim, new FrameLayout.LayoutParams(heroW, heroH));

        if (!phone) {
            leftScrim = new View(this);
            GradientDrawable leftGd = new GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT,
                    new int[]{Color.parseColor("#FF0A0708"), Color.parseColor("#B00A0708"), Color.parseColor("#000A0708")}
            );
            leftScrim.setBackground(leftGd);
            heroWrap.addView(leftScrim, new FrameLayout.LayoutParams(heroW, heroH));
        }

        outerRoot.addView(heroWrap, new FrameLayout.LayoutParams(heroW, heroH, phone ? (Gravity.TOP | Gravity.CENTER_HORIZONTAL) : (Gravity.TOP | Gravity.END)));

        if (!TextUtils.isEmpty(initialBackdrop) || !TextUtils.isEmpty(initialPic)) {
            List<String> initImgs = new ArrayList<String>();
            if (!TextUtils.isEmpty(initialBackdrop)) initImgs.add(initialBackdrop);
            if (!TextUtils.isEmpty(initialPic)) initImgs.add(initialPic);
            setHeroImages(initImgs, heroH);
        }

        if (phone) {
            ScrollView sv = new ScrollView(this);
            sv.setBackgroundColor(Color.TRANSPARENT);
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setPadding(UiHelper.dp(this, 16), UiHelper.dp(this, 14), UiHelper.dp(this, 16), UiHelper.dp(this, 24));

            LinearLayout topNav = new LinearLayout(this);
            topNav.setOrientation(LinearLayout.HORIZONTAL);
            topNav.setGravity(Gravity.CENTER_VERTICAL);
            topNav.addView(btnBack);
            topNav.addView(progress);
            col.addView(topNav);

            LinearLayout head = new LinearLayout(this);
            head.setOrientation(LinearLayout.HORIZONTAL);
            head.setPadding(0, UiHelper.dp(this, 12), 0, UiHelper.dp(this, 12));
            head.addView(posterFrame);
            LinearLayout metaCol = new LinearLayout(this);
            metaCol.setOrientation(LinearLayout.VERTICAL);
            metaCol.setPadding(UiHelper.dp(this, 14), 0, 0, 0);
            metaCol.addView(tvTitle);
            metaCol.addView(tvMeta);
            metaCol.addView(tvCast);
            head.addView(metaCol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            col.addView(head);

            col.addView(tvDesc);

            LinearLayout actionRow1 = new LinearLayout(this);
            actionRow1.setOrientation(LinearLayout.HORIZONTAL);
            actionRow1.setGravity(Gravity.CENTER_VERTICAL);
            actionRow1.addView(btnPlay);
            actionRow1.addView(btnRestart);
            col.addView(actionRow1);

            if (phone) {
                LinearLayout actionRow2 = new LinearLayout(this);
                actionRow2.setOrientation(LinearLayout.HORIZONTAL);
                actionRow2.setPadding(0, UiHelper.dp(this, 10), 0, 0);

                LinearLayout.LayoutParams lpExt = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                btnExternal.setLayoutParams(lpExt);
                btnExternal.setGravity(Gravity.CENTER);
                btnExternal.setText("↗ External");

                LinearLayout.LayoutParams lpTorr = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                lpTorr.setMargins(UiHelper.dp(this, 8), 0, 0, 0);
                btnTorrents.setLayoutParams(lpTorr);
                btnTorrents.setGravity(Gravity.CENTER);
                btnTorrents.setText("Torrents · 4K*");
                PlayerIcons.setStartIcon(btnTorrents, PlayerIcons.MAGNET, 15, PlayerIcons.ICON_LIGHT_RED);

                LinearLayout.LayoutParams lpDl = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                lpDl.setMargins(UiHelper.dp(this, 8), 0, 0, 0);
                btnDownload.setLayoutParams(lpDl);
                btnDownload.setGravity(Gravity.CENTER);
                btnDownload.setText("Download");
                PlayerIcons.setStartIcon(btnDownload, PlayerIcons.DOWNLOAD, 15, PlayerIcons.ICON_LIGHT_RED);

                actionRow2.addView(btnExternal);
                actionRow2.addView(btnTorrents);
                actionRow2.addView(btnDownload);
                col.addView(actionRow2);
            } else {
                HorizontalScrollView actionScroll2 = new HorizontalScrollView(this);
                actionScroll2.setHorizontalScrollBarEnabled(false);
                actionScroll2.setPadding(0, UiHelper.dp(this, 8), 0, 0);
                LinearLayout actionRow2 = new LinearLayout(this);
                actionRow2.setOrientation(LinearLayout.HORIZONTAL);
                actionRow2.addView(btnExternal);
                actionRow2.addView(btnTorrents);
                actionRow2.addView(btnDownload);
                actionScroll2.addView(actionRow2);
                col.addView(actionScroll2);
            }

            col.addView(seasonsScroll);
            col.addView(audioScroll);
            col.addView(episodesBox);
            sv.addView(col);
            mainContentView = sv;
            mainScrollView = sv;
            outerRoot.addView(sv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            setContentView(outerRoot);
        } else {
            // Netflix-style TV/Landscape Details Layout:
            // Top ~34% open for fullscreen trailer/backdrop; bottom ~66% dark translucent panel with Overview & Episodes tabs
            int screenHpx = getResources().getDisplayMetrics().heightPixels;
            int topSpacerH = Math.round(screenHpx * 0.23f);

            FrameLayout landWrap = new FrameLayout(this);
            landWrap.setBackgroundColor(Color.TRANSPARENT);

            // Top-left Back button
            FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.START);
            blp.setMargins(UiHelper.dp(this, 24), UiHelper.dp(this, 18), 0, 0);
            outerRoot.addView(btnBack, blp);

            ScrollView sv = new ScrollView(this);
            sv.setFillViewport(true);
            sv.setVerticalScrollBarEnabled(false);
            LinearLayout fullCol = new LinearLayout(this);
            fullCol.setOrientation(LinearLayout.VERTICAL);

            View topSpacer = new View(this);
            topSpacer.setFocusable(false);
            topSpacer.setMinimumHeight(topSpacerH);
            fullCol.addView(topSpacer, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

            LinearLayout bottomPanel = new LinearLayout(this);
            bottomPanel.setOrientation(LinearLayout.VERTICAL);
            bottomPanel.setBackground(new GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{Color.parseColor("#800A0708"), Color.parseColor("#800A0708"), Color.parseColor("#800A0708")}));
            bottomPanel.setPadding(UiHelper.dp(this, 28), UiHelper.dp(this, 12), UiHelper.dp(this, 28), UiHelper.dp(this, 14));

            // Title + Overview / Episodes Tabs Row
            LinearLayout titleTabRow = new LinearLayout(this);
            titleTabRow.setOrientation(LinearLayout.HORIZONTAL);
            titleTabRow.setGravity(Gravity.CENTER_VERTICAL);
            titleTabRow.setPadding(0, 0, 0, UiHelper.dp(this, 6));

            tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
            tvTitle.setSingleLine(true);
            tvTitle.setEllipsize(TextUtils.TruncateAt.END);
            titleTabRow.addView(tvTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            LinearLayout tabsStrip = new LinearLayout(this);
            tabsStrip.setOrientation(LinearLayout.HORIZONTAL);
            tabsStrip.setGravity(Gravity.CENTER_VERTICAL);
            tabOverviewBtn = createUnderlinedTab("Overview", true, v -> switchDetailTab(0));
            tabEpisodesBtn = createUnderlinedTab("Episodes", false, v -> switchDetailTab(1));
            LinearLayout.LayoutParams tlp2 = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tlp2.setMargins(UiHelper.dp(this, 20), 0, 0, 0);
            tabEpisodesBtn.setLayoutParams(tlp2);
            tabsStrip.addView(tabOverviewBtn);
            tabsStrip.addView(tabEpisodesBtn);
            titleTabRow.addView(tabsStrip, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            bottomPanel.addView(titleTabRow);

            // Overview Tab Box
            overviewTabBox = new LinearLayout(this);
            overviewTabBox.setOrientation(LinearLayout.VERTICAL);
            tvDesc.setMaxLines(2);
            tvDesc.setPadding(0, 0, 0, UiHelper.dp(this, 8));
            overviewTabBox.addView(tvMeta);
            overviewTabBox.addView(tvCast);
            overviewTabBox.addView(tvDesc);

            LinearLayout actionRow1 = new LinearLayout(this);
            actionRow1.setOrientation(LinearLayout.HORIZONTAL);
            actionRow1.setGravity(Gravity.CENTER_VERTICAL);
            actionRow1.addView(btnPlay);
            actionRow1.addView(btnRestart);
            actionRow1.addView(btnTorrents);
            actionRow1.addView(progress);
            overviewTabBox.addView(actionRow1);

            LinearLayout actionRow2 = new LinearLayout(this);
            actionRow2.setOrientation(LinearLayout.HORIZONTAL);
            actionRow2.setGravity(Gravity.CENTER_VERTICAL);
            actionRow2.setPadding(0, UiHelper.dp(this, 8), 0, 0);
            actionRow2.addView(btnExternal);
            actionRow2.addView(btnDownload);
            overviewTabBox.addView(actionRow2);
            overviewTabBox.addView(audioScroll);
            bottomPanel.addView(overviewTabBox);

            // Episodes Tab Box
            episodesTabBox = new LinearLayout(this);
            episodesTabBox.setOrientation(LinearLayout.VERTICAL);
            episodesTabBox.setVisibility(View.GONE);
            episodesTabBox.addView(seasonsScroll);
            episodesTabBox.addView(episodesBox);
            bottomPanel.addView(episodesTabBox);

            fullCol.addView(bottomPanel, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            sv.addView(fullCol);
            landWrap.addView(sv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            mainContentView = sv;
            mainScrollView = sv;
            outerRoot.addView(landWrap, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            setContentView(outerRoot);
        }

        final String passedTrailerKey = getIntent().getStringExtra("trailer_key");
        if (!TextUtils.isEmpty(passedTrailerKey)) {
            activeTrailerKey = passedTrailerKey;
            pendingTrailerStart = () -> {
                if (!isFinishing()) startBackgroundTrailer(passedTrailerKey);
            };
            heroHandler.postDelayed(pendingTrailerStart, 280L);
        }

        if (vodId > 0) {
            loadDetail(vodId, audioType);
        } else {
            btnPlay.requestFocus();
            StringBuilder initMeta = new StringBuilder();
            if (!TextUtils.isEmpty(initialYear)) initMeta.append(initialYear);
            if (!TextUtils.isEmpty(initialScore)) {
                if (initMeta.length() > 0) initMeta.append("  \u2022  ");
                initMeta.append("\u2605 ").append(initialScore);
            }
            if (!TextUtils.isEmpty(initialLang)) {
                if (initMeta.length() > 0) initMeta.append("  \u2022  ");
                initMeta.append(initialLang);
            }
            tvMeta.setText(initMeta.toString());
            if (!TextUtils.isEmpty(initialOverview)) {
                tvDesc.setText(initialOverview);
            }
            resolveTmdbAndLoad(initialTitle, initialYear, initialScore, initialOverview, initialPic, initialImdbId, initialIsSeries, initialLang);
        }
    }

    private void resolveTmdbAndLoad(final String title, final String year, final String score,
                                    final String overview, final String pic, final String imdbId,
                                    final boolean isSeries, final String lang) {
        progress.setVisibility(View.VISIBLE);
        if (!TextUtils.isEmpty(title)) {
            FilmApi.VodDetail initD = new FilmApi.VodDetail();
            initD.title = title;
            initD.year = year != null ? year : "";
            initD.pic = pic != null ? pic : "";
            fetchHeroImagesForDetail(initD);
        }
        bg.execute(() -> {
            FilmApi.VodItem cdnMatch = null;
            try {
                if (!TextUtils.isEmpty(title)) {
                    List<FilmApi.VodItem> results = FilmApi.search(title, 1);
                    String targetNorm = title.toLowerCase(java.util.Locale.US).replaceAll("[^a-z0-9]", "");
                    for (FilmApi.VodItem v : results) {
                        if (v == null || v.vodId <= 0 || TextUtils.isEmpty(v.title)) continue;
                        String candNorm = v.title.toLowerCase(java.util.Locale.US).replaceAll("[^a-z0-9]", "");
                        boolean titleMatch = candNorm.equals(targetNorm)
                                || candNorm.startsWith(targetNorm)
                                || targetNorm.startsWith(candNorm);
                        if (!titleMatch) continue;
                        if (!TextUtils.isEmpty(year) && !TextUtils.isEmpty(v.year) && year.equals(v.year)) {
                            cdnMatch = v;
                            break;
                        }
                        if (cdnMatch == null) {
                            cdnMatch = v;
                        }
                    }
                }
            } catch (Throwable ignored) {}

            final FilmApi.VodItem found = cdnMatch;
            runOnUiThread(() -> {
                if (isFinishing()) return;
                if (found != null) {
                    loadDetail(found.vodId, audioType);
                } else {
                    progress.setVisibility(View.GONE);
                    FilmApi.VodDetail fallback = new FilmApi.VodDetail();
                    fallback.vodId = 0;
                    fallback.title = !TextUtils.isEmpty(title) ? title : "Title";
                    fallback.year = year != null ? year : "";
                    fallback.score = score != null ? score : "";
                    fallback.blurb = overview != null ? overview : "";
                    fallback.pic = pic != null ? pic : "";
                    fallback.lang = lang != null ? lang : "";
                    currentDetail = fallback;
                    btnPlay.setText("Torrents / 4K*");
                    btnPlay.setOnClickListener(v -> {
                        TorrentPickerDialog dlg = new TorrentPickerDialog(
                                DetailActivity.this,
                                fallback.title,
                                fallback.year,
                                isSeries,
                                isSeries ? 1 : 0,
                                isSeries ? 1 : 0,
                                0,
                                (torr, streamUrl) -> {
                                    Intent pi = new Intent(DetailActivity.this, PlayerActivity.class);
                                    ArrayList<String> urls = new ArrayList<String>();
                                    urls.add(streamUrl);
                                    ArrayList<String> names = new ArrayList<String>();
                                    names.add(fallback.title);
                                    pi.putStringArrayListExtra("urls", urls);
                                    pi.putStringArrayListExtra("names", names);
                                    pi.putExtra("index", 0);
                                    pi.putExtra("vod_id", 0);
                                    pi.putExtra("title", fallback.title);
                                    pi.putExtra("pic", fallback.pic);
                                    pi.putExtra("year", fallback.year);
                                    pi.putExtra("is_torrent", true);
                                    pi.putExtra("torrent_hash", torr != null ? torr.infoHash : "");
                                    pi.putExtra("torrent_title", torr != null ? torr.releaseName : fallback.title);
                                    startActivity(pi);
                                });
                        dlg.show();
                    });
                }
            });
        });
    }

    private void loadDetail(final int id, final int aud) {
        if (id <= 0) {
            progress.setVisibility(View.GONE);
            return;
        }
        vodId = id;
        audioType = aud;
        progress.setVisibility(View.VISIBLE);
        bg.execute(() -> {
            try {
                final FilmApi.VodDetail d = FilmApi.getVodDetail(id, aud);
                runOnUiThread(() -> {
                    progress.setVisibility(View.GONE);
                    bindDetail(d);
                });
            } catch (final Throwable t) {
                runOnUiThread(() -> {
                    progress.setVisibility(View.GONE);
                    Toast.makeText(this, "Load error: " + t.getMessage(), Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void bindDetail(FilmApi.VodDetail d) {
        currentDetail = d;
        tvTitle.setText(d.title);
        if (!TextUtils.isEmpty(d.pic)) {
            ImageLoader.load(poster, d.pic, UiHelper.dp(this, 240), posterLoader);
        }
        StringBuilder meta = new StringBuilder();
        if (!TextUtils.isEmpty(d.year)) meta.append(d.year);
        if (!TextUtils.isEmpty(d.score)) {
            if (meta.length() > 0) meta.append("  \u2022  ");
            meta.append("\u2605 ").append(d.score);
        }
        if (!TextUtils.isEmpty(d.lang)) {
            if (meta.length() > 0) meta.append("  \u2022  ");
            meta.append(d.lang);
        }
        if (!TextUtils.isEmpty(d.tag)) {
            if (meta.length() > 0) meta.append("  \u2022  ");
            meta.append(d.tag);
        }
        tvMeta.setText(meta.toString());

        StringBuilder cast = new StringBuilder();
        if (!TextUtils.isEmpty(d.director)) cast.append("Director: ").append(d.director);
        if (!TextUtils.isEmpty(d.actor)) {
            if (cast.length() > 0) cast.append("   |   ");
            cast.append("Cast: ").append(d.actor);
        }
        tvCast.setText(cast.toString());
        tvDesc.setText(d.blurb);

        isShowingSpecials = false;
        specialsList = null;
        btnSpecialsPill = null;
        seasonsRow.removeAllViews();
        if (d.seasons.size() > 1) {
            for (final FilmApi.SeasonItem s : d.seasons) {
                final boolean isSel = (s.vodId == d.vodId && !isShowingSpecials);
                LinearLayout btn = createUnderlinedTab(s.label, isSel, v -> {
                    isShowingSpecials = false;
                    for (int k = 0; k < seasonsRow.getChildCount(); k++) {
                        setUnderlinedTabSelected(seasonsRow.getChildAt(k), false);
                    }
                    setUnderlinedTabSelected(v, true);
                    if (s.vodId != d.vodId) {
                        episodesBox.removeAllViews();
                        showSeasonLoadingPlaceholders();
                        loadDetail(s.vodId, 0);
                    } else {
                        refreshResumeState();
                        focusFirstEpisodeCard();
                    }
                });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                lp.setMargins(0, 0, UiHelper.dp(this, 18), 0);
                btn.setLayoutParams(lp);
                seasonsRow.addView(btn);
            }
        }
        if (tabEpisodesBtn != null) {
            boolean hasEps = d.episodes != null && d.episodes.size() > 1;
            tabEpisodesBtn.setVisibility(hasEps ? View.VISIBLE : View.GONE);
            switchDetailTab(hasEps ? 1 : 0);
        }

        audioRow.removeAllViews();
        if (d.audioOptions.size() > 1) {
            for (final FilmApi.AudioOption a : d.audioOptions) {
                TextView btn = UiHelper.createPillButton(this, "Source: " + a.name);
                btn.setSelected(a.type == d.audioType);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                lp.setMargins(0, 0, UiHelper.dp(this, 8), 0);
                btn.setLayoutParams(lp);
                btn.setOnClickListener(v -> loadDetail(vodId, a.type));
                audioRow.addView(btn);
            }
        }

        refreshResumeState();
        if (heroRow != null && heroRow.getChildCount() == 0 && !TextUtils.isEmpty(d.pic)) {
            final boolean isPhone = !UiHelper.isTv(this);
            final int sH = getResources().getDisplayMetrics().heightPixels;
            final int hH = isPhone ? Math.max(UiHelper.dp(this, 220), sH / 2) : Math.round(sH * 0.65f);
            setHeroImages(java.util.Collections.singletonList(d.pic), hH);
        }
        if (d.episodes != null && d.episodes.size() > 1) {
            focusFirstEpisodeCard();
        } else {
            btnPlay.requestFocus();
        }
        fetchAndApplyEpisodeMetadata(d);
        fetchHeroImagesForDetail(d);
    }

    private void showSeasonLoadingPlaceholders() {
        if (episodesBox == null) return;
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, UiHelper.dp(this, 8), 0, UiHelper.dp(this, 8));
        boolean isTv = UiHelper.isTv(this);
        int cardW = UiHelper.dp(this, isTv ? 185 : 162);
        int thumbH = UiHelper.dp(this, isTv ? 96 : 82);
        for (int i = 0; i < 4; i++) {
            FrameLayout placeholder = new FrameLayout(this);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(Color.parseColor("#181A20"));
            bg.setCornerRadius(UiHelper.dp(this, 6));
            placeholder.setBackground(bg);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(cardW, thumbH);
            lp.setMargins(0, 0, UiHelper.dp(this, 10), 0);
            placeholder.setLayoutParams(lp);
            ProgressBar pb = new ProgressBar(this, null, android.R.attr.progressBarStyleSmall);
            placeholder.addView(pb, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
            row.addView(placeholder);
        }
        episodesBox.addView(row);
    }

    private void focusFirstEpisodeCard() {
        if (episodesBox == null) return;
        Runnable apply = () -> {
            if (isFinishing() || activeDetailTab != 1) return;
            View first = findFirstFocusableIn(episodesBox);
            if (first != null) {
                first.requestFocus();
                GradientDrawable fg = new GradientDrawable();
                fg.setColor(Color.parseColor("#1AFFFFFF"));
                fg.setCornerRadius(UiHelper.dp(this, 6));
                fg.setStroke(UiHelper.dp(this, 2), Color.WHITE);
                first.setBackground(fg);
            } else if (btnPlay != null && btnPlay.getVisibility() == View.VISIBLE) {
                btnPlay.requestFocus();
            }
        };
        episodesBox.post(apply);
        episodesBox.postDelayed(apply, 120L);
    }

    private static View findFirstFocusableIn(View v) {
        if (v == null || v.getVisibility() != View.VISIBLE) return null;
        if (v.isFocusable() && v.isClickable()) return v;
        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) {
                View found = findFirstFocusableIn(vg.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    private void setHeroImages(List<String> urls, int heroH) {
        if (heroRow == null || urls == null || urls.isEmpty()) return;
        if (posterFrameRef != null && !UiHelper.isCompactPortrait(this)) posterFrameRef.setVisibility(View.GONE);
        heroHandler.removeCallbacks(heroScrollTask);
        heroRow.removeAllViews();
        heroIndex = 0;
        heroCount = urls.size();
        for (String u : urls) {
            final ImageView img = new ImageView(this);
            img.setScaleType(ImageView.ScaleType.MATRIX);
            img.setLayoutParams(new LinearLayout.LayoutParams(heroSlideW, heroH));
            img.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, orr, ob) -> applyTopBiasCrop(img));
            ImageLoader.load(img, u, heroSlideW);
            img.postDelayed(() -> applyTopBiasCrop(img), 250L);
            img.postDelayed(() -> applyTopBiasCrop(img), 900L);
            heroRow.addView(img);
        }
        if (heroCount > 1) {
            heroHandler.postDelayed(heroScrollTask, 3500L);
        }
    }

    private static void applyTopBiasCrop(ImageView img) {
        android.graphics.drawable.Drawable d = img.getDrawable();
        if (d == null) return;
        int vw = img.getWidth();
        int vh = img.getHeight();
        int dw = d.getIntrinsicWidth();
        int dh = d.getIntrinsicHeight();
        if (vw <= 0 || vh <= 0 || dw <= 0 || dh <= 0) return;

        float scale = Math.max((float) vw / (float) dw, (float) vh / (float) dh);
        float dx = (vw - dw * scale) * 0.5f;
        // Bias toward top (12% instead of 50%) so faces/heads stay visible on wide TV screens
        float dy = Math.min(0f, (vh - dh * scale) * 0.12f);
        android.graphics.Matrix m = new android.graphics.Matrix();
        m.setScale(scale, scale);
        m.postTranslate(dx, dy);
        img.setImageMatrix(m);
    }

    private void fetchHeroImagesForDetail(final FilmApi.VodDetail d) {
        if (d == null) return;
        final boolean phone = !UiHelper.isTv(this);
        final int screenH = getResources().getDisplayMetrics().heightPixels;
        final int heroH = phone ? Math.max(UiHelper.dp(this, 220), screenH / 2) : Math.round(screenH * 0.65f);
        trailerBg.execute(() -> {
            final List<String> tmdbImgs = new ArrayList<String>();
            String trailerKeyTmp = "";
            try {
                if (isFinishing()) return;
                int tmdbIdHint = getIntent().getIntExtra("tmdb_id", 0);
                boolean isSeriesHint = getIntent().getBooleanExtra("is_series", false)
                        || (d.episodes != null && d.episodes.size() > 1)
                        || (d.title != null && d.title.toLowerCase(java.util.Locale.US).contains("season"));
                String mediaHint = isSeriesHint ? "tv" : "";
                org.json.JSONObject res = BackendApiClient.get().getTitleImages(DetailActivity.this, d.title, d.year, mediaHint, tmdbIdHint);
                if (isFinishing()) return;
                trailerKeyTmp = res.optString("trailerKey", "");
                if (TextUtils.isEmpty(trailerKeyTmp) && TextUtils.isEmpty(activeTrailerKey)) {
                    trailerKeyTmp = BackendApiClient.get().resolveYouTubeTrailerFallback(DetailActivity.this, d.title, d.year, mediaHint, tmdbIdHint);
                }
                org.json.JSONArray arr = res.optJSONArray("images");
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        String u = arr.optString(i, "");
                        if (!TextUtils.isEmpty(u) && !tmdbImgs.contains(u)) {
                            tmdbImgs.add(u);
                        }
                    }
                }
            } catch (Throwable ignored) {}
            final String trailerKey = trailerKeyTmp;

            final List<String> imgs = new ArrayList<String>(tmdbImgs);
            if (imgs.isEmpty() && !TextUtils.isEmpty(d.pic)) {
                imgs.add(d.pic);
            }
            if (imgs.size() < 4 && d.episodes != null) {
                for (FilmApi.EpisodeItem ep : d.episodes) {
                    if (!TextUtils.isEmpty(ep.pic) && !imgs.contains(ep.pic)) {
                        imgs.add(ep.pic);
                        if (imgs.size() >= 5) break;
                    }
                }
            }
            runOnUiThread(() -> {
                if (isFinishing()) return;
                if (!imgs.isEmpty()) setHeroImages(imgs, heroH);
                if (!TextUtils.isEmpty(trailerKey) && !trailerKey.equals(activeTrailerKey)) startBackgroundTrailer(trailerKey);
            });
        });
    }

    private void fetchAndApplyEpisodeMetadata(final FilmApi.VodDetail d) {
        if (d == null || d.episodes.isEmpty()) return;
        int sNum = 1;
        if (d.seasons != null && !d.seasons.isEmpty()) {
            for (int k = 0; k < d.seasons.size(); k++) {
                FilmApi.SeasonItem s = d.seasons.get(k);
                if (s.vodId == d.vodId) {
                    String digits = s.label.replaceAll("[^0-9]", "");
                    sNum = !digits.isEmpty() ? Integer.parseInt(digits) : (k + 1);
                    break;
                }
            }
        }
        final int targetSeason = sNum;
        final boolean isSeries = d.episodes.size() > 1 || (d.seasons != null && !d.seasons.isEmpty());
        if (!isSeries) return;

        TorrentioApi.resolveImdbId(d.title, d.year, true, new TorrentioApi.Callback<String>() {
            @Override
            public void onSuccess(String imdbId) {
                if (isFinishing() || currentDetail != d) return;

                // 1. Fetch current season episode metadata (Dalek, thumbnail stills)
                TorrentioApi.fetchEpisodeMetadata(imdbId, targetSeason, new TorrentioApi.Callback<java.util.Map<Integer, TorrentioApi.EpisodeMetadata>>() {
                    @Override
                    public void onSuccess(java.util.Map<Integer, TorrentioApi.EpisodeMetadata> epMap) {
                        if (isFinishing() || currentDetail != d || epMap == null || epMap.isEmpty()) return;
                        boolean updated = false;
                        for (int i = 0; i < d.episodes.size(); i++) {
                            int epNum = i + 1;
                            TorrentioApi.EpisodeMetadata meta = epMap.get(epNum);
                            if (meta != null) {
                                FilmApi.EpisodeItem ep = d.episodes.get(i);
                                if (!TextUtils.isEmpty(meta.title)) {
                                    ep.title = meta.title;
                                    updated = true;
                                }
                                if (!TextUtils.isEmpty(meta.thumbnail)) {
                                    ep.pic = meta.thumbnail;
                                    updated = true;
                                }
                                if (!TextUtils.isEmpty(meta.overview)) {
                                    ep.overview = meta.overview;
                                    updated = true;
                                }
                                if (!TextUtils.isEmpty(meta.released)) {
                                    ep.released = meta.released;
                                    updated = true;
                                }
                            }
                        }
                        if (updated) {
                            runOnUiThread(DetailActivity.this::refreshResumeState);
                        }
                    }

                    @Override
                    public void onError(Exception error) {}
                });

                // 2. Fetch Season 0 (Specials) and add Specials tab if available
                TorrentioApi.fetchSpecials(imdbId, new TorrentioApi.Callback<List<TorrentioApi.EpisodeMetadata>>() {
                    @Override
                    public void onSuccess(List<TorrentioApi.EpisodeMetadata> specials) {
                        if (isFinishing() || currentDetail != d || specials == null || specials.isEmpty()) return;
                        specialsList = specials;
                        addSpecialsButtonToSeasonsRow(d, specials);
                    }

                    @Override
                    public void onError(Exception error) {}
                });
            }

            @Override
            public void onError(Exception error) {}
        });
    }

    private void addSpecialsButtonToSeasonsRow(final FilmApi.VodDetail d, final List<TorrentioApi.EpisodeMetadata> specials) {
        if (seasonsRow == null || specials == null || specials.isEmpty()) return;
        if (btnSpecialsPill != null && btnSpecialsPill.getParent() == seasonsRow) {
            return;
        }
        btnSpecialsPill = UiHelper.createPillButton(this, "★ Specials (" + specials.size() + ")");
        btnSpecialsPill.setSelected(isShowingSpecials);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, UiHelper.dp(this, 8), 0);
        btnSpecialsPill.setLayoutParams(lp);
        btnSpecialsPill.setOnClickListener(v -> {
            isShowingSpecials = true;
            for (int k = 0; k < seasonsRow.getChildCount(); k++) {
                seasonsRow.getChildAt(k).setSelected(false);
            }
            btnSpecialsPill.setSelected(true);
            renderSpecialsGrid(d, specials);
        });
        seasonsRow.addView(btnSpecialsPill, 0);
    }

    private void renderSpecialsGrid(final FilmApi.VodDetail d, final List<TorrentioApi.EpisodeMetadata> specials) {
        if (episodesBox == null || specials == null || specials.isEmpty()) return;
        episodesBox.removeAllViews();

        TextView epHead = new TextView(this);
        epHead.setText("★ Franchise Specials (" + specials.size() + " episodes)");
        epHead.setTextColor(Color.parseColor("#E50914"));
        epHead.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        epHead.setTypeface(Typeface.DEFAULT_BOLD);
        epHead.setPadding(0, 0, 0, UiHelper.dp(this, 10));
        episodesBox.addView(epHead);

        boolean isTv = UiHelper.isTv(this);
        for (int i = 0; i < specials.size(); i++) {
            final TorrentioApi.EpisodeMetadata sp = specials.get(i);

            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setFocusable(true);
            card.setClickable(true);
            card.setPadding(UiHelper.dp(this, 8), UiHelper.dp(this, 8), UiHelper.dp(this, 8), UiHelper.dp(this, 8));

            final GradientDrawable cardBg = new GradientDrawable();
            cardBg.setColor(Color.parseColor("#120E10"));
            cardBg.setCornerRadius(UiHelper.dp(this, 8));
            cardBg.setStroke(UiHelper.dp(this, 1), Color.parseColor("#221619"));
            card.setBackground(cardBg);

            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.setMargins(0, 0, 0, UiHelper.dp(this, 10));
            card.setLayoutParams(clp);

            // Left: 16:9 Thumbnail
            int thumbW = isTv ? UiHelper.dp(this, 150) : UiHelper.dp(this, 126);
            int thumbH = isTv ? UiHelper.dp(this, 84) : UiHelper.dp(this, 71);
            FrameLayout thumbFrame = new FrameLayout(this);
            thumbFrame.setLayoutParams(new LinearLayout.LayoutParams(thumbW, thumbH));

            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            thumbFrame.addView(iv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            if (!TextUtils.isEmpty(sp.thumbnail)) {
                ImageLoader.load(iv, sp.thumbnail, UiHelper.dp(this, 260));
            } else {
                iv.setBackgroundColor(Color.parseColor("#1E2B40"));
            }

            // Small white play icon at bottom-left corner
            TextView tvPlayIcon = new TextView(this);
            tvPlayIcon.setText("▶");
            tvPlayIcon.setTextColor(Color.WHITE);
            tvPlayIcon.setTextSize(10f);
            tvPlayIcon.setGravity(Gravity.CENTER);
            tvPlayIcon.setPadding(UiHelper.dp(this, 5), UiHelper.dp(this, 2), UiHelper.dp(this, 5), UiHelper.dp(this, 2));
            GradientDrawable pbg = new GradientDrawable();
            pbg.setColor(Color.parseColor("#99000000"));
            pbg.setCornerRadius(UiHelper.dp(this, 4));
            tvPlayIcon.setBackground(pbg);
            FrameLayout.LayoutParams pilp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.START);
            pilp.setMargins(UiHelper.dp(this, 5), 0, 0, UiHelper.dp(this, 5));
            thumbFrame.addView(tvPlayIcon, pilp);

            card.addView(thumbFrame);

            // Right: Info Column
            LinearLayout infoCol = new LinearLayout(this);
            infoCol.setOrientation(LinearLayout.VERTICAL);
            infoCol.setPadding(UiHelper.dp(this, 12), 0, 0, 0);
            LinearLayout.LayoutParams iclp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            infoCol.setLayoutParams(iclp);

            // Line 1: Title
            TextView tvTitle = new TextView(this);
            tvTitle.setText(sp.title);
            tvTitle.setTextColor(Color.WHITE);
            tvTitle.setTextSize(14f);
            tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
            tvTitle.setMaxLines(2);
            tvTitle.setEllipsize(TextUtils.TruncateAt.END);
            infoCol.addView(tvTitle);

            // Line 2: Subtitle metadata
            TextView tvMetaLine = new TextView(this);
            String relDate = sp.released;
            if (!TextUtils.isEmpty(relDate) && relDate.length() >= 10 && relDate.contains("-")) {
                relDate = relDate.substring(0, 10);
            }
            String spMeta = "Special E" + sp.episode + (!TextUtils.isEmpty(relDate) ? (" • " + relDate) : "");
            tvMetaLine.setText(spMeta);
            tvMetaLine.setTextColor(Color.parseColor("#8E8E93"));
            tvMetaLine.setTextSize(12f);
            tvMetaLine.setPadding(0, UiHelper.dp(this, 3), 0, UiHelper.dp(this, 3));
            infoCol.addView(tvMetaLine);

            // Line 3: Overview / Synopsis
            if (!TextUtils.isEmpty(sp.overview)) {
                TextView tvPlot = new TextView(this);
                tvPlot.setText(sp.overview);
                tvPlot.setTextColor(Color.parseColor("#8E8E93"));
                tvPlot.setTextSize(11f);
                tvPlot.setMaxLines(3);
                tvPlot.setEllipsize(TextUtils.TruncateAt.END);
                infoCol.addView(tvPlot);
            }

            card.addView(infoCol);

            card.setOnFocusChangeListener((v, hasFocus) -> {
                if (hasFocus) {
                    GradientDrawable fg = new GradientDrawable();
                    fg.setColor(Color.parseColor("#261719"));
                    fg.setCornerRadius(UiHelper.dp(this, 8));
                    fg.setStroke(UiHelper.dp(this, 2), Color.parseColor("#E50914"));
                    card.setBackground(fg);
                    card.setScaleX(1.02f);
                    card.setScaleY(1.02f);
                } else {
                    card.setBackground(cardBg);
                    card.setScaleX(1.0f);
                    card.setScaleY(1.0f);
                }
            });

            card.setOnClickListener(v -> showSpecialEpisodeActionDialog(d, sp));
            episodesBox.addView(card);
        }
    }

    private void showSpecialEpisodeActionDialog(final FilmApi.VodDetail d, final TorrentioApi.EpisodeMetadata sp) {
        final Dialog dlg = new Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        Window w = dlg.getWindow();
        if (w != null) w.setBackgroundDrawableResource(android.R.color.transparent);
        dlg.setCanceledOnTouchOutside(true);

        FrameLayout fl = new FrameLayout(this);
        fl.setBackgroundColor(Color.parseColor("#CC080B14"));

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(UiHelper.dp(this, 24), UiHelper.dp(this, 20), UiHelper.dp(this, 24), UiHelper.dp(this, 20));

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#101422"));
        bg.setCornerRadius(UiHelper.dp(this, 14));
        bg.setStroke(UiHelper.dp(this, 1), Color.parseColor("#26324D"));
        box.setBackground(bg);

        LinearLayout headerRow = new LinearLayout(this);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        headerRow.setPadding(0, 0, 0, UiHelper.dp(this, 16));

        TextView tvTitle = new TextView(this);
        tvTitle.setText(d.title + "\nSpecial " + sp.episode + " - " + sp.title);
        PlayerIcons.setStartIcon(tvTitle, PlayerIcons.FILM, 18, PlayerIcons.ICON_LIGHT_RED);
        tvTitle.setTextColor(Color.WHITE);
        tvTitle.setTextSize(16f);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        headerRow.addView(tvTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView btnCloseHeader = UiHelper.createPillButton(this, "");
        PlayerIcons.setIconOnly(btnCloseHeader, PlayerIcons.CLOSE, 15, Color.WHITE);
        btnCloseHeader.setPadding(UiHelper.dp(this, 12), UiHelper.dp(this, 6), UiHelper.dp(this, 12), UiHelper.dp(this, 6));
        btnCloseHeader.setOnClickListener(v -> dlg.dismiss());
        headerRow.addView(btnCloseHeader);
        box.addView(headerRow);

        TextView btnTorr = UiHelper.createPillButton(this, "Stream via Torrent (4K* / 1080p)");
        PlayerIcons.setStartIcon(btnTorr, PlayerIcons.MAGNET, 16, PlayerIcons.ICON_LIGHT_RED);
        btnTorr.setPadding(UiHelper.dp(this, 14), UiHelper.dp(this, 13), UiHelper.dp(this, 14), UiHelper.dp(this, 13));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.setMargins(0, 0, 0, UiHelper.dp(this, 6));
        btnTorr.setLayoutParams(tlp);
        btnTorr.setOnClickListener(v -> {
            dlg.dismiss();
            openSpecialTorrentPicker(d, sp);
        });
        box.addView(btnTorr);

        TextView btnDl = UiHelper.createPillButton(this, "Download Special (Torrent)");
        PlayerIcons.setStartIcon(btnDl, PlayerIcons.DOWNLOAD, 16, PlayerIcons.ICON_LIGHT_RED);
        btnDl.setPadding(UiHelper.dp(this, 14), UiHelper.dp(this, 13), UiHelper.dp(this, 14), UiHelper.dp(this, 13));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.setMargins(0, 0, 0, UiHelper.dp(this, 6));
        btnDl.setLayoutParams(dlp);
        btnDl.setOnClickListener(v -> {
            dlg.dismiss();
            openSpecialTorrentPicker(d, sp);
        });
        box.addView(btnDl);

        TextView btnCancel = UiHelper.createPillButton(this, "Cancel");
        PlayerIcons.setStartIcon(btnCancel, PlayerIcons.CLOSE, 14, PlayerIcons.ICON_LIGHT_RED);
        btnCancel.setPadding(UiHelper.dp(this, 14), UiHelper.dp(this, 12), UiHelper.dp(this, 14), UiHelper.dp(this, 12));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.setMargins(0, UiHelper.dp(this, 4), 0, 0);
        btnCancel.setLayoutParams(clp);
        btnCancel.setOnClickListener(v -> dlg.dismiss());
        box.addView(btnCancel);

        fl.setOnClickListener(v -> dlg.dismiss());
        box.setOnClickListener(v -> {});

        int maxW = getResources().getDisplayMetrics().widthPixels - UiHelper.dp(this, 32);
        int dlgW = Math.min(maxW, UiHelper.dp(this, 420));
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(dlgW, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        fl.addView(box, blp);
        dlg.setContentView(fl);
        dlg.show();
        UiHelper.wireTvDialog(dlg, fl, box);
        btnTorr.requestFocus();
    }

    private void openSpecialTorrentPicker(final FilmApi.VodDetail d, final TorrentioApi.EpisodeMetadata sp) {
        TorrentPickerDialog dlg = new TorrentPickerDialog(
                this,
                d.title,
                d.year,
                true,
                0, // Season 0 = Specials!
                sp.episode,
                120,
                sp.title,
                (item, streamUrl) -> {
                    Intent it = new Intent(DetailActivity.this, PlayerActivity.class);
                    it.putExtra("vod_id", d.vodId);
                    it.putExtra("title", d.title);
                    it.putExtra("year", d.year);
                    it.putExtra("is_series", true);
                    it.putExtra("season_num", 0);
                    it.putExtra("episode_num", sp.episode);
                    it.putExtra("index", 0);
                    it.putExtra("ep_title", sp.title);
                    it.putExtra("desc", !TextUtils.isEmpty(sp.overview) ? sp.overview : d.blurb);

                    ArrayList<String> uList = new ArrayList<>();
                    ArrayList<String> nList = new ArrayList<>();
                    ArrayList<String> tList = new ArrayList<>();
                    ArrayList<String> pList = new ArrayList<>();
                    ArrayList<String> oList = new ArrayList<>();

                    if (specialsList != null && !specialsList.isEmpty()) {
                        int chosenIdx = 0;
                        for (int sIdx = 0; sIdx < specialsList.size(); sIdx++) {
                            TorrentioApi.EpisodeMetadata s = specialsList.get(sIdx);
                            if (s.episode == sp.episode) chosenIdx = sIdx;
                            uList.add(s.episode == sp.episode ? streamUrl : "");
                            nList.add(d.title + " · Special " + s.episode + " - " + s.title);
                            tList.add("Special " + s.episode + " - " + s.title);
                            pList.add(!TextUtils.isEmpty(s.thumbnail) ? s.thumbnail : d.pic);
                            oList.add(s.overview != null ? s.overview : "");
                        }
                        it.putExtra("index", chosenIdx);
                    } else {
                        uList.add(streamUrl);
                        nList.add(d.title + " · Special " + sp.episode + " - " + sp.title);
                        tList.add("Special " + sp.episode + " - " + sp.title);
                        pList.add(!TextUtils.isEmpty(sp.thumbnail) ? sp.thumbnail : d.pic);
                        oList.add(sp.overview != null ? sp.overview : "");
                        it.putExtra("index", 0);
                    }

                    it.putStringArrayListExtra("urls", uList);
                    it.putStringArrayListExtra("names", nList);
                    it.putStringArrayListExtra("ep_titles", tList);
                    it.putStringArrayListExtra("ep_pics", pList);
                    it.putStringArrayListExtra("ep_overviews", oList);

                    it.putExtra("is_torrent", true);
                    it.putExtra("torrent_item", item);
                    startActivity(it);
                }
        );
        dlg.show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!BackendApiClient.get().isApproved(this)) {
            Intent i = new Intent(this, AuthActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            startActivity(i);
            finish();
            return;
        }
        BackendApiClient.get().verifyApprovalAsync(this, null);
        registerVolumeSync();
        syncMuteFromSystem();
        if (trailerWebView != null && !TextUtils.isEmpty(activeTrailerKey)) {
            try {
                trailerWebView.onResume();
                if (!trailerPaused) {
                    sendTrailerCommand("playVideo");
                }
            } catch (Throwable ignored) {}
        }
        if (currentDetail != null) {
            refreshResumeState();
            if (currentDetail.episodes != null && currentDetail.episodes.size() > 1) {
                if (getCurrentFocus() == null || getCurrentFocus() == btnBack) {
                    focusFirstEpisodeCard();
                }
            } else if (getCurrentFocus() == null) {
                btnPlay.requestFocus();
            }
        }
    }

    private static String formatReleaseDate(String raw) {
        if (TextUtils.isEmpty(raw)) return "";
        String datePart = raw.trim();
        if (datePart.length() >= 10) {
            datePart = datePart.substring(0, 10);
        }
        try {
            java.text.SimpleDateFormat inFmt = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US);
            java.util.Date dt = inFmt.parse(datePart);
            if (dt != null) {
                return new java.text.SimpleDateFormat("dd MMM yyyy", java.util.Locale.US).format(dt);
            }
        } catch (Throwable ignored) {}
        return datePart;
    }

    public static String formatEpisodeName(int season, int episode, String title) {
        if (TextUtils.isEmpty(title) || title.trim().matches("^\\d+$") || title.trim().equalsIgnoreCase("Episode " + episode) || title.trim().equalsIgnoreCase("Ep " + episode)) {
            return (season == 0 ? "Special " : "Episode ") + episode;
        }
        String clean = title.trim();
        if (clean.matches("(?i)^(?:s0*\\d+[:\\s._-]*)?e(?:p|pisode)?0*" + episode + "[:\\s._-]+.*")) {
            return clean;
        }
        return (season == 0 ? "Special " : "Episode ") + episode + " · " + clean;
    }

    private int getCurrentSeasonNum() {
        if (currentDetail != null && currentDetail.seasons != null) {
            for (int k = 0; k < currentDetail.seasons.size(); k++) {
                FilmApi.SeasonItem s = currentDetail.seasons.get(k);
                if (s.vodId == currentDetail.vodId) {
                    String digits = s.label.replaceAll("[^0-9]", "");
                    return !digits.isEmpty() ? Integer.parseInt(digits) : (k + 1);
                }
            }
        }
        return 1;
    }

    private void refreshResumeState() {
        if (currentDetail == null) return;
        WatchHistoryDb db = WatchHistoryDb.get(this);
        WatchHistoryDb.WatchEntry saved = db.getLatestForVod(currentDetail.vodId);
        int epCount = currentDetail.episodes.size();
        resumeEpIndex = 0;
        resumePosMs = 0L;
        if (saved != null && epCount > 0) {
            resumeEpIndex = Math.max(0, Math.min(epCount - 1, saved.epIndex));
            resumePosMs = db.getEpisodePosition(currentDetail.vodId, resumeEpIndex);
        }
        int curSeason = getCurrentSeasonNum();
        boolean isPhone = UiHelper.isCompactPortrait(this);
        if (resumePosMs >= 3000L) {
            String epTitleStr = currentDetail.episodes.get(resumeEpIndex).title;
            String cleanName = formatEpisodeName(curSeason, resumeEpIndex + 1, epTitleStr);
            String epPart = epCount > 1 ? (" " + cleanName) : "";
            btnPlay.setText("\u25B6  Resume" + epPart + " (" + WatchHistoryDb.formatDuration(resumePosMs) + ")");
            btnRestart.setVisibility(View.VISIBLE);
            btnRestart.setText("\u21BA Restart");
            if (isPhone) {
                btnPlay.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rlp.setMargins(UiHelper.dp(this, 8), 0, 0, 0);
                btnRestart.setLayoutParams(rlp);
            }
        } else if (saved != null && epCount > 1 && resumeEpIndex > 0) {
            String epTitleStr = currentDetail.episodes.get(resumeEpIndex).title;
            String cleanName = formatEpisodeName(curSeason, resumeEpIndex + 1, epTitleStr);
            btnPlay.setText("\u25B6  Play " + cleanName);
            btnRestart.setVisibility(View.GONE);
            if (isPhone) {
                btnPlay.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
        } else {
            btnPlay.setText("\u25B6  Play Fullscreen");
            btnRestart.setVisibility(View.GONE);
            if (isPhone) {
                btnPlay.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
        }

        if (isShowingSpecials && specialsList != null && !specialsList.isEmpty()) {
            renderSpecialsGrid(currentDetail, specialsList);
            return;
        }

        View curFocusBeforeRebuild = getCurrentFocus();
        boolean shouldRefocusFirstEp = (curFocusBeforeRebuild == null
                || curFocusBeforeRebuild == btnBack
                || isDescendantOf(curFocusBeforeRebuild, episodesBox));
        episodesBox.removeAllViews();
        if (!currentDetail.episodes.isEmpty()) {
            boolean isLandView = !UiHelper.isCompactPortrait(this);
            if (!isLandView) {
                TextView epHead = new TextView(this);
                epHead.setText("Episodes (" + epCount + ")");
                epHead.setTextColor(Color.WHITE);
                epHead.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
                epHead.setTypeface(Typeface.DEFAULT_BOLD);
                epHead.setPadding(0, 0, 0, UiHelper.dp(this, 10));
                episodesBox.addView(epHead);
            }

            boolean isTv = UiHelper.isTv(this);
            HorizontalScrollView epHsv = null;
            LinearLayout epHRow = null;
            if (isLandView) {
                epHsv = new HorizontalScrollView(this);
                epHsv.setHorizontalScrollBarEnabled(false);
                epHRow = new LinearLayout(this);
                epHRow.setOrientation(LinearLayout.HORIZONTAL);
                epHRow.setPadding(0, UiHelper.dp(this, 8), 0, UiHelper.dp(this, 6));
                epHsv.addView(epHRow);
                episodesBox.addView(epHsv);
            }

            for (int i = 0; i < epCount; i++) {
                final int idx = i;
                FilmApi.EpisodeItem ep = currentDetail.episodes.get(i);
                long epPos = db.getEpisodePosition(currentDetail.vodId, i);
                WatchHistoryDb.WatchEntry latestEntry = db.getLatestForVod(currentDetail.vodId);
                long epDur = (latestEntry != null && latestEntry.epIndex == i) ? latestEntry.durationMs : 0L;
                String epPicUrl = !TextUtils.isEmpty(ep.pic) ? ep.pic : currentDetail.pic;

                String rawEpTitle = ep.title;
                String displayTitle = (TextUtils.isEmpty(rawEpTitle) || rawEpTitle.trim().matches("^\\d+$"))
                        ? ((curSeason == 0 ? "Special " : "Episode ") + (i + 1))
                        : rawEpTitle.trim();
                displayTitle = displayTitle.replaceFirst("(?i)^s\\s*\\d+[:\\s._-]*e(?:p|pisode)?\\s*\\d+\\s*[-–:]?\\s*", "").trim();
                displayTitle = displayTitle.replaceFirst("(?i)^ep(?:isode)?\\s*\\d+\\s*[-–:]?\\s*", "").trim();
                if (TextUtils.isEmpty(displayTitle) || displayTitle.matches("^\\d+$")) {
                    displayTitle = (curSeason == 0 ? "Special " : "Episode ") + (i + 1);
                }

                if (isLandView && epHRow != null) {
                    int cardW = UiHelper.dp(this, isTv ? 185 : 162);
                    int thumbH = UiHelper.dp(this, isTv ? 96 : 82);

                    LinearLayout hCard = new LinearLayout(this);
                    hCard.setOrientation(LinearLayout.VERTICAL);
                    hCard.setFocusable(true);
                    hCard.setClickable(true);
                    hCard.setPadding(UiHelper.dp(this, 4), UiHelper.dp(this, 4), UiHelper.dp(this, 4), UiHelper.dp(this, 6));
                    final GradientDrawable hNormalBg = new GradientDrawable();
                    hNormalBg.setColor(Color.TRANSPARENT);
                    hNormalBg.setCornerRadius(UiHelper.dp(this, 6));
                    hCard.setBackground(hNormalBg);

                    LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(cardW, ViewGroup.LayoutParams.WRAP_CONTENT);
                    hlp.setMargins(0, 0, UiHelper.dp(this, 10), 0);
                    hCard.setLayoutParams(hlp);

                    FrameLayout thumbBox = new FrameLayout(this);
                    thumbBox.setBackgroundColor(Color.parseColor("#181A20"));
                    thumbBox.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, thumbH));
                    ImageView iv = new ImageView(this);
                    iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    thumbBox.addView(iv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                    if (!TextUtils.isEmpty(epPicUrl)) {
                        ImageLoader.load(iv, epPicUrl, UiHelper.dp(this, 320));
                    } else {
                        iv.setBackgroundColor(Color.parseColor("#181A20"));
                    }

                    if (i == resumeEpIndex) {
                        TextView tvNow = new TextView(this);
                        tvNow.setText("Now Playing");
                        tvNow.setTextColor(Color.WHITE);
                        tvNow.setTextSize(10f);
                        tvNow.setTypeface(Typeface.DEFAULT_BOLD);
                        tvNow.setPadding(UiHelper.dp(this, 6), UiHelper.dp(this, 2), UiHelper.dp(this, 6), UiHelper.dp(this, 2));
                        tvNow.setBackgroundColor(Color.parseColor("#B3000000"));
                        FrameLayout.LayoutParams nlp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.START);
                        nlp.setMargins(UiHelper.dp(this, 4), UiHelper.dp(this, 4), 0, 0);
                        thumbBox.addView(tvNow, nlp);
                    }

                    if (epPos > 0) {
                        float pct = epDur > 0 ? Math.max(0.06f, Math.min(1f, (float) epPos / (float) epDur)) : 0.35f;
                        FrameLayout progTrack = new FrameLayout(this);
                        progTrack.setBackgroundColor(Color.parseColor("#4DFFFFFF"));
                        View progFill = new View(this);
                        progFill.setBackgroundColor(Color.parseColor("#E50914"));
                        int fillW = Math.round((cardW - UiHelper.dp(this, 8)) * pct);
                        progTrack.addView(progFill, new FrameLayout.LayoutParams(fillW, ViewGroup.LayoutParams.MATCH_PARENT));
                        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, UiHelper.dp(this, 3), Gravity.BOTTOM);
                        thumbBox.addView(progTrack, plp);
                    }
                    hCard.addView(thumbBox);

                    TextView tvEpLabel = new TextView(this);
                    tvEpLabel.setText(curSeason == 0 ? ("SPECIAL " + (i + 1)) : ("EPISODE " + (i + 1)));
                    tvEpLabel.setTextColor(Color.parseColor("#E50914"));
                    tvEpLabel.setTextSize(10f);
                    tvEpLabel.setTypeface(Typeface.DEFAULT_BOLD);
                    tvEpLabel.setPadding(0, UiHelper.dp(this, 6), 0, UiHelper.dp(this, 1));
                    hCard.addView(tvEpLabel);

                    TextView tvEpName = new TextView(this);
                    tvEpName.setText(displayTitle);
                    tvEpName.setTextColor(Color.WHITE);
                    tvEpName.setTextSize(13f);
                    tvEpName.setTypeface(Typeface.DEFAULT_BOLD);
                    tvEpName.setSingleLine(true);
                    tvEpName.setEllipsize(TextUtils.TruncateAt.END);
                    hCard.addView(tvEpName);

                    String overview = !TextUtils.isEmpty(ep.overview) ? ep.overview : (!TextUtils.isEmpty(currentDetail.blurb) ? currentDetail.blurb : "");
                    if (!TextUtils.isEmpty(overview)) {
                        TextView tvPlot = new TextView(this);
                        tvPlot.setText(overview);
                        tvPlot.setTextColor(Color.parseColor("#B0BAC9"));
                        tvPlot.setTextSize(11f);
                        tvPlot.setMaxLines(2);
                        tvPlot.setEllipsize(TextUtils.TruncateAt.END);
                        tvPlot.setPadding(0, UiHelper.dp(this, 3), 0, 0);
                        hCard.addView(tvPlot);
                    }

                    hCard.setOnFocusChangeListener((v, hasFocus) -> {
                        if (hasFocus) {
                            GradientDrawable fg = new GradientDrawable();
                            fg.setColor(Color.parseColor("#1AFFFFFF"));
                            fg.setCornerRadius(UiHelper.dp(this, 6));
                            fg.setStroke(UiHelper.dp(this, 2), Color.WHITE);
                            hCard.setBackground(fg);
                        } else {
                            hCard.setBackground(hNormalBg);
                        }
                    });
                    if (i == 0) {
                        hCard.setOnKeyListener((v, keyCode, event) -> {
                            if (event.getAction() == android.view.KeyEvent.ACTION_DOWN
                                    && keyCode == android.view.KeyEvent.KEYCODE_DPAD_LEFT) {
                                return true; // Keep focus on episode 1; only DPAD_UP goes to tabs/back
                            }
                            return false;
                        });
                    }
                    hCard.setOnClickListener(v -> showEpisodeActionDialog(idx));
                    epHRow.addView(hCard);
                    continue;
                }

                String sPrefix = curSeason == 0 ? ("Special E" + (i + 1)) : ("S" + curSeason + " E" + (i + 1));
                String durStr = !TextUtils.isEmpty(ep.duration) ? ep.duration : (epPos >= 3000L ? WatchHistoryDb.formatDuration(epPos) : "");
                String relStr = formatReleaseDate(ep.released);
                String metaLine = sPrefix
                        + (!TextUtils.isEmpty(durStr) ? (" \u2022 " + durStr) : "")
                        + (!TextUtils.isEmpty(relStr) ? (" \u2022 " + relStr) : "");

                LinearLayout card = new LinearLayout(this);
                card.setOrientation(LinearLayout.HORIZONTAL);
                card.setFocusable(true);
                card.setClickable(true);
                card.setPadding(UiHelper.dp(this, 8), UiHelper.dp(this, 8), UiHelper.dp(this, 8), UiHelper.dp(this, 8));

                final GradientDrawable cardBg = new GradientDrawable();
                cardBg.setColor(Color.TRANSPARENT);
                cardBg.setCornerRadius(UiHelper.dp(this, 8));
                if (i == resumeEpIndex) {
                    cardBg.setStroke(UiHelper.dp(this, 2), Color.parseColor("#E50914"));
                }
                card.setBackground(cardBg);

                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                clp.setMargins(0, 0, 0, UiHelper.dp(this, 10));
                card.setLayoutParams(clp);

                // Left: 16:9 Thumbnail (126x71dp phone, 150x84dp TV)
                int thumbW = isTv ? UiHelper.dp(this, 150) : UiHelper.dp(this, 126);
                int thumbH = isTv ? UiHelper.dp(this, 84) : UiHelper.dp(this, 71);
                FrameLayout thumbFrame = new FrameLayout(this);
                thumbFrame.setLayoutParams(new LinearLayout.LayoutParams(thumbW, thumbH));

                ImageView iv = new ImageView(this);
                iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                thumbFrame.addView(iv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

                if (!TextUtils.isEmpty(epPicUrl)) {
                    ImageLoader.load(iv, epPicUrl, UiHelper.dp(this, 260));
                } else {
                    iv.setBackgroundColor(Color.parseColor("#1E2B40"));
                }

                // Small white play icon at bottom-left corner of thumbnail
                TextView tvPlayIcon = new TextView(this);
                tvPlayIcon.setText("▶");
                tvPlayIcon.setTextColor(Color.WHITE);
                tvPlayIcon.setTextSize(10f);
                tvPlayIcon.setGravity(Gravity.CENTER);
                tvPlayIcon.setPadding(UiHelper.dp(this, 5), UiHelper.dp(this, 2), UiHelper.dp(this, 5), UiHelper.dp(this, 2));
                GradientDrawable pbg = new GradientDrawable();
                pbg.setColor(Color.parseColor("#99000000"));
                pbg.setCornerRadius(UiHelper.dp(this, 4));
                tvPlayIcon.setBackground(pbg);
                FrameLayout.LayoutParams pilp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.START);
                pilp.setMargins(UiHelper.dp(this, 5), 0, 0, UiHelper.dp(this, 5));
                thumbFrame.addView(tvPlayIcon, pilp);

                card.addView(thumbFrame);

                // Right: Info Column (Disney Hotstar style)
                LinearLayout infoCol = new LinearLayout(this);
                infoCol.setOrientation(LinearLayout.VERTICAL);
                infoCol.setPadding(UiHelper.dp(this, 12), 0, 0, 0);
                LinearLayout.LayoutParams iclp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                infoCol.setLayoutParams(iclp);

                // Line 1: Title
                TextView tvTitle = new TextView(this);
                tvTitle.setText(displayTitle);
                tvTitle.setTextColor(i == resumeEpIndex ? Color.parseColor("#FF483E") : Color.WHITE);
                tvTitle.setTextSize(14f);
                tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
                tvTitle.setMaxLines(2);
                tvTitle.setEllipsize(TextUtils.TruncateAt.END);
                tvTitle.setShadowLayer(4f, 0f, 1f, Color.parseColor("#CC000000"));
                infoCol.addView(tvTitle);

                // Line 2: Subtitle metadata
                TextView tvMetaLine = new TextView(this);
                tvMetaLine.setText(metaLine);
                tvMetaLine.setTextColor(Color.parseColor("#B0BAC9"));
                tvMetaLine.setShadowLayer(4f, 0f, 1f, Color.parseColor("#CC000000"));
                tvMetaLine.setTextSize(12f);
                tvMetaLine.setPadding(0, UiHelper.dp(this, 3), 0, UiHelper.dp(this, 3));
                infoCol.addView(tvMetaLine);

                // Line 3: Overview / Synopsis
                String overview = !TextUtils.isEmpty(ep.overview) ? ep.overview : (!TextUtils.isEmpty(currentDetail.blurb) ? currentDetail.blurb : "");
                if (!TextUtils.isEmpty(overview)) {
                    TextView tvPlot = new TextView(this);
                    tvPlot.setText(overview);
                    tvPlot.setTextColor(Color.parseColor("#C8D0DC"));
                    tvPlot.setShadowLayer(4f, 0f, 1f, Color.parseColor("#CC000000"));
                    tvPlot.setTextSize(11f);
                    tvPlot.setMaxLines(3);
                    tvPlot.setEllipsize(TextUtils.TruncateAt.END);
                    infoCol.addView(tvPlot);
                }

                card.addView(infoCol);

                card.setOnFocusChangeListener((v, hasFocus) -> {
                    if (hasFocus) {
                        GradientDrawable fg = new GradientDrawable();
                        fg.setColor(Color.parseColor("#1AFFFFFF"));
                        fg.setCornerRadius(UiHelper.dp(this, 8));
                        fg.setStroke(UiHelper.dp(this, 2), Color.WHITE);
                        card.setBackground(fg);
                        card.setScaleX(1.02f);
                        card.setScaleY(1.02f);
                    } else {
                        card.setBackground(cardBg);
                        card.setScaleX(1.0f);
                        card.setScaleY(1.0f);
                    }
                });

                card.setOnClickListener(v -> showEpisodeActionDialog(idx));
                episodesBox.addView(card);
            }
            if (shouldRefocusFirstEp && activeDetailTab == 1 && currentDetail.episodes.size() > 1) {
                focusFirstEpisodeCard();
            }
        }
    }

    private static boolean isDescendantOf(View child, View parent) {
        if (child == null || parent == null) return false;
        android.view.ViewParent p = child.getParent();
        while (p != null) {
            if (p == parent) return true;
            p = p.getParent();
        }
        return false;
    }

    private void showEpisodeActionDialog(final int epIdx) {
        if (currentDetail == null || currentDetail.episodes == null || epIdx >= currentDetail.episodes.size()) return;
        resumeEpIndex = epIdx;
        FilmApi.EpisodeItem ep = currentDetail.episodes.get(epIdx);
        String epName = "Episode " + (epIdx + 1) + (!TextUtils.isEmpty(ep.title) ? (" - " + ep.title) : "");

        final Dialog dlg = new Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        Window w = dlg.getWindow();
        if (w != null) w.setBackgroundDrawableResource(android.R.color.transparent);
        dlg.setCanceledOnTouchOutside(true);

        FrameLayout fl = new FrameLayout(this);
        fl.setBackgroundColor(Color.parseColor("#CC06090F"));

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(UiHelper.dp(this, 24), UiHelper.dp(this, 20), UiHelper.dp(this, 24), UiHelper.dp(this, 20));

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#0B0C0E"));
        bg.setCornerRadius(UiHelper.dp(this, 14));
        bg.setStroke(UiHelper.dp(this, 1), Color.parseColor("#2E323B"));
        box.setBackground(bg);

        // Header with title and close icon
        LinearLayout headerRow = new LinearLayout(this);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        headerRow.setPadding(0, 0, 0, UiHelper.dp(this, 16));

        TextView tvHeading = new TextView(this);
        tvHeading.setText(currentDetail.title + "\n" + epName);
        PlayerIcons.setStartIcon(tvHeading, PlayerIcons.FILM, 18, PlayerIcons.ICON_LIGHT_RED);
        tvHeading.setTextColor(Color.WHITE);
        tvHeading.setTextSize(16f);
        tvHeading.setTypeface(Typeface.DEFAULT_BOLD);
        headerRow.addView(tvHeading, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView btnCloseHeader = UiHelper.createPillButton(this, "");
        PlayerIcons.setIconOnly(btnCloseHeader, PlayerIcons.CLOSE, 15, Color.WHITE);
        btnCloseHeader.setPadding(UiHelper.dp(this, 12), UiHelper.dp(this, 6), UiHelper.dp(this, 12), UiHelper.dp(this, 6));
        headerRow.addView(btnCloseHeader);
        box.addView(headerRow);

        // Check if there is watch history for this episode/vod
        final WatchHistoryDb.WatchEntry savedEntry = WatchHistoryDb.get(this).getLatestForVod(currentDetail.vodId);
        final boolean hasHistory = savedEntry != null && (savedEntry.epIndex == epIdx || currentDetail.episodes.size() == 1);

        // 1. Highlighted Fast Stream button with 5s countdown
        final TextView btnFastStream = UiHelper.createPrimaryPlayButton(this, "Fast Stream (5s)");
        PlayerIcons.setStartIcon(btnFastStream, PlayerIcons.BOLT, 16, Color.WHITE);
        btnFastStream.setPadding(UiHelper.dp(this, 14), UiHelper.dp(this, 14), UiHelper.dp(this, 14), UiHelper.dp(this, 14));
        LinearLayout.LayoutParams fslp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fslp.setMargins(0, 0, 0, UiHelper.dp(this, 6));
        btnFastStream.setLayoutParams(fslp);

        final Handler timerHandler = new Handler(Looper.getMainLooper());
        final int[] countdownSec = new int[]{4};
        final long autoResumePos = hasHistory && savedEntry.positionMs > 0 && !savedEntry.isTorrent ? savedEntry.positionMs : -1L;
        final Runnable countdownRunnable = new Runnable() {
            @Override
            public void run() {
                if (isFinishing() || !dlg.isShowing()) return;
                if (countdownSec[0] > 0) {
                    btnFastStream.setText("Fast Stream (" + countdownSec[0] + "s)");
                    PlayerIcons.setStartIcon(btnFastStream, PlayerIcons.BOLT, 16, Color.WHITE);
                    countdownSec[0]--;
                    timerHandler.postDelayed(this, 1000L);
                } else {
                    btnFastStream.setText("Fast Stream");
                    PlayerIcons.setStartIcon(btnFastStream, PlayerIcons.BOLT, 16, Color.WHITE);
                    dlg.dismiss();
                    playEpisode(epIdx, autoResumePos, true);
                }
            }
        };
        timerHandler.postDelayed(countdownRunnable, 1000L);

        final Runnable cancelCountdown = () -> timerHandler.removeCallbacks(countdownRunnable);

        btnFastStream.setOnClickListener(v -> {
            cancelCountdown.run();
            dlg.dismiss();
            playEpisode(epIdx, autoResumePos, true);
        });
        box.addView(btnFastStream);

        // 2. Play Last Used (if available)
        if (hasHistory) {
            String lastType = savedEntry.isTorrent ? "Torrent" : "Fast Stream";
            TextView btnLastUsed = UiHelper.createPillButton(this, "Play Last Used (" + lastType + ")");
            PlayerIcons.setStartIcon(btnLastUsed, PlayerIcons.PLAY, 15, PlayerIcons.ICON_LIGHT_RED);
            btnLastUsed.setPadding(UiHelper.dp(this, 14), UiHelper.dp(this, 13), UiHelper.dp(this, 14), UiHelper.dp(this, 13));
            LinearLayout.LayoutParams lulp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lulp.setMargins(0, 0, 0, UiHelper.dp(this, 6));
            btnLastUsed.setLayoutParams(lulp);
            btnLastUsed.setOnClickListener(v -> {
                cancelCountdown.run();
                dlg.dismiss();
                playEpisode(epIdx, savedEntry.positionMs > 0 ? savedEntry.positionMs : -1L, !savedEntry.isTorrent);
            });
            box.addView(btnLastUsed);
        }

        // 3. Torrent Streams (4K* / 1080p UHD)
        TextView btnTorr = UiHelper.createPillButton(this, "Torrent Streams (4K* / 1080p UHD)");
        PlayerIcons.setStartIcon(btnTorr, PlayerIcons.MAGNET, 16, PlayerIcons.ICON_LIGHT_RED);
        btnTorr.setPadding(UiHelper.dp(this, 14), UiHelper.dp(this, 13), UiHelper.dp(this, 14), UiHelper.dp(this, 13));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.setMargins(0, 0, 0, UiHelper.dp(this, 6));
        btnTorr.setLayoutParams(tlp);
        btnTorr.setOnClickListener(v -> {
            cancelCountdown.run();
            dlg.dismiss();
            showTorrentPicker(epIdx);
        });
        box.addView(btnTorr);

        // 4. Download Episode
        TextView btnDl = UiHelper.createPillButton(this, "Download Episode");
        PlayerIcons.setStartIcon(btnDl, PlayerIcons.DOWNLOAD, 16, PlayerIcons.ICON_LIGHT_RED);
        btnDl.setPadding(UiHelper.dp(this, 14), UiHelper.dp(this, 13), UiHelper.dp(this, 14), UiHelper.dp(this, 13));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.setMargins(0, 0, 0, UiHelper.dp(this, 6));
        btnDl.setLayoutParams(dlp);
        btnDl.setOnClickListener(v -> {
            cancelCountdown.run();
            dlg.dismiss();
            resumeEpIndex = epIdx;
            showDownloadOptions();
        });
        box.addView(btnDl);

        // 5. Cancel Button
        TextView btnCancel = UiHelper.createPillButton(this, "Cancel");
        PlayerIcons.setStartIcon(btnCancel, PlayerIcons.CLOSE, 14, PlayerIcons.ICON_LIGHT_RED);
        btnCancel.setPadding(UiHelper.dp(this, 14), UiHelper.dp(this, 12), UiHelper.dp(this, 14), UiHelper.dp(this, 12));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.setMargins(0, UiHelper.dp(this, 4), 0, 0);
        btnCancel.setLayoutParams(clp);
        btnCancel.setOnClickListener(v -> {
            cancelCountdown.run();
            dlg.dismiss();
        });
        box.addView(btnCancel);

        btnCloseHeader.setOnClickListener(v -> {
            cancelCountdown.run();
            dlg.dismiss();
        });

        // Touch outside closes dialog and cancels countdown
        fl.setOnClickListener(v -> {
            cancelCountdown.run();
            dlg.dismiss();
        });
        box.setOnClickListener(v -> {});
        dlg.setOnDismissListener(d -> cancelCountdown.run());

        int maxW = getResources().getDisplayMetrics().widthPixels - UiHelper.dp(this, 32);
        int dlgW = Math.min(maxW, UiHelper.dp(this, 420));
        fl.addView(box, new FrameLayout.LayoutParams(dlgW, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        dlg.setContentView(fl);
        dlg.show();
        UiHelper.wireTvDialog(dlg, fl, box);
        btnFastStream.requestFocus();
        btnFastStream.post(btnFastStream::requestFocus);
        btnFastStream.postDelayed(btnFastStream::requestFocus, 80L);
    }

    private void playEpisode(int index, long resumeOverrideMs) {
        playEpisode(index, resumeOverrideMs, false);
    }

    private void playEpisode(int index, long resumeOverrideMs, boolean forceCdn) {
        resumeEpIndex = index;
        if (currentDetail == null || currentDetail.episodes.isEmpty()) {
            Toast.makeText(this, "Stream not ready yet", Toast.LENGTH_SHORT).show();
            return;
        }
        int sNum = 1;
        if (currentDetail.seasons != null && !currentDetail.seasons.isEmpty()) {
            for (int k = 0; k < currentDetail.seasons.size(); k++) {
                FilmApi.SeasonItem s = currentDetail.seasons.get(k);
                if (s.vodId == currentDetail.vodId) {
                    String digits = s.label.replaceAll("[^0-9]", "");
                    sNum = !digits.isEmpty() ? Integer.parseInt(digits) : (k + 1);
                    break;
                }
            }
        }
        boolean isSeries = (currentDetail.episodes != null && currentDetail.episodes.size() > 1) || (currentDetail.seasons != null && !currentDetail.seasons.isEmpty());

        ArrayList<String> urls = new ArrayList<String>();
        ArrayList<String> names = new ArrayList<String>();
        ArrayList<String> epTitles = new ArrayList<String>();
        ArrayList<String> epPics = new ArrayList<String>();
        ArrayList<String> epOverviews = new ArrayList<String>();
        for (int idx = 0; idx < currentDetail.episodes.size(); idx++) {
            FilmApi.EpisodeItem ep = currentDetail.episodes.get(idx);
            urls.add(ep.rawUrl);
            String epLabel = isSeries ? formatEpisodeName(sNum, idx + 1, ep.title) : ep.title;
            names.add(currentDetail.title + (isSeries ? (" · " + epLabel) : ""));
            epTitles.add(epLabel);
            epPics.add(!TextUtils.isEmpty(ep.pic) ? ep.pic : currentDetail.pic);
            epOverviews.add(ep.overview != null ? ep.overview : "");
        }
        WatchHistoryDb.WatchEntry savedEntry = WatchHistoryDb.get(this).getLatestForVod(currentDetail.vodId);
        TorrentStreamItem resumeTorrentItem = null;
        if (!forceCdn && savedEntry != null && savedEntry.isTorrent && !TextUtils.isEmpty(savedEntry.streamUrl)) {
            if (savedEntry.epIndex == index || !isSeries) {
                if (index >= 0 && index < urls.size()) {
                    urls.set(index, savedEntry.streamUrl);
                }
                if (!TextUtils.isEmpty(savedEntry.torrentItemJson)) {
                    resumeTorrentItem = TorrentStreamItem.fromJsonString(savedEntry.torrentItemJson);
                }
            }
        }

        Intent i = new Intent(this, PlayerActivity.class);
        i.putStringArrayListExtra("urls", urls);
        i.putStringArrayListExtra("names", names);
        i.putStringArrayListExtra("ep_titles", epTitles);
        i.putStringArrayListExtra("ep_pics", epPics);
        i.putStringArrayListExtra("ep_overviews", epOverviews);
        i.putExtra("desc", currentDetail.blurb);
        i.putExtra("overview", currentDetail.blurb);
        i.putExtra("index", index);
        i.putExtra("vod_id", currentDetail.vodId);
        i.putExtra("title", currentDetail.title);
        i.putExtra("pic", currentDetail.pic);
        i.putExtra("year", currentDetail.year);
        i.putExtra("score", currentDetail.score);
        i.putExtra("lang", currentDetail.lang);
        i.putExtra("audio_type", currentDetail.audioType);
        i.putExtra("season_num", sNum);
        i.putExtra("is_series", isSeries);
        if (resumeTorrentItem != null) {
            i.putExtra("torrent_item", resumeTorrentItem);
        }
        if (resumeOverrideMs >= 0L) {
            i.putExtra("resume_ms", resumeOverrideMs);
        }
        startActivity(i);
    }

    private void openExternal(int index) {
        if (currentDetail == null || currentDetail.episodes.isEmpty()) {
            Toast.makeText(this, "Stream not ready yet", Toast.LENGTH_SHORT).show();
            return;
        }
        final String rawRef = currentDetail.episodes.get(index).rawUrl;
        bg.execute(() -> {
            try {
                BackendApiClient.SignedStreamResult signed = LocalRangeProxy.get().resolveSignedStream(rawRef, false);
                final String target = !android.text.TextUtils.isEmpty(signed.signedUrl) ? signed.signedUrl : FilmApi.proxyStreamUrl(rawRef);
                runOnUiThread(() -> {
                    Intent view = new Intent(Intent.ACTION_VIEW);
                    view.setDataAndType(Uri.parse(target), "video/mp4");
                    view.putExtra("title", currentDetail.title);
                    try {
                        startActivity(Intent.createChooser(view, "Open with Player"));
                    } catch (Throwable t) {
                        Toast.makeText(DetailActivity.this, "No external video player found", Toast.LENGTH_SHORT).show();
                    }
                });
            } catch (Throwable t) {
                runOnUiThread(() -> Toast.makeText(DetailActivity.this, "Resolve failed: " + t.getMessage(), Toast.LENGTH_SHORT).show());
            }
        });
    }

    private void showTorrentPicker() {
        showTorrentPicker(resumeEpIndex);
    }

    private void showTorrentPicker(int targetEpIdx) {
        if (currentDetail == null) {
            Toast.makeText(this, "Details not loaded yet", Toast.LENGTH_SHORT).show();
            return;
        }
        resumeEpIndex = targetEpIdx;
        int epNum = targetEpIdx + 1;
        if (currentDetail.episodes != null && targetEpIdx >= 0 && targetEpIdx < currentDetail.episodes.size()) {
            String t = currentDetail.episodes.get(targetEpIdx).title;
            if (!TextUtils.isEmpty(t)) {
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("^\\s*(?:ep|episode|e)[.\\s_-]*(\\d+)\\b", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(t);
                if (m.find()) {
                    try {
                        epNum = Integer.parseInt(m.group(1));
                    } catch (Exception ignored) {}
                }
            }
        }
        int sNum = 1;
        if (currentDetail.seasons != null && !currentDetail.seasons.isEmpty()) {
            for (int k = 0; k < currentDetail.seasons.size(); k++) {
                FilmApi.SeasonItem s = currentDetail.seasons.get(k);
                if (s.vodId == currentDetail.vodId) {
                    String digits = s.label.replaceAll("[^0-9]", "");
                    sNum = !digits.isEmpty() ? Integer.parseInt(digits) : (k + 1);
                    break;
                }
            }
        }
        boolean isSeries = (currentDetail.episodes != null && currentDetail.episodes.size() > 1) || (currentDetail.seasons != null && !currentDetail.seasons.isEmpty());

        String currentEpTitle = "";
        if (currentDetail.episodes != null && targetEpIdx >= 0 && targetEpIdx < currentDetail.episodes.size()) {
            currentEpTitle = currentDetail.episodes.get(targetEpIdx).title;
        }

        final int targetSNum = sNum;
        final int targetEpNum = epNum;
        final boolean targetIsSeries = isSeries;
        final String resolvedEpTitle = currentEpTitle;

        TorrentPickerDialog dlg = new TorrentPickerDialog(
                this,
                currentDetail.title,
                currentDetail.year,
                targetIsSeries,
                targetSNum,
                targetEpNum,
                120,
                resolvedEpTitle,
                (item, streamUrl) -> {
                    Intent it = new Intent(DetailActivity.this, PlayerActivity.class);
                    it.putExtra("vod_id", currentDetail.vodId);
                    it.putExtra("title", currentDetail.title);
                    it.putExtra("pic", currentDetail.pic);
                    it.putExtra("year", currentDetail.year);
                    it.putExtra("score", currentDetail.score);
                    it.putExtra("lang", item.audioLanguages);
                    it.putExtra("index", resumeEpIndex);
                    it.putExtra("episode_num", targetEpNum);
                    it.putExtra("ep_title", resolvedEpTitle);
                    it.putExtra("resume_ms", 0L);
                    it.putExtra("season_num", targetSNum);
                    it.putExtra("is_series", targetIsSeries);
                    it.putExtra("torrent_item", item);

                    ArrayList<String> urls = new ArrayList<>();
                    ArrayList<String> names = new ArrayList<>();
                    ArrayList<String> epTitles = new ArrayList<>();
                    ArrayList<String> epPics = new ArrayList<>();
                    ArrayList<String> epOverviews = new ArrayList<>();
                    if (currentDetail.episodes != null && !currentDetail.episodes.isEmpty()) {
                        for (int idx = 0; idx < currentDetail.episodes.size(); idx++) {
                            FilmApi.EpisodeItem ep = currentDetail.episodes.get(idx);
                            urls.add(idx == resumeEpIndex ? streamUrl : ep.rawUrl);
                            String cleanName = targetIsSeries ? formatEpisodeName(targetSNum, idx + 1, ep.title) : ep.title;
                            String epLabel = cleanName;
                            names.add(currentDetail.title + " · " + epLabel + (idx == resumeEpIndex ? " [" + item.quality + "]" : ""));
                            epTitles.add(epLabel);
                            epPics.add(!TextUtils.isEmpty(ep.pic) ? ep.pic : currentDetail.pic);
                            epOverviews.add(ep.overview != null ? ep.overview : "");
                        }
                    } else {
                        urls.add(streamUrl);
                        names.add(currentDetail.title + " [" + item.quality + "]");
                        epTitles.add(item.releaseName);
                        epPics.add(currentDetail.pic);
                        epOverviews.add(currentDetail.blurb);
                    }
                    it.putStringArrayListExtra("urls", urls);
                    it.putStringArrayListExtra("names", names);
                    it.putStringArrayListExtra("ep_titles", epTitles);
                    it.putStringArrayListExtra("ep_pics", epPics);
                    it.putStringArrayListExtra("ep_overviews", epOverviews);
                    it.putExtra("desc", currentDetail.blurb);
                    it.putExtra("overview", currentDetail.blurb);
                    startActivity(it);
                }
        );
        dlg.show();
    }

    private void showDownloadOptions() {
        if (currentDetail == null) {
            Toast.makeText(this, "Details not loaded yet", Toast.LENGTH_SHORT).show();
            return;
        }

        final Dialog dlg = new Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        Window w = dlg.getWindow();
        if (w != null) w.setBackgroundDrawableResource(android.R.color.transparent);
        dlg.setCanceledOnTouchOutside(true);

        FrameLayout fl = new FrameLayout(this);
        fl.setBackgroundColor(Color.parseColor("#CC06090F"));

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(UiHelper.dp(this, 24), UiHelper.dp(this, 20), UiHelper.dp(this, 24), UiHelper.dp(this, 20));

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#0B0C0E"));
        bg.setCornerRadius(UiHelper.dp(this, 14));
        bg.setStroke(UiHelper.dp(this, 1), Color.parseColor("#2E323B"));
        box.setBackground(bg);

        LinearLayout headerRow = new LinearLayout(this);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        headerRow.setPadding(0, 0, 0, UiHelper.dp(this, 16));

        TextView tvHeading = new TextView(this);
        tvHeading.setText("Download Options: " + currentDetail.title);
        PlayerIcons.setStartIcon(tvHeading, PlayerIcons.DOWNLOAD, 18, PlayerIcons.ICON_LIGHT_RED);
        tvHeading.setTextColor(Color.WHITE);
        tvHeading.setTextSize(16f);
        tvHeading.setTypeface(Typeface.DEFAULT_BOLD);
        headerRow.addView(tvHeading, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView btnCloseHeader = UiHelper.createPillButton(this, "");
        PlayerIcons.setIconOnly(btnCloseHeader, PlayerIcons.CLOSE, 15, Color.WHITE);
        btnCloseHeader.setPadding(UiHelper.dp(this, 12), UiHelper.dp(this, 6), UiHelper.dp(this, 12), UiHelper.dp(this, 6));
        btnCloseHeader.setOnClickListener(v -> dlg.dismiss());
        headerRow.addView(btnCloseHeader);
        box.addView(headerRow);

        TextView btnTorr = UiHelper.createPillButton(this, "Download 4K* / 1080p Torrent");
        PlayerIcons.setStartIcon(btnTorr, PlayerIcons.MAGNET, 16, PlayerIcons.ICON_LIGHT_RED);
        btnTorr.setPadding(UiHelper.dp(this, 14), UiHelper.dp(this, 13), UiHelper.dp(this, 14), UiHelper.dp(this, 13));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.setMargins(0, 0, 0, UiHelper.dp(this, 6));
        btnTorr.setLayoutParams(tlp);
        btnTorr.setOnClickListener(v -> {
            dlg.dismiss();
            getWindow().getDecorView().post(this::showTorrentPicker);
        });
        box.addView(btnTorr);

        TextView btnOrig = UiHelper.createPillButton(this, "Download Original Fast Stream (MP4)");
        PlayerIcons.setStartIcon(btnOrig, PlayerIcons.BOLT, 16, PlayerIcons.ICON_LIGHT_RED);
        btnOrig.setPadding(UiHelper.dp(this, 14), UiHelper.dp(this, 13), UiHelper.dp(this, 14), UiHelper.dp(this, 13));
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        olp.setMargins(0, 0, 0, UiHelper.dp(this, 6));
        btnOrig.setLayoutParams(olp);
        btnOrig.setOnClickListener(v -> {
            dlg.dismiss();
            downloadOriginalStream();
        });
        box.addView(btnOrig);

        TextView btnViewAll = UiHelper.createPillButton(this, "View All Downloads");
        PlayerIcons.setStartIcon(btnViewAll, PlayerIcons.FOLDER, 16, PlayerIcons.ICON_LIGHT_RED);
        btnViewAll.setPadding(UiHelper.dp(this, 14), UiHelper.dp(this, 13), UiHelper.dp(this, 14), UiHelper.dp(this, 13));
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vlp.setMargins(0, 0, 0, UiHelper.dp(this, 6));
        btnViewAll.setLayoutParams(vlp);
        btnViewAll.setOnClickListener(v -> {
            dlg.dismiss();
            startActivity(new Intent(DetailActivity.this, DownloadsActivity.class));
        });
        box.addView(btnViewAll);

        TextView btnCancel = UiHelper.createPillButton(this, "Cancel");
        PlayerIcons.setStartIcon(btnCancel, PlayerIcons.CLOSE, 14, PlayerIcons.ICON_LIGHT_RED);
        btnCancel.setPadding(UiHelper.dp(this, 14), UiHelper.dp(this, 12), UiHelper.dp(this, 14), UiHelper.dp(this, 12));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.setMargins(0, UiHelper.dp(this, 4), 0, 0);
        btnCancel.setLayoutParams(clp);
        btnCancel.setOnClickListener(v -> dlg.dismiss());
        box.addView(btnCancel);

        fl.setOnClickListener(v -> dlg.dismiss());
        box.setOnClickListener(v -> {});

        int maxW = getResources().getDisplayMetrics().widthPixels - UiHelper.dp(this, 32);
        int dlgW = Math.min(maxW, UiHelper.dp(this, 420));
        fl.addView(box, new FrameLayout.LayoutParams(dlgW, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        dlg.setContentView(fl);
        dlg.show();
        UiHelper.wireTvDialog(dlg, fl, box);
        btnTorr.requestFocus();
    }

    private void downloadOriginalStream() {
        if (currentDetail == null || currentDetail.episodes.isEmpty()) {
            Toast.makeText(this, "No stream available to download", Toast.LENGTH_SHORT).show();
            return;
        }
        FilmApi.EpisodeItem ep = currentDetail.episodes.get(Math.max(0, Math.min(resumeEpIndex, currentDetail.episodes.size() - 1)));
        final String rawUrl = ep.rawUrl;
        final String dlTitle = currentDetail.title + (currentDetail.episodes.size() > 1 ? " - Ep " + ep.title : "");
        bg.execute(() -> {
            try {
                BackendApiClient.SignedStreamResult signed = LocalRangeProxy.get().resolveSignedStream(rawUrl, false);
                final String directUrl = signed.signedUrl;
                runOnUiThread(() -> TorrServerManager.startOriginalStreamDownload(DetailActivity.this, dlTitle, directUrl));
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(DetailActivity.this, "Sign error: " + e.getMessage(), Toast.LENGTH_SHORT).show());
            }
        });
    }

    private LinearLayout createUnderlinedTab(String label, boolean selected, View.OnClickListener onClick) {
        LinearLayout tab = new LinearLayout(this);
        tab.setOrientation(LinearLayout.VERTICAL);
        tab.setGravity(Gravity.CENTER_HORIZONTAL);
        tab.setFocusable(true);
        tab.setFocusableInTouchMode(false);
        tab.setClickable(true);
        tab.setPadding(UiHelper.dp(this, 4), UiHelper.dp(this, 4), UiHelper.dp(this, 4), UiHelper.dp(this, 4));
        tab.setBackgroundColor(Color.TRANSPARENT);

        TextView tv = new TextView(this);
        tv.setTag("tab_text");
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setShadowLayer(4f, 0f, 1f, Color.parseColor("#CC000000"));
        tab.addView(tv);

        tv.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        int lineW = Math.max(UiHelper.dp(this, 44), tv.getMeasuredWidth() + UiHelper.dp(this, 4));
        View line = new View(this);
        line.setTag("tab_line");
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(lineW, UiHelper.dp(this, 2));
        llp.setMargins(0, UiHelper.dp(this, 4), 0, 0);
        tab.addView(line, llp);

        setUnderlinedTabSelected(tab, selected);
        tab.setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus) {
                GradientDrawable fg = new GradientDrawable();
                fg.setColor(Color.parseColor("#1AFFFFFF"));
                fg.setCornerRadius(UiHelper.dp(this, 6));
                fg.setStroke(UiHelper.dp(this, 1), Color.WHITE);
                tab.setBackground(fg);
            } else {
                tab.setBackgroundColor(Color.TRANSPARENT);
            }
        });
        tab.setOnClickListener(onClick);
        return tab;
    }

    private void setUnderlinedTabSelected(View tab, boolean selected) {
        if (tab == null) return;
        tab.setSelected(selected);
        View tv = tab.findViewWithTag("tab_text");
        View line = tab.findViewWithTag("tab_line");
        if (tv instanceof TextView) {
            ((TextView) tv).setTextColor(selected ? Color.WHITE : Color.parseColor("#99FFFFFF"));
            ((TextView) tv).setTypeface(selected ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        }
        if (line != null) {
            line.setBackgroundColor(selected ? Color.parseColor("#E50914") : Color.TRANSPARENT);
        }
    }

    private void switchDetailTab(int tabIdx) {
        activeDetailTab = tabIdx;
        if (overviewTabBox != null) overviewTabBox.setVisibility(tabIdx == 0 ? View.VISIBLE : View.GONE);
        if (episodesTabBox != null) episodesTabBox.setVisibility(tabIdx == 1 ? View.VISIBLE : View.GONE);
        setUnderlinedTabSelected(tabOverviewBtn, tabIdx == 0);
        setUnderlinedTabSelected(tabEpisodesBtn, tabIdx == 1);
    }

    private void sendTrailerCommand(String cmd) {
        if (trailerWebView == null) return;
        String js = "(function(){var f=document.querySelector('iframe');if(f&&f.contentWindow){f.contentWindow.postMessage("
                + "JSON.stringify({event:'command',func:'" + cmd + "',args:[]}),'*');}})();";
        try {
            trailerWebView.evaluateJavascript(js, null);
        } catch (Throwable ignored) {}
    }

    private void startBackgroundTrailer(String youtubeKey) {
        if (outerRoot == null || TextUtils.isEmpty(youtubeKey) || isFinishing()) return;
        try {
            activeTrailerKey = youtubeKey;
            trailerPaused = false;
            boolean isNew = (trailerWebView == null);
            if (isNew) {
                trailerWebView = new android.webkit.WebView(this);
                trailerWebView.setBackgroundColor(Color.BLACK);
                trailerWebView.setAlpha(0f);
                trailerWebView.setFocusable(false);
                trailerWebView.setFocusableInTouchMode(false);
                trailerWebView.setOnTouchListener((v, e) -> true);
                android.webkit.WebSettings ws = trailerWebView.getSettings();
                ws.setJavaScriptEnabled(true);
                ws.setDomStorageEnabled(true);
                ws.setMediaPlaybackRequiresUserGesture(false);
                ws.setLoadWithOverviewMode(true);
                ws.setUseWideViewPort(true);
                ws.setSupportZoom(false);
                ws.setBuiltInZoomControls(false);
                ws.setCacheMode(android.webkit.WebSettings.LOAD_DEFAULT);
                trailerWebView.setWebViewClient(new android.webkit.WebViewClient() {
                    @Override
                    public void onPageFinished(android.webkit.WebView view, String url) {
                        if ("about:blank".equals(url)) return;
                        heroHandler.postDelayed(() -> {
                            if (trailerWebView == view && !isFinishing() && view.getVisibility() == View.VISIBLE) {
                                view.animate().alpha(1f).setDuration(260).start();
                                if (heroWrap != null) heroWrap.setVisibility(View.GONE);
                                if (posterFrameRef != null && !UiHelper.isCompactPortrait(DetailActivity.this)) posterFrameRef.setVisibility(View.GONE);
                            }
                        }, 500L);
                    }
                    @Override
                    public void onReceivedError(android.webkit.WebView view, int errorCode, String description, String failingUrl) {
                        stopBackgroundTrailer();
                    }
                });
                int insertIdx = Math.min(1, outerRoot.getChildCount());
                outerRoot.addView(trailerWebView, insertIdx, new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

                if (UiHelper.isCompactPortrait(this) && trailerScrim == null) {
                    trailerScrim = new View(this);
                    GradientDrawable tScrim = new GradientDrawable(
                            GradientDrawable.Orientation.TOP_BOTTOM,
                            new int[]{Color.parseColor("#B80A0708"), Color.parseColor("#800A0708"), Color.parseColor("#EE0A0708")}
                    );
                    trailerScrim.setBackground(tScrim);
                    outerRoot.addView(trailerScrim, insertIdx + 1, new FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
                }
            } else {
                trailerWebView.setVisibility(View.VISIBLE);
                trailerWebView.onResume();
            }

            if (btnTrailerMute == null) {
                trailerMuted = false;
                btnTrailerMute = UiHelper.createPillButton(this, "");
                btnTrailerMute.setPadding(UiHelper.dp(this, 12), UiHelper.dp(this, 10), UiHelper.dp(this, 12), UiHelper.dp(this, 10));
                btnTrailerMute.setOnClickListener(v -> toggleTrailerMute());
                FrameLayout.LayoutParams mlp = new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                        Gravity.TOP | Gravity.END);
                mlp.setMargins(0, UiHelper.dp(this, 18), UiHelper.dp(this, 18), 0);
                outerRoot.addView(btnTrailerMute, mlp);
            }
            PlayerIcons.setIconOnly(btnTrailerMute, trailerMuted ? PlayerIcons.MUTE : PlayerIcons.AUDIO, 20,
                    trailerMuted ? Color.WHITE : PlayerIcons.ICON_LIGHT_RED);
            btnTrailerMute.setVisibility(View.VISIBLE);

            if (btnTrailerPlayPause == null) {
                btnTrailerPlayPause = UiHelper.createPillButton(this, "");
                btnTrailerPlayPause.setPadding(UiHelper.dp(this, 12), UiHelper.dp(this, 10), UiHelper.dp(this, 12), UiHelper.dp(this, 10));
                btnTrailerPlayPause.setOnClickListener(v -> toggleTrailerPlayPause());
                FrameLayout.LayoutParams pplp = new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                        Gravity.TOP | Gravity.END);
                pplp.setMargins(0, UiHelper.dp(this, 18), UiHelper.dp(this, 68), 0);
                outerRoot.addView(btnTrailerPlayPause, pplp);
            }
            PlayerIcons.setIconOnly(btnTrailerPlayPause, PlayerIcons.PAUSE, 20, Color.WHITE);
            btnTrailerPlayPause.setVisibility(trailerExpanded ? View.VISIBLE : View.GONE);

            String html = "<!DOCTYPE html><html><body style='margin:0;padding:0;background:#000;overflow:hidden;'>"
                    + "<iframe style='position:fixed;top:50%;left:50%;width:100vw;height:56.25vw;"
                    + "min-width:177.78vh;min-height:100vh;transform:translate(-50%,-50%);border:0;pointer-events:none;' "
                    + "src='https://www.youtube-nocookie.com/embed/" + youtubeKey
                    + "?enablejsapi=1&origin=https://api.example.com&autoplay=1&mute=" + (trailerMuted ? "1" : "0") + "&controls=0&loop=1&playlist=" + youtubeKey
                    + "&playsinline=1&rel=0&modestbranding=1' allow='autoplay; encrypted-media'></iframe>"
                    + "</body></html>";
            trailerWebView.loadDataWithBaseURL("https://api.example.com", html, "text/html", "utf-8", null);
        } catch (Throwable ignored) {}
    }

    private void toggleTrailerPlayPause() {
        trailerPaused = !trailerPaused;
        if (btnTrailerPlayPause != null) {
            PlayerIcons.setIconOnly(btnTrailerPlayPause, trailerPaused ? PlayerIcons.PLAY : PlayerIcons.PAUSE, 20, Color.WHITE);
        }
        if (trailerWebView != null) {
            String cmd = trailerPaused
                    ? "{\"event\":\"command\",\"func\":\"pauseVideo\",\"args\":\"\"}"
                    : "{\"event\":\"command\",\"func\":\"playVideo\",\"args\":\"\"}";
            String js = "(function(){var f=document.querySelector('iframe');if(f&&f.contentWindow){f.contentWindow.postMessage('"
                    + cmd + "','*');}})();";
            try {
                trailerWebView.evaluateJavascript(js, null);
            } catch (Throwable ignored) {}
        }
    }

    private void toggleTrailerMute() {
        setTrailerMuted(!trailerMuted);
    }

    private void setTrailerMuted(boolean mute) {
        trailerMuted = mute;
        if (btnTrailerMute != null) {
            PlayerIcons.setIconOnly(btnTrailerMute, mute ? PlayerIcons.MUTE : PlayerIcons.AUDIO, 18,
                    mute ? Color.WHITE : PlayerIcons.ICON_LIGHT_RED);
        }
        if (trailerWebView != null) {
            String cmd = mute
                    ? "{\"event\":\"command\",\"func\":\"mute\",\"args\":\"\"}"
                    : "{\"event\":\"command\",\"func\":\"unMute\",\"args\":\"\"}";
            String js = "(function(){var f=document.querySelector('iframe');if(f&&f.contentWindow){f.contentWindow.postMessage('"
                    + cmd + "','*');"
                    + (mute ? "" : "f.contentWindow.postMessage('{\"event\":\"command\",\"func\":\"setVolume\",\"args\":[100]}','*');")
                    + "}})();";
            try {
                trailerWebView.evaluateJavascript(js, null);
            } catch (Throwable ignored) {}
        }
    }

    private void setTrailerExpanded(boolean expand) {
        if (mainContentView == null || (trailerWebView == null && heroWrap == null)) return;
        if (trailerExpanded == expand) return;
        trailerExpanded = expand;
        int screenH = getResources().getDisplayMetrics().heightPixels;
        if (expand) {
            mainContentView.animate().translationY(screenH * 0.80f).setDuration(260).start();
            if (trailerWebView != null) trailerWebView.animate().alpha(1.0f).setDuration(260).start();
            if (trailerScrim != null) trailerScrim.animate().alpha(0.15f).setDuration(260).start();
            if (heroScrim != null) heroScrim.animate().alpha(0.15f).setDuration(260).start();
            if (leftScrim != null) leftScrim.animate().alpha(0.15f).setDuration(260).start();
            if (btnTrailerPlayPause != null && trailerWebView != null) btnTrailerPlayPause.setVisibility(View.VISIBLE);
        } else {
            mainContentView.animate().translationY(0f).setDuration(240).start();
            if (trailerWebView != null) trailerWebView.animate().alpha(1.0f).setDuration(240).start();
            if (trailerScrim != null) trailerScrim.animate().alpha(1.0f).setDuration(240).start();
            if (heroScrim != null) heroScrim.animate().alpha(1.0f).setDuration(240).start();
            if (leftScrim != null) leftScrim.animate().alpha(1.0f).setDuration(240).start();
            if (btnTrailerPlayPause != null) btnTrailerPlayPause.setVisibility(View.GONE);
        }
    }

    @Override
    public boolean dispatchTouchEvent(android.view.MotionEvent ev) {
        if (mainContentView != null && (trailerWebView != null || heroWrap != null)) {
            int action = ev.getActionMasked();
            if (action == android.view.MotionEvent.ACTION_DOWN) {
                touchDownY = ev.getRawY();
                touchSwipedTrailer = false;
            } else if (action == android.view.MotionEvent.ACTION_MOVE) {
                float dy = ev.getRawY() - touchDownY;
                if (!trailerExpanded && (mainScrollView == null || mainScrollView.getScrollY() <= 0) && dy > UiHelper.dp(this, 60)) {
                    touchSwipedTrailer = true;
                    setTrailerExpanded(true);
                    return true;
                } else if (trailerExpanded && dy < -UiHelper.dp(this, 45)) {
                    touchSwipedTrailer = true;
                    setTrailerExpanded(false);
                    return true;
                }
            } else if ((action == android.view.MotionEvent.ACTION_UP || action == android.view.MotionEvent.ACTION_CANCEL) && touchSwipedTrailer) {
                touchSwipedTrailer = false;
                return true;
            }
        }
        return super.dispatchTouchEvent(ev);
    }

    @Override
    public boolean onKeyDown(int keyCode, android.view.KeyEvent event) {
        if (keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP && trailerWebView != null && trailerMuted) {
            setTrailerMuted(false);
        } else if (keyCode == android.view.KeyEvent.KEYCODE_VOLUME_DOWN && trailerWebView != null && !trailerMuted) {
            setTrailerMuted(true);
        } else if ((keyCode == android.view.KeyEvent.KEYCODE_VOLUME_MUTE || keyCode == android.view.KeyEvent.KEYCODE_MUTE) && trailerWebView != null) {
            toggleTrailerMute();
            return true;
        } else if (keyCode == android.view.KeyEvent.KEYCODE_DPAD_UP && !trailerExpanded && (trailerWebView != null || heroWrap != null)) {
            if (mainScrollView == null || mainScrollView.getScrollY() <= 0) {
                View focused = getCurrentFocus();
                View nextUp = focused != null ? focused.focusSearch(View.FOCUS_UP) : null;
                if (nextUp == null) {
                    setTrailerExpanded(true);
                    return true;
                }
            }
        } else if ((keyCode == android.view.KeyEvent.KEYCODE_DPAD_DOWN || keyCode == android.view.KeyEvent.KEYCODE_BACK) && trailerExpanded) {
            setTrailerExpanded(false);
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    private void stopBackgroundTrailer() {
        if (btnTrailerPlayPause != null) {
            try {
                if (outerRoot != null) outerRoot.removeView(btnTrailerPlayPause);
            } catch (Throwable ignored) {}
            btnTrailerPlayPause = null;
        }
        if (heroWrap != null) {
            heroWrap.setVisibility(View.VISIBLE);
        }
        if (btnTrailerMute != null) {
            try {
                if (outerRoot != null) outerRoot.removeView(btnTrailerMute);
            } catch (Throwable ignored) {}
            btnTrailerMute = null;
        }
        if (trailerScrim != null) {
            try {
                if (outerRoot != null) outerRoot.removeView(trailerScrim);
            } catch (Throwable ignored) {}
            trailerScrim = null;
        }
        if (trailerWebView != null) {
            try {
                trailerWebView.onPause();
                trailerWebView.loadUrl("about:blank");
                if (outerRoot != null) outerRoot.removeView(trailerWebView);
                if (heroWrap != null) heroWrap.removeView(trailerWebView);
                trailerWebView.destroy();
            } catch (Throwable ignored) {}
            trailerWebView = null;
        }
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (newConfig.orientation != lastOrientation) {
            lastOrientation = newConfig.orientation;
            stopBackgroundTrailer();
            recreate();
            return;
        }
        if (heroWrap == null) return;
        boolean phone = !UiHelper.isTv(this);
        int screenW = getResources().getDisplayMetrics().widthPixels;
        int screenH = getResources().getDisplayMetrics().heightPixels;
        int heroW = phone ? screenW : Math.round(screenW * 0.65f);
        int heroH = phone ? Math.max(UiHelper.dp(this, 200), screenH / 2) : Math.round(screenH * 0.65f);
        heroSlideW = heroW;

        heroWrap.setLayoutParams(new FrameLayout.LayoutParams(heroW, heroH, phone ? (Gravity.TOP | Gravity.CENTER_HORIZONTAL) : (Gravity.TOP | Gravity.END)));
        if (heroScroll != null) heroScroll.setLayoutParams(new FrameLayout.LayoutParams(heroW, heroH));
        if (heroScrim != null) heroScrim.setLayoutParams(new FrameLayout.LayoutParams(heroW, heroH));
        if (leftScrim != null) leftScrim.setLayoutParams(new FrameLayout.LayoutParams(heroW, heroH));
        if (trailerWebView != null) trailerWebView.setLayoutParams(new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        if (heroRow != null) {
            for (int i = 0; i < heroRow.getChildCount(); i++) {
                View child = heroRow.getChildAt(i);
                if (child instanceof ImageView) {
                    child.setLayoutParams(new LinearLayout.LayoutParams(heroSlideW, heroH));
                    applyTopBiasCrop((ImageView) child);
                }
            }
        }
    }

    @Override
    protected void onPause() {
        if (pendingTrailerStart != null) {
            heroHandler.removeCallbacks(pendingTrailerStart);
            pendingTrailerStart = null;
        }
        if (trailerWebView != null) {
            try {
                if (!trailerPaused) {
                    sendTrailerCommand("pauseVideo");
                }
                trailerWebView.onPause();
            } catch (Throwable ignored) {}
        }
        super.onPause();
    }

    @Override
    public void onBackPressed() {
        if (pendingTrailerStart != null) {
            heroHandler.removeCallbacks(pendingTrailerStart);
            pendingTrailerStart = null;
        }
        stopBackgroundTrailer();
        new Thread(() -> {
            try { TorrServerManager.get().stopEngineIfNotDownloading(); } catch (Throwable ignored) {}
        }).start();
        finish();
        overridePendingTransition(0, 0);
    }

    @Override
    protected void onDestroy() {
        if (volumeReceiver != null) {
            try { unregisterReceiver(volumeReceiver); } catch (Throwable ignored) {}
            volumeReceiver = null;
        }
        if (pendingTrailerStart != null) {
            heroHandler.removeCallbacks(pendingTrailerStart);
            pendingTrailerStart = null;
        }
        heroHandler.removeCallbacks(heroScrollTask);
        stopBackgroundTrailer();
        trailerBg.shutdownNow();
        bg.shutdownNow();
        TorrServerManager.get().stopEngineIfNotDownloading();
        super.onDestroy();
    }
}
