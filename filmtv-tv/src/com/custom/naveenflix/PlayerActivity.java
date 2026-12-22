package com.custom.naveenflix;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.SensorManager;
import android.media.AudioManager;
import android.media.MediaFormat;
import android.media.MediaPlayer;
import android.media.PlaybackParams;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.Log;
import android.util.TypedValue;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.OrientationEventListener;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Fullscreen 1280x720 landscape MediaPlayer activity backed by the local PPHLS HTTP proxy.
 */
public class PlayerActivity extends Activity implements SurfaceHolder.Callback {
    private static final String TAG = "FilmPlayer";
    private final Handler handler = new Handler(Looper.getMainLooper());

    private SurfaceView surfaceView;
    private SurfaceHolder surfaceHolder;
    private MediaPlayer player;
    private ViewGroup root;
    private FrameLayout videoContainer;
    private ScrollView portraitBottomScroll;
    private LinearLayout portraitBottomBox;
    private LinearLayout portraitEpisodesList;
    private FrameLayout subOverlay;
    private LinearLayout osdOverlay;
    private TextView tvTitle, tvTime, btnPlayPause, btnAudio, btnSub, btnZoom, btnPrevEp, btnNextEp, btnRotate;
    private TextView btnSettingsTop, btnSettingsBottom;
    private TextView btnEpisodes, btnDownload;
    private TextView btnPortraitPlay, btnPortraitPrev, btnPortraitNext;
    private TextView btnSeekNextEp, btnSeekFullscreen;
    private boolean suppressAutoPlayOnPrepare = false;
    private TextView subtitleView;
    private SeekBar seekBar;
    private boolean isLandscape = false;
    private ProgressBar bufferingSpinner;
    private FrameLayout dedicatedLoaderOverlay;
    private ProgressBar pbPreloadChunk;
    private TextView tvLoaderStats;
    private TextView tvLoaderTitle;
    private String currentSubPath = "";
    private String currentSubName = "";
    private ArrayList<String> epOverviews;
    private String vodDesc = "";
    private int torrRetryCount = 0;

    private ArrayList<String> urls;
    private ArrayList<String> originalCdnUrls;
    private ArrayList<String> names;
    private ArrayList<String> epTitles;
    private ArrayList<String> epPics;
    private int epIndex = 0;
    private int vodId = 0;
    private String vodTitle = "", vodPic = "", vodYear = "", vodScore = "", vodLang = "";
    private int vodAudioType = 0;
    private long initialResumeMs = -1L;
    private long pendingSeekMs = 0L;
    private boolean seekSettled = true;
    private long lastDbSaveAtMs = 0L;
    private final ExecutorService dbExec = Executors.newSingleThreadExecutor();

    private int seasonNum = 1;
    private boolean isSeries = false;
    private TorrentStreamItem currentTorrentItem = null;
    private boolean isTorrentMode = false;
    private OrientationEventListener orientationEventListener = null;

    private Dialog activeSubDialog = null;
    private Dialog activeAudioDialog = null;
    private Dialog activeOptionsDialog = null;
    private Dialog activeDownloadDialog = null;

    private float zoomScaleX = 1.0f;
    private float zoomScaleY = 1.0f;
    private boolean isLinkedZoom = true;

    private boolean surfaceReady = false;
    private boolean isPrepared = false;
    private boolean fillScreen = false;
    private int videoW = 0, videoH = 0;

    private final List<Integer> audioTrackIndices = new ArrayList<Integer>();
    private final List<String> audioTrackLabels = new ArrayList<String>();
    private int audioChoice = -1;

    private final List<Integer> subTrackIndices = new ArrayList<Integer>();
    private final List<String> subTrackLabels = new ArrayList<String>();
    private int subChoice = -1;

    private final ExecutorService subExec = Executors.newSingleThreadExecutor();
    private volatile List<OpenSubHelper.Cue> activeOpenSubCues = null;
    private volatile String embeddedSubText = "";
    private volatile String subPreviewText = "";
    private volatile long subPreviewUntilMs = 0L;
    private List<OpenSubHelper.SubItem> cachedOpenSubs = null;
    private int cachedOpenSubEp = -1;
    private long subOffsetMs = 0L;
    private int subTextSizeOption = 1;
    private int intentEpisodeNum = -1;
    private String intentEpTitle = "";

    private LinearLayout osdTop;
    private LinearLayout osdBottom;
    private LinearLayout seekRow;
    private HorizontalScrollView btnScroll;
    private TextView seekHud;
    private TextView btnSkipSegment;
    private SkipTimesApi.SkipSegments activeSkipSegments = null;
    private String activeSkipKey = "";
    private String dismissedSkipType = "";
    private String currentSkipType = "";
    private long currentSkipEndMs = -1L;
    private ImageView centerPauseHud;
    private boolean isSeeking = false;
    private boolean wasPlayingBeforeSeek = false;
    private final Runnable hideSeekHudTask = () -> {
        if (seekHud != null) seekHud.setVisibility(View.GONE);
    };

    private void showGestureHud(String text) {
        showSeekHudAtSide(text, 0);
    }

    private void showSeekHudAtSide(String text, int dir) {
        if (seekHud == null) return;
        int cw = (videoContainer != null && videoContainer.getWidth() > 0)
                ? videoContainer.getWidth() : getResources().getDisplayMetrics().widthPixels;
        int sideMargin = Math.max(UiHelper.dp(this, 44), Math.round(cw * 0.16f));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (dir > 0) {
            lp.gravity = Gravity.RIGHT | Gravity.CENTER_VERTICAL;
            lp.setMargins(0, 0, sideMargin, 0);
        } else if (dir < 0) {
            lp.gravity = Gravity.LEFT | Gravity.CENTER_VERTICAL;
            lp.setMargins(sideMargin, 0, 0, 0);
        } else {
            lp.gravity = Gravity.CENTER;
            lp.setMargins(0, 0, 0, 0);
        }
        seekHud.setLayoutParams(lp);
        seekHud.setText(text);
        seekHud.setVisibility(View.VISIBLE);
        seekHud.bringToFront();
        handler.removeCallbacks(hideSeekHudTask);
        handler.postDelayed(hideSeekHudTask, 750);
    }

    private void updateCenterPauseHud() {
        if (centerPauseHud == null) return;
        boolean paused = isPrepared && player != null && !player.isPlaying();
        boolean mobileOsd = !UiHelper.isTv(this) && isFullOsdShowing() && isPrepared;
        boolean show = !isSeeking && (paused || mobileOsd);
        if (show) {
            int sz = UiHelper.isTv(this) ? 54 : 44;
            centerPauseHud.setImageDrawable(PlayerIcons.create(
                    this, paused ? PlayerIcons.PLAY : PlayerIcons.PAUSE, sz, Color.parseColor("#E6FF8A8A")));
            centerPauseHud.setVisibility(View.VISIBLE);
            centerPauseHud.bringToFront();
        } else {
            centerPauseHud.setVisibility(View.GONE);
        }
    }

    private void setPlayPauseBtnState(boolean playing) {
        if (btnPlayPause != null) {
            android.graphics.drawable.Drawable d = PlayerIcons.create(
                    this, playing ? PlayerIcons.PAUSE : PlayerIcons.PLAY, 18,
                    Color.parseColor(btnPlayPause.isFocused() ? "#FFFFFF" : "#FF9E9E"));
            btnPlayPause.setTag(d);
            btnPlayPause.setCompoundDrawablesWithIntrinsicBounds(d, null, null, null);
        }
        if (btnPortraitPlay != null) {
            btnPortraitPlay.setText(playing ? "\u23F8" : "\u25B6");
        }
    }

    // Touch gesture modes and state
    private static final int MODE_NONE = 0;
    private static final int MODE_SEEK = 1;
    private static final int MODE_BRIGHTNESS = 2;
    private static final int MODE_VOLUME = 3;

    private GestureDetector gestureDetector;
    private int touchSlop = 20;
    private int gestureMode = MODE_NONE;
    private float gestureStartBrightness = 0.5f;
    private int gestureStartVolume = 0;
    private int gestureMaxVolume = 15;
    private long seekStartPosMs = 0L;

    private long lastDoubleTapTime = 0L;
    private int doubleTapAccumSec = 0;
    private int lastDoubleTapDir = 0;
    private final Runnable clearSeekingSafetyTask = () -> {
        isSeeking = false;
        hasPendingSeek = false;
    };
    private final Runnable commitSeekTask = new Runnable() {
        @Override
        public void run() {
            if (!isPrepared || player == null || !hasPendingSeek || virtualSeekPosMs < 0) {
                hasPendingSeek = false;
                isSeeking = false;
                return;
            }
            int dur = player.getDuration();
            int target = (int) Math.max(0, Math.min(dur > 0 ? dur : Integer.MAX_VALUE, virtualSeekPosMs));
            hasPendingSeek = false;
            lastCommittedSeekPosMs = target;
            virtualSeekPosMs = -1L;
            sessionBasePosMs = -1L;
            suppressProgressSyncUntilMs = SystemClock.elapsedRealtime() + 1800L;
            Log.i("NaveenFlix", "SEEK_COMMIT target=" + target + " dur=" + dur);
            try {
                player.seekTo(target);
                seekSettled = true;
                saveProgressRecord(target, dur, true);
                if (wasPlayingBeforeSeek && !player.isPlaying()) {
                    player.start();
                    setPlayPauseBtnState(true);
                }
                updateCenterPauseHud();
                resetHideTimer();
            } catch (Throwable t) {
                Log.w("NaveenFlix", "SEEK_COMMIT err=" + t.getMessage());
            }
            isSeeking = false;
            handler.removeCallbacks(clearSeekingSafetyTask);
            handler.removeCallbacks(hideSeekHudTask);
            handler.postDelayed(hideSeekHudTask, 500);
        }
    };
    private final Runnable hideQuickSeekTask = () -> {
        if (osdOverlay != null && (btnScroll == null || btnScroll.getVisibility() != View.VISIBLE)) {
            setOsdVisible(false);
        }
        if (seekHud != null) {
            seekHud.setVisibility(View.GONE);
        }
        isSeeking = false;
        hasPendingSeek = false;
        sessionBasePosMs = -1L;
        virtualSeekPosMs = -1L;
        lastCommittedSeekPosMs = -1L;
        lastDpadSeekTime = 0L;
        dpadTapStreak = 0;
        seekSessionStartTimeMs = 0L;
        updateCenterPauseHud();
    };
    private long seekSessionStartTimeMs = 0L;
    private long lastDpadSeekTime = 0L;
    private int lastDpadSeekDir = 0;
    private int dpadTapStreak = 0;
    private long sessionBasePosMs = -1L;
    private long virtualSeekPosMs = -1L;
    private long lastCommittedSeekPosMs = -1L;
    private boolean hasPendingSeek = false;
    private long lastBackPressMs = 0L;
    private int cdnRetryCount = 0;
    private long estimatedDurationMs = 0L;
    private long suppressProgressSyncUntilMs = 0L;
    private final Runnable loadTimeoutTask = () -> {
        if (!isPrepared && !isFinishing()) {
            String curRef = (urls != null && epIndex >= 0 && epIndex < urls.size()) ? urls.get(epIndex) : "";
            String info = "vodId=" + vodId + " ep=" + epIndex + " cdnRetries=" + cdnRetryCount
                    + " torr=" + isTorrentMode + " ref=" + (curRef != null ? curRef : "");
            String reason = isTorrentMode ? "not_loaded_after_40s" : "not_loaded_after_15s";
            Log.w("NaveenFlix", "VIDEO_LOAD_TIMEOUT " + reason + " " + info);
            TelemetryManager.get().reportVideoLoadFailure(
                    PlayerActivity.this, vodTitle, vodId, epIndex, info, reason);
        }
    };

    private final Runnable torrPollTask = new Runnable() {
        @Override
        public void run() {
            if (!isTorrentMode || isPrepared || isFinishing()) return;
            if (currentTorrentItem != null && !TextUtils.isEmpty(currentTorrentItem.infoHash)) {
                TorrServerManager.get().getTorrentStats(currentTorrentItem.infoHash, stats -> {
                    if (stats != null && !isPrepared) {
                        runOnUiThread(() -> {
                            if (dedicatedLoaderOverlay != null) {
                                dedicatedLoaderOverlay.setVisibility(View.VISIBLE);
                                String qStr = (currentTorrentItem != null && !TextUtils.isEmpty(currentTorrentItem.quality)) ? (" [" + currentTorrentItem.quality + "]") : "";
                                if (tvLoaderTitle != null) tvLoaderTitle.setText("Buffering High-Speed Stream" + qStr);
                                if (pbPreloadChunk != null) {
                                    pbPreloadChunk.setProgress(Math.max(stats.preloadPercent, 2));
                                }
                                String speed = stats.downloadSpeed > 0 ? (String.format(Locale.US, "%.1f MB/s", stats.downloadSpeed / (1024f * 1024f))) : "0 KB/s";
                                if (tvLoaderStats != null) {
                                    tvLoaderStats.setText(stats.activePeers + " peers  •  " + speed + "  •  " + stats.preloadPercent + "% chunk ready");
                                }
                            }
                            if (stats.totalBytes > 0 && stats.loadedBytes > 0 && seekBar != null) {
                                int secProg = (int) Math.min(1000L, (stats.loadedBytes * 1000L) / stats.totalBytes);
                                seekBar.setSecondaryProgress(secProg);
                            }
                        });
                    }
                });
            }
            handler.postDelayed(this, 1000);
        }
    };

    private final Runnable hideOsdTask = () -> setOsdVisible(false);
    private final Runnable tickTask = new Runnable() {
        @Override
        public void run() {
            updateProgressUi();
            handler.postDelayed(this, activeOpenSubCues != null ? 250 : 500);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        boolean tv = UiHelper.isTv(this);
        isLandscape = tv || getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        boolean autoRotate = false;
        try {
            autoRotate = Settings.System.getInt(getContentResolver(), Settings.System.ACCELEROMETER_ROTATION, 0) == 1;
        } catch (Throwable ignored) {}

        if (tv) {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
        } else {
            setRequestedOrientation(autoRotate ? ActivityInfo.SCREEN_ORIENTATION_USER : ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        urls = getIntent().getStringArrayListExtra("urls");
        originalCdnUrls = (urls != null) ? new ArrayList<>(urls) : new ArrayList<>();
        names = getIntent().getStringArrayListExtra("names");
        epTitles = getIntent().getStringArrayListExtra("ep_titles");
        epPics = getIntent().getStringArrayListExtra("ep_pics");
        epOverviews = getIntent().getStringArrayListExtra("ep_overviews");
        epIndex = getIntent().getIntExtra("index", getIntent().getIntExtra("ep_index", 0));
        intentEpisodeNum = getIntent().getIntExtra("episode_num", -1);
        intentEpTitle = getIntent().getStringExtra("ep_title");
        vodId = getIntent().getIntExtra("vod_id", 0);
        vodTitle = getIntent().getStringExtra("title");
        vodPic = getIntent().getStringExtra("pic");
        vodYear = getIntent().getStringExtra("year");
        vodScore = getIntent().getStringExtra("score");
        vodLang = getIntent().getStringExtra("lang");
        vodDesc = getIntent().getStringExtra("desc");
        if (TextUtils.isEmpty(vodDesc)) vodDesc = getIntent().getStringExtra("overview");
        vodAudioType = getIntent().getIntExtra("audio_type", 0);
        initialResumeMs = getIntent().getLongExtra("resume_ms", -1L);
        seasonNum = getIntent().getIntExtra("season_num", 1);
        isSeries = getIntent().getBooleanExtra("is_series", (urls != null && urls.size() > 1));
        currentTorrentItem = (TorrentStreamItem) getIntent().getSerializableExtra("torrent_item");
        if (currentTorrentItem != null || (urls != null && epIndex >= 0 && epIndex < urls.size() && urls.get(epIndex) != null && urls.get(epIndex).contains("127.0.0.1:8090"))) {
            isTorrentMode = true;
        }

        if (!tv) {
            orientationEventListener = new OrientationEventListener(this, SensorManager.SENSOR_DELAY_NORMAL) {
                @Override
                public void onOrientationChanged(int orientation) {
                    if (orientation == ORIENTATION_UNKNOWN) return;
                    try {
                        boolean sysAutoRotate = Settings.System.getInt(getContentResolver(), Settings.System.ACCELEROMETER_ROTATION, 0) == 1;
                        if (!sysAutoRotate) return;
                        if ((orientation >= 65 && orientation <= 115) || (orientation >= 245 && orientation <= 295)) {
                            if (!isLandscape) {
                                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
                            }
                        } else if ((orientation >= 335 || orientation <= 25) || (orientation >= 155 && orientation <= 205)) {
                            if (isLandscape) {
                                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT);
                            }
                        }
                    } catch (Throwable ignored) {}
                }
            };
            if (orientationEventListener.canDetectOrientation()) {
                orientationEventListener.enable();
            }
        }
        if ((urls == null || urls.isEmpty()) && getIntent().getStringExtra("url") != null) {
            urls = new ArrayList<String>();
            urls.add(getIntent().getStringExtra("url"));
            names = new ArrayList<String>();
            String nm = getIntent().getStringExtra("name");
            names.add(nm != null ? nm : "Playing");
        }
        if ((urls == null || urls.isEmpty()) && vodId <= 0) {
            finish();
            return;
        }

        LinearLayout mainRoot = new LinearLayout(this);
        mainRoot.setOrientation(LinearLayout.VERTICAL);
        mainRoot.setBackgroundColor(Color.parseColor("#0A0708"));

        videoContainer = new FrameLayout(this);
        videoContainer.setBackgroundColor(Color.BLACK);
        videoContainer.setClickable(true);
        videoContainer.setFocusable(false);
        root = videoContainer;
        setupGestures();

        surfaceView = new SurfaceView(this);
        FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.CENTER);
        videoContainer.addView(surfaceView, slp);
        surfaceView.getHolder().addCallback(this);

        bufferingSpinner = new ProgressBar(this);
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                UiHelper.dp(this, 56), UiHelper.dp(this, 56), Gravity.CENTER);
        videoContainer.addView(bufferingSpinner, blp);

        dedicatedLoaderOverlay = new FrameLayout(this);
        dedicatedLoaderOverlay.setBackgroundColor(Color.parseColor("#B3000000"));
        dedicatedLoaderOverlay.setVisibility(View.GONE);

        LinearLayout loaderCard = new LinearLayout(this);
        loaderCard.setOrientation(LinearLayout.VERTICAL);
        loaderCard.setGravity(Gravity.CENTER);
        loaderCard.setPadding(UiHelper.dp(this, 20), UiHelper.dp(this, 12), UiHelper.dp(this, 20), UiHelper.dp(this, 12));
        GradientDrawable lbg = new GradientDrawable();
        lbg.setColor(Color.parseColor("#E6121013"));
        lbg.setCornerRadius(UiHelper.dp(this, 14));
        lbg.setStroke(UiHelper.dp(this, 1), Color.parseColor("#3B1D22"));
        loaderCard.setBackground(lbg);

        ProgressBar loaderSpinner = new ProgressBar(this);
        loaderCard.addView(loaderSpinner);

        tvLoaderTitle = new TextView(this);
        tvLoaderTitle.setText("Buffering High-Speed Stream...");
        tvLoaderTitle.setTextColor(Color.WHITE);
        tvLoaderTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        tvLoaderTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvLoaderTitle.setPadding(0, UiHelper.dp(this, 6), 0, UiHelper.dp(this, 6));
        loaderCard.addView(tvLoaderTitle);

        pbPreloadChunk = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        pbPreloadChunk.setMax(100);
        pbPreloadChunk.setProgress(0);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            pbPreloadChunk.setProgressTintList(ColorStateList.valueOf(Color.parseColor("#E50914")));
        }
        LinearLayout.LayoutParams pblp = new LinearLayout.LayoutParams(UiHelper.dp(this, 180), UiHelper.dp(this, 4));
        loaderCard.addView(pbPreloadChunk, pblp);

        tvLoaderStats = new TextView(this);
        tvLoaderStats.setText("Connecting to peers...");
        tvLoaderStats.setTextColor(Color.parseColor("#8E8E93"));
        tvLoaderStats.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        tvLoaderStats.setPadding(0, UiHelper.dp(this, 6), 0, 0);
        loaderCard.addView(tvLoaderStats);

        FrameLayout.LayoutParams dclp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        dedicatedLoaderOverlay.addView(loaderCard, dclp);
        videoContainer.addView(dedicatedLoaderOverlay, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        buildOsd();
        FrameLayout.LayoutParams olp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT);
        videoContainer.addView(osdOverlay, olp);

        subOverlay = new FrameLayout(this);
        subOverlay.setFocusable(false);
        subOverlay.setClickable(false);
        subtitleView = new TextView(this);
        subtitleView.setTextColor(Color.WHITE);
        subtitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, tv ? 19 : 15);
        subtitleView.setTypeface(Typeface.DEFAULT_BOLD);
        subtitleView.setGravity(Gravity.CENTER);
        subtitleView.setBackgroundColor(Color.parseColor("#CC000000"));
        subtitleView.setPadding(UiHelper.dp(this, 14), UiHelper.dp(this, 6), UiHelper.dp(this, 14), UiHelper.dp(this, 6));
        subtitleView.setShadowLayer(4f, 1f, 1f, Color.BLACK);
        subtitleView.setFocusable(false);
        subtitleView.setVisibility(View.INVISIBLE);
        FrameLayout.LayoutParams subLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        subLp.setMargins(UiHelper.dp(this, 24), 0, UiHelper.dp(this, 24), UiHelper.dp(this, 114));
        subOverlay.addView(subtitleView, subLp);
        videoContainer.addView(subOverlay, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        seekHud = new TextView(this);
        seekHud.setTextColor(Color.parseColor("#FFFF9E9E"));
        seekHud.setTextSize(TypedValue.COMPLEX_UNIT_SP, tv ? 38 : 30);
        seekHud.setTextScaleX(0.86f);
        seekHud.setScaleY(1.25f);
        seekHud.setTypeface(Typeface.DEFAULT_BOLD);
        seekHud.setGravity(Gravity.CENTER);
        seekHud.setShadowLayer(10f, 0f, 2f, Color.parseColor("#EE000000"));
        seekHud.setPadding(UiHelper.dp(this, 8), UiHelper.dp(this, 6), UiHelper.dp(this, 8), UiHelper.dp(this, 6));
        seekHud.setBackground(null);
        seekHud.setVisibility(View.GONE);
        seekHud.setFocusable(false);
        seekHud.setClickable(false);
        FrameLayout.LayoutParams hlp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER);
        videoContainer.addView(seekHud, hlp);

        btnSkipSegment = UiHelper.createPillButton(this, "Skip Intro");
        btnSkipSegment.setVisibility(View.GONE);
        btnSkipSegment.setPadding(UiHelper.dp(this, 16), UiHelper.dp(this, 10), UiHelper.dp(this, 16), UiHelper.dp(this, 10));
        btnSkipSegment.setTextSize(TypedValue.COMPLEX_UNIT_SP, tv ? 14 : 13);
        btnSkipSegment.setOnClickListener(v -> performSkipSegment());
        FrameLayout.LayoutParams skLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.END);
        skLp.setMargins(0, 0, UiHelper.dp(this, 24), UiHelper.dp(this, tv ? 96 : 74));
        videoContainer.addView(btnSkipSegment, skLp);

        centerPauseHud = new ImageView(this);
        centerPauseHud.setImageDrawable(PlayerIcons.create(this, PlayerIcons.PAUSE, tv ? 54 : 44, Color.parseColor("#E6FF8A8A")));
        int pad = UiHelper.dp(this, tv ? 8 : 12);
        centerPauseHud.setPadding(pad, pad, pad, pad);
        GradientDrawable cphBg = new GradientDrawable();
        cphBg.setShape(GradientDrawable.OVAL);
        cphBg.setColor(Color.parseColor("#66000000"));
        centerPauseHud.setBackground(cphBg);
        centerPauseHud.setVisibility(View.GONE);
        centerPauseHud.setFocusable(false);
        centerPauseHud.setClickable(!tv);
        if (!tv) {
            centerPauseHud.setOnClickListener(v -> togglePlayPause());
        }
        videoContainer.addView(centerPauseHud, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        mainRoot.addView(videoContainer);

        // Portrait Bottom View (YouTube Mobile style)
        portraitBottomScroll = new ScrollView(this);
        portraitBottomScroll.setBackgroundColor(Color.parseColor("#0A0708"));
        portraitBottomScroll.setVerticalScrollBarEnabled(false);
        LinearLayout.LayoutParams pslp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        portraitBottomScroll.setLayoutParams(pslp);

        portraitBottomBox = new LinearLayout(this);
        portraitBottomBox.setOrientation(LinearLayout.VERTICAL);
        portraitBottomBox.setPadding(UiHelper.dp(this, 16), UiHelper.dp(this, 14), UiHelper.dp(this, 16), UiHelper.dp(this, 24));
        portraitBottomScroll.addView(portraitBottomBox);

        mainRoot.addView(portraitBottomScroll);

        setContentView(mainRoot);
        updateLayoutForOrientation();
        buildPortraitBottomView();
        fetchEpisodeMetadataIfMissing();
    }

    private void buildOsd() {
        osdOverlay = new LinearLayout(this);
        osdOverlay.setOrientation(LinearLayout.VERTICAL);
        osdOverlay.setVisibility(View.VISIBLE);

        // Top transparent gradient scrim
        osdTop = new LinearLayout(this);
        GradientDrawable topScrim = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.parseColor("#CC000000"), Color.parseColor("#55000000"), Color.TRANSPARENT});
        osdTop.setBackground(topScrim);
        osdTop.setPadding(UiHelper.dp(this, 16), UiHelper.dp(this, 10), UiHelper.dp(this, 16), UiHelper.dp(this, 14));
        osdTop.setGravity(Gravity.CENTER_VERTICAL);

        TextView btnExit = addControlIconBtn(osdTop, PlayerIcons.BACK, "", false, v -> finish());

        tvTitle = new TextView(this);
        tvTitle.setTextColor(Color.WHITE);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvTitle.setShadowLayer(6f, 0f, 2f, Color.parseColor("#BB000000"));
        tvTitle.setPadding(UiHelper.dp(this, 10), 0, UiHelper.dp(this, 10), 0);
        tvTitle.setSingleLine(true);
        tvTitle.setEllipsize(TextUtils.TruncateAt.END);
        osdTop.addView(tvTitle, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        btnSettingsTop = addControlIconBtn(osdTop, PlayerIcons.SETTINGS, "", false, v -> showMoreOptionsMenu());
        if (UiHelper.isTv(this) || isLandscape) {
            btnSettingsTop.setVisibility(View.GONE);
        }

        btnRotate = new TextView(this);
        btnRotate.setVisibility(View.GONE);

        osdOverlay.addView(osdTop);

        // Middle transparent spacer (tap/swipe passes through to gesture handler)
        View osdSpacer = new View(this);
        osdSpacer.setFocusable(false);
        osdOverlay.addView(osdSpacer, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        // Bottom transparent gradient scrim
        osdBottom = new LinearLayout(this);
        osdBottom.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable botScrim = new GradientDrawable(
                GradientDrawable.Orientation.BOTTOM_TOP,
                new int[]{Color.parseColor("#D9000000"), Color.parseColor("#66000000"), Color.TRANSPARENT});
        osdBottom.setBackground(botScrim);
        osdBottom.setPadding(UiHelper.dp(this, 16), UiHelper.dp(this, 18), UiHelper.dp(this, 16), UiHelper.dp(this, UiHelper.isTv(this) ? 10 : 16));

        seekRow = new LinearLayout(this);
        seekRow.setOrientation(LinearLayout.HORIZONTAL);
        seekRow.setGravity(Gravity.CENTER_VERTICAL);
        seekRow.setPadding(UiHelper.dp(this, 6), UiHelper.dp(this, 6), UiHelper.dp(this, 6), UiHelper.dp(this, 6));

        seekBar = new SeekBar(this);
        seekBar.setMax(1000);
        seekBar.setFocusable(true);
        seekBar.setFocusableInTouchMode(false);
        seekBar.setKeyProgressIncrement(0);
        seekBar.setMaxHeight(UiHelper.dp(this, 2));
        seekBar.setMinimumHeight(UiHelper.dp(this, 2));
        final GradientDrawable focusedThumb = new GradientDrawable();
        focusedThumb.setShape(GradientDrawable.OVAL);
        focusedThumb.setColor(Color.parseColor("#E50914"));
        focusedThumb.setSize(UiHelper.dp(this, 12), UiHelper.dp(this, 12));
        final GradientDrawable hiddenThumb = new GradientDrawable();
        hiddenThumb.setShape(GradientDrawable.OVAL);
        hiddenThumb.setColor(Color.TRANSPARENT);
        hiddenThumb.setSize(UiHelper.dp(this, 1), UiHelper.dp(this, 1));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            seekBar.setSplitTrack(false);
        }
        final Runnable applySeekStyle = () -> {
            boolean foc = seekBar.isFocused();
            int trackPx = UiHelper.dp(this, foc ? 4 : 2);
            seekBar.setMaxHeight(trackPx);
            seekBar.setMinimumHeight(trackPx);
            int curProg = seekBar.getProgress();
            int curSec = seekBar.getSecondaryProgress();
            GradientDrawable bgTrack = new GradientDrawable();
            bgTrack.setColor(Color.parseColor("#44FFFFFF"));
            bgTrack.setCornerRadius(trackPx / 2f);
            GradientDrawable secTrack = new GradientDrawable();
            secTrack.setColor(Color.parseColor("#80FFFFFF"));
            secTrack.setCornerRadius(trackPx / 2f);
            GradientDrawable fgTrack = new GradientDrawable();
            fgTrack.setColor(Color.parseColor("#E50914"));
            fgTrack.setCornerRadius(trackPx / 2f);
            android.graphics.drawable.ClipDrawable secClip = new android.graphics.drawable.ClipDrawable(
                    secTrack, Gravity.START, android.graphics.drawable.ClipDrawable.HORIZONTAL);
            android.graphics.drawable.ClipDrawable fgClip = new android.graphics.drawable.ClipDrawable(
                    fgTrack, Gravity.START, android.graphics.drawable.ClipDrawable.HORIZONTAL);
            android.graphics.drawable.LayerDrawable layers = new android.graphics.drawable.LayerDrawable(
                    new android.graphics.drawable.Drawable[]{bgTrack, secClip, fgClip});
            layers.setId(0, android.R.id.background);
            layers.setId(1, android.R.id.secondaryProgress);
            layers.setId(2, android.R.id.progress);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                layers.setLayerHeight(0, trackPx);
                layers.setLayerHeight(1, trackPx);
                layers.setLayerHeight(2, trackPx);
                layers.setLayerGravity(0, Gravity.CENTER_VERTICAL);
                layers.setLayerGravity(1, Gravity.CENTER_VERTICAL);
                layers.setLayerGravity(2, Gravity.CENTER_VERTICAL);
            }
            seekBar.setProgressDrawable(layers);
            seekBar.setThumb(foc ? focusedThumb : hiddenThumb);
            seekBar.setThumbOffset(foc ? UiHelper.dp(this, 6) : 0);
            seekBar.setProgress(0);
            seekBar.setProgress(curProg);
            seekBar.setSecondaryProgress(curSec);
        };
        seekBar.setPadding(UiHelper.dp(this, 6), UiHelper.dp(this, 8), UiHelper.dp(this, 6), UiHelper.dp(this, 8));
        applySeekStyle.run();
        seekBar.setOnFocusChangeListener((v, hasFocus) -> {
            seekRow.setBackground(null);
            applySeekStyle.run();
            if (hasFocus) {
                resetHideTimer();
            }
        });
        seekBar.setOnTouchListener((v, event) -> {
            if (event.getAction() == MotionEvent.ACTION_DOWN || event.getAction() == MotionEvent.ACTION_MOVE) {
                isSeeking = true;
                float x = Math.max(0, Math.min(event.getX(), v.getWidth()));
                int progress = (int) ((x / (float) Math.max(1, v.getWidth())) * seekBar.getMax());
                seekBar.setProgress(progress);
                if (isPrepared && player != null) {
                    int dur = player.getDuration();
                    if (dur > 0) {
                        int targetPos = (int) ((dur * (long) progress) / 1000L);
                        if (tvTime != null) tvTime.setText(fmtTime(targetPos) + " / " + fmtTime(dur));
                        showGestureHud(fmtTime(targetPos) + " / " + fmtTime(dur));
                    }
                }
                resetHideTimer();
                return true;
            } else if (event.getAction() == MotionEvent.ACTION_UP || event.getAction() == MotionEvent.ACTION_CANCEL) {
                float x = Math.max(0, Math.min(event.getX(), v.getWidth()));
                int progress = (int) ((x / (float) Math.max(1, v.getWidth())) * seekBar.getMax());
                if (isPrepared && player != null) {
                    int dur = player.getDuration();
                    if (dur > 0) {
                        int targetPos = (int) ((dur * (long) progress) / 1000L);
                        try {
                            player.seekTo(targetPos);
                            seekSettled = true;
                            saveProgressRecord(targetPos, Math.max(0L, dur), true);
                        } catch (Throwable ignored) {}
                    }
                }
                isSeeking = false;
                handler.removeCallbacks(hideSeekHudTask);
                handler.postDelayed(hideSeekHudTask, 2000);
                resetHideTimer();
                return true;
            }
            return false;
        });
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            private int userTargetPos = -1;
            @Override public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                if (fromUser && isPrepared && player != null) {
                    int dur = player.getDuration();
                    if (dur > 0) {
                        userTargetPos = (int) ((dur * (long) p) / 1000L);
                        if (tvTime != null) tvTime.setText(fmtTime(userTargetPos) + " / " + fmtTime(dur));
                        showGestureHud(fmtTime(userTargetPos) + " / " + fmtTime(dur));
                    }
                    resetHideTimer();
                }
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {
                isSeeking = true;
                userTargetPos = -1;
                if (portraitBottomScroll != null) {
                    portraitBottomScroll.requestDisallowInterceptTouchEvent(true);
                }
                resetHideTimer();
            }
            @Override public void onStopTrackingTouch(SeekBar sb) {
                if (isPrepared && player != null && userTargetPos >= 0) {
                    try {
                        player.seekTo(userTargetPos);
                        seekSettled = true;
                        int dur = player.getDuration();
                        saveProgressRecord(userTargetPos, Math.max(0L, dur), true);
                    } catch (Throwable ignored) {}
                }
                isSeeking = false;
                if (portraitBottomScroll != null) {
                    portraitBottomScroll.requestDisallowInterceptTouchEvent(false);
                }
                handler.removeCallbacks(hideSeekHudTask);
                handler.postDelayed(hideSeekHudTask, 2000);
                resetHideTimer();
            }
        });
        btnSeekNextEp = addControlIconBtn(seekRow, PlayerIcons.NEXT_EP, "", false, v -> switchEpisode(epIndex + 1));
        btnSeekNextEp.setPadding(UiHelper.dp(this, 6), UiHelper.dp(this, 6), UiHelper.dp(this, 6), UiHelper.dp(this, 6));
        btnSeekNextEp.setMinWidth(UiHelper.dp(this, 32));
        btnSeekNextEp.setMinHeight(UiHelper.dp(this, 32));
        btnSeekNextEp.setVisibility(View.GONE);

        tvTime = new TextView(this);
        tvTime.setText("00:00 / 00:00");
        tvTime.setTextColor(Color.parseColor("#E0ECFF"));
        tvTime.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tvTime.setPadding(UiHelper.dp(this, 4), 0, UiHelper.dp(this, 8), 0);
        seekRow.addView(tvTime);

        seekRow.addView(seekBar, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        btnSeekFullscreen = addControlIconBtn(seekRow, PlayerIcons.ZOOM, "", false, v -> toggleOrientation());
        btnSeekFullscreen.setPadding(UiHelper.dp(this, 6), UiHelper.dp(this, 6), UiHelper.dp(this, 6), UiHelper.dp(this, 6));
        btnSeekFullscreen.setMinWidth(UiHelper.dp(this, 32));
        btnSeekFullscreen.setMinHeight(UiHelper.dp(this, 32));
        btnSeekFullscreen.setVisibility(View.GONE);
        osdBottom.addView(seekRow);

        btnScroll = new HorizontalScrollView(this);
        btnScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.CENTER_VERTICAL);
        btnRow.setPadding(0, UiHelper.dp(this, 6), 0, 0);

        btnNextEp = addControlIconBtn(btnRow, PlayerIcons.NEXT_EP, "", false, v -> switchEpisode(epIndex + 1));
        btnPrevEp = addControlIconBtn(btnRow, PlayerIcons.PREV_EP, "", false, v -> switchEpisode(epIndex - 1));
        btnPlayPause = addControlIconBtn(btnRow, PlayerIcons.PAUSE, "", false, v -> togglePlayPause());
        addControlIconBtn(btnRow, PlayerIcons.REWIND_10, "10", false, v -> seekDelta(-10000));
        addControlIconBtn(btnRow, PlayerIcons.FORWARD_10, "10", false, v -> seekDelta(10000));
        btnEpisodes = addControlIconBtn(btnRow, PlayerIcons.EPISODES, "", false, v -> showEpisodesDialog());
        btnAudio = addControlIconBtn(btnRow, PlayerIcons.AUDIO, "", false, v -> showAudioTrackSelectionDialog());
        btnSub = addControlIconBtn(btnRow, PlayerIcons.SUBTITLES, "", false, v -> showUnifiedSubtitlesDialog());
        addControlIconBtn(btnRow, PlayerIcons.MAGNET, "4K*", false, v -> openTorrentPickerInPlayer());
        addControlIconBtn(btnRow, PlayerIcons.BOLT, "Fast", true, v -> switchToCdnStream());
        btnDownload = addControlIconBtn(btnRow, PlayerIcons.DOWNLOAD, "", false, v -> handleDownloadClick());
        btnZoom = addControlIconBtn(btnRow, PlayerIcons.ZOOM, "", false, v -> toggleOrientation());

        btnScroll.addView(btnRow);
        LinearLayout bottomRowWrap = new LinearLayout(this);
        bottomRowWrap.setOrientation(LinearLayout.HORIZONTAL);
        bottomRowWrap.setGravity(Gravity.CENTER_VERTICAL);
        bottomRowWrap.addView(btnScroll, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        btnSettingsBottom = addControlIconBtn(bottomRowWrap, PlayerIcons.SETTINGS, "", false, v -> showMoreOptionsMenu());
        LinearLayout.LayoutParams sblp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sblp.setMargins(UiHelper.dp(this, 8), UiHelper.dp(this, 6), 0, 0);
        btnSettingsBottom.setLayoutParams(sblp);
        btnSettingsBottom.setVisibility((UiHelper.isTv(this) || isLandscape) ? View.VISIBLE : View.GONE);
        osdBottom.addView(bottomRowWrap);
        osdOverlay.addView(osdBottom);
    }

    private TextView addControlIconBtn(LinearLayout parent, String iconType, String text, boolean iconAfterText, View.OnClickListener listener) {
        TextView b = addControlBtn(parent, text, listener);
        int iconDp = UiHelper.isTv(this) ? 18 : 22;
        final android.graphics.drawable.Drawable d = PlayerIcons.create(this, iconType, iconDp, Color.parseColor("#FF9E9E"));
        b.setTag(d);
        b.setCompoundDrawablePadding(TextUtils.isEmpty(text) ? 0 : UiHelper.dp(this, 4));
        if (iconAfterText) {
            b.setCompoundDrawablesWithIntrinsicBounds(null, null, d, null);
        } else {
            b.setCompoundDrawablesWithIntrinsicBounds(d, null, null, null);
        }
        b.setOnFocusChangeListener((v, hasFocus) -> {
            int col = Color.parseColor(hasFocus ? "#FFFFFF" : "#FF9E9E");
            b.setTextColor(col);
            Object tag = b.getTag();
            if (tag instanceof android.graphics.drawable.Drawable) {
                ((android.graphics.drawable.Drawable) tag).setColorFilter(col, android.graphics.PorterDuff.Mode.SRC_IN);
            }
        });
        return b;
    }

    private TextView addControlBtn(LinearLayout parent, String text, View.OnClickListener listener) {
        TextView b = new TextView(this);
        b.setText(text);
        b.setTextColor(Color.parseColor("#FF9E9E"));
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setGravity(Gravity.CENTER);
        b.setShadowLayer(6f, 0f, 1f, Color.parseColor("#CC000000"));
        b.setFocusable(true);
        b.setFocusableInTouchMode(false);
        b.setClickable(true);

        android.graphics.drawable.StateListDrawable sld = new android.graphics.drawable.StateListDrawable();
        GradientDrawable focusedBg = new GradientDrawable();
        focusedBg.setColor(Color.TRANSPARENT);
        focusedBg.setCornerRadius(UiHelper.dp(this, 18));
        focusedBg.setStroke(UiHelper.dp(this, 2), Color.WHITE);
        sld.addState(new int[]{android.R.attr.state_focused}, focusedBg);
        sld.addState(new int[]{android.R.attr.state_pressed}, focusedBg);
        sld.addState(new int[]{}, new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        b.setBackground(sld);
        b.setOnFocusChangeListener((v, hasFocus) -> b.setTextColor(Color.parseColor(hasFocus ? "#FFFFFF" : "#FF9E9E")));

        boolean tv = UiHelper.isTv(this);
        b.setMinWidth(UiHelper.dp(this, tv ? 36 : 46));
        b.setMinHeight(UiHelper.dp(this, tv ? 34 : 44));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, UiHelper.dp(this, tv ? 6 : 8), 0);
        b.setLayoutParams(lp);
        b.setPadding(UiHelper.dp(this, tv ? 10 : 14), UiHelper.dp(this, tv ? 6 : 11), UiHelper.dp(this, tv ? 10 : 14), UiHelper.dp(this, tv ? 6 : 11));
        b.setOnClickListener(v -> {
            resetHideTimer();
            listener.onClick(v);
        });
        parent.addView(b);
        return b;
    }

    private void buildPortraitBottomView() {
        if (portraitBottomBox == null) return;
        portraitBottomBox.removeAllViews();

        // 1. Controls row directly below video (before title) - icon-only, no horizontal scroll
        portraitBottomBox.addView(buildPortraitControlsRow());

        // 2. Title & Metadata
        TextView tvMainTitle = new TextView(this);
        tvMainTitle.setTextColor(Color.WHITE);
        tvMainTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
        tvMainTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvMainTitle.setText(formatCurrentEpisodeTitle());
        portraitBottomBox.addView(tvMainTitle);

        LinearLayout tagsRow = new LinearLayout(this);
        tagsRow.setOrientation(LinearLayout.HORIZONTAL);
        tagsRow.setPadding(0, UiHelper.dp(this, 8), 0, UiHelper.dp(this, 10));

        if (!TextUtils.isEmpty(vodYear)) {
            tagsRow.addView(createMetaBadge(vodYear));
        }
        if (!TextUtils.isEmpty(vodScore)) {
            tagsRow.addView(createMetaBadge("★ " + vodScore));
        }
        if (isSeries) {
            int epCount = urls != null ? urls.size() : 1;
            tagsRow.addView(createMetaBadge(seasonNum == 0 ? ("Specials (" + epCount + ")") : ("S" + seasonNum + " (" + epCount + " eps)")));
        }
        if (isTorrentMode) {
            TextView bTor = createMetaBadge("Torrent");
            PlayerIcons.setStartIcon(bTor, PlayerIcons.MAGNET, 12, PlayerIcons.ICON_LIGHT_RED);
            tagsRow.addView(bTor);
        }
        portraitBottomBox.addView(tagsRow);

        String desc = !TextUtils.isEmpty(vodDesc) ? vodDesc : "";
        if (epOverviews != null && epIndex >= 0 && epIndex < epOverviews.size() && !TextUtils.isEmpty(epOverviews.get(epIndex))) {
            desc = epOverviews.get(epIndex);
        }
        if (!TextUtils.isEmpty(desc)) {
            TextView tvDesc = new TextView(this);
            tvDesc.setText(desc);
            tvDesc.setTextColor(Color.parseColor("#B0B3B8"));
            tvDesc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            tvDesc.setLineSpacing(UiHelper.dp(this, 2), 1f);
            tvDesc.setMaxLines(3);
            tvDesc.setEllipsize(TextUtils.TruncateAt.END);
            tvDesc.setPadding(0, 0, 0, UiHelper.dp(this, 14));
            tvDesc.setOnClickListener(v -> {
                if (tvDesc.getMaxLines() == 3) {
                    tvDesc.setMaxLines(Integer.MAX_VALUE);
                } else {
                    tvDesc.setMaxLines(3);
                }
            });
            portraitBottomBox.addView(tvDesc);
        }

        if (isSeries && urls != null && !urls.isEmpty()) {
            TextView tvEpHeader = new TextView(this);
            tvEpHeader.setText("Episodes (" + urls.size() + ")");
            tvEpHeader.setTextColor(Color.WHITE);
            tvEpHeader.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
            tvEpHeader.setTypeface(Typeface.DEFAULT_BOLD);
            tvEpHeader.setPadding(0, UiHelper.dp(this, 6), 0, UiHelper.dp(this, 10));
            portraitBottomBox.addView(tvEpHeader);

            portraitEpisodesList = new LinearLayout(this);
            portraitEpisodesList.setOrientation(LinearLayout.VERTICAL);
            portraitBottomBox.addView(portraitEpisodesList);
            renderPortraitEpisodesList();
        }
    }

    private LinearLayout buildPortraitControlsRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, UiHelper.dp(this, 2), 0, UiHelper.dp(this, 12));

        TextView pBtnDl = createPortraitIconButton("Download", v -> showPlayerDownloadOptions());
        PlayerIcons.setStartIcon(pBtnDl, PlayerIcons.DOWNLOAD, 16, PlayerIcons.ICON_LIGHT_RED);
        pBtnDl.setCompoundDrawablePadding(UiHelper.dp(this, 6));
        row.addView(pBtnDl);

        return row;
    }

    private TextView createPortraitIconButton(String icon, View.OnClickListener listener) {
        TextView b = new TextView(this);
        b.setText(icon);
        b.setGravity(Gravity.CENTER);
        b.setIncludeFontPadding(false);
        b.setTextColor(Color.WHITE);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setPadding(UiHelper.dp(this, 14), UiHelper.dp(this, 8), UiHelper.dp(this, 14), UiHelper.dp(this, 8));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#1B1416"));
        bg.setCornerRadius(UiHelper.dp(this, 10));
        bg.setStroke(UiHelper.dp(this, 1), Color.parseColor("#2B1D20"));
        b.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, UiHelper.dp(this, 44), 1f);
        lp.setMargins(UiHelper.dp(this, 3), 0, UiHelper.dp(this, 3), 0);
        b.setLayoutParams(lp);
        b.setFocusable(true);
        b.setClickable(true);
        b.setOnClickListener(v -> {
            resetHideTimer();
            listener.onClick(v);
        });
        return b;
    }

    private void showPlayerDownloadOptions() {
        if (activeDownloadDialog != null && activeDownloadDialog.isShowing()) return;
        if (urls == null || epIndex < 0 || epIndex >= urls.size()) {
            Toast.makeText(this, "No media to download", Toast.LENGTH_SHORT).show();
            return;
        }
        final String rawUrl = urls.get(epIndex);
        final String currentEpLabel = (epTitles != null && epIndex < epTitles.size())
                ? (" - Ep " + epTitles.get(epIndex))
                : (urls.size() > 1 ? (" - Ep " + (epIndex + 1)) : "");
        final String dlTitle = vodTitle + currentEpLabel;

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
        tvHeading.setText("Download Options: " + dlTitle);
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
            openTorrentPickerInPlayer();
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
            Toast.makeText(this, "Preparing download: " + dlTitle, Toast.LENGTH_SHORT).show();
            Executors.newSingleThreadExecutor().execute(() -> {
                try {
                    BackendApiClient.SignedStreamResult signed = LocalRangeProxy.get().resolveSignedStream(rawUrl, false);
                    final String directUrl = signed.signedUrl;
                    runOnUiThread(() -> TorrServerManager.startOriginalStreamDownload(PlayerActivity.this, dlTitle, directUrl));
                } catch (Exception e) {
                    runOnUiThread(() -> Toast.makeText(PlayerActivity.this, "Sign error: " + e.getMessage(), Toast.LENGTH_SHORT).show());
                }
            });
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
            startActivity(new Intent(PlayerActivity.this, DownloadsActivity.class));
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
        activeDownloadDialog = dlg;
        dlg.setOnDismissListener(d -> activeDownloadDialog = null);
        dlg.show();
        UiHelper.wireTvDialog(dlg, fl, box);
    }

    private void showMoreOptionsMenu() {
        if (activeOptionsDialog != null && activeOptionsDialog.isShowing()) return;

        final Dialog dlg = new Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        Window w = dlg.getWindow();
        if (w != null) w.setBackgroundDrawableResource(android.R.color.transparent);
        dlg.setCanceledOnTouchOutside(true);

        FrameLayout fl = new FrameLayout(this);
        fl.setBackgroundColor(Color.parseColor("#CC06090F"));

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(UiHelper.dp(this, 22), UiHelper.dp(this, 18), UiHelper.dp(this, 22), UiHelper.dp(this, 18));

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#0B0C0E"));
        bg.setCornerRadius(UiHelper.dp(this, 14));
        bg.setStroke(UiHelper.dp(this, 1), Color.parseColor("#2E323B"));
        box.setBackground(bg);

        LinearLayout headerRow = new LinearLayout(this);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        headerRow.setPadding(0, 0, 0, UiHelper.dp(this, 14));

        TextView tvHeading = new TextView(this);
        tvHeading.setText("Player Options");
        PlayerIcons.setStartIcon(tvHeading, PlayerIcons.SETTINGS, 18, PlayerIcons.ICON_LIGHT_RED);
        tvHeading.setTextColor(Color.WHITE);
        tvHeading.setTextSize(17f);
        tvHeading.setTypeface(Typeface.DEFAULT_BOLD);
        headerRow.addView(tvHeading, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView btnCloseHeader = UiHelper.createPillButton(this, "");
        PlayerIcons.setIconOnly(btnCloseHeader, PlayerIcons.CLOSE, 15, Color.WHITE);
        btnCloseHeader.setPadding(UiHelper.dp(this, 12), UiHelper.dp(this, 6), UiHelper.dp(this, 12), UiHelper.dp(this, 6));
        btnCloseHeader.setOnClickListener(v -> dlg.dismiss());
        headerRow.addView(btnCloseHeader);
        box.addView(headerRow);

        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout itemsCol = new LinearLayout(this);
        itemsCol.setOrientation(LinearLayout.VERTICAL);

        // Subtitles
        String subStatus = !TextUtils.isEmpty(currentSubName) ? currentSubName : "Off";
        itemsCol.addView(createOptionRow("Subtitles & Captions", subStatus, v -> {
            dlg.dismiss();
            showUnifiedSubtitlesDialog();
        }));

        // Audio
        String audStatus = (audioChoice >= 0 && audioChoice < audioTrackLabels.size()) ? audioTrackLabels.get(audioChoice) : "Default";
        itemsCol.addView(createOptionRow("Audio Track", audStatus, v -> {
            dlg.dismiss();
            showAudioTrackSelectionDialog();
        }));

        // Episodes
        if (urls != null && urls.size() > 1) {
            itemsCol.addView(createOptionRow("Episodes List", "(" + urls.size() + " episodes)", v -> {
                dlg.dismiss();
                showEpisodesDialog();
            }));
        }

        // Torrent Streams
        itemsCol.addView(createOptionRow("Torrent Streams (4K*)", isTorrentMode ? "Active" : "4K* / 1080p UHD", v -> {
            dlg.dismiss();
            openTorrentPickerInPlayer();
        }));

        // Switch to Fast (if torrent)
        if (isTorrentMode) {
            itemsCol.addView(createOptionRow("Fast: Switch to Fast Stream", "Instant load", v -> {
                dlg.dismiss();
                switchToCdnStream();
            }));
        }

        // Prev Episode
        if (epIndex > 0) {
            itemsCol.addView(createOptionRow("Previous Episode", "Ep " + epIndex, v -> {
                dlg.dismiss();
                switchEpisode(epIndex - 1);
            }));
        }

        // Next Episode
        if (urls != null && epIndex + 1 < urls.size()) {
            itemsCol.addView(createOptionRow("Next Episode", "Ep " + (epIndex + 2), v -> {
                dlg.dismiss();
                switchEpisode(epIndex + 1);
            }));
        }

        // Playback Speed
        itemsCol.addView(createOptionRow("⏱  Playback Speed", "Normal (1.0x)", v -> {
            dlg.dismiss();
            showSpeedDialog();
        }));

        // Aspect Ratio / Zoom
        itemsCol.addView(createOptionRow("📐  Aspect Ratio / Resize", "Fit to Screen", v -> {
            dlg.dismiss();
            showResizeDialog();
        }));

        sv.addView(itemsCol);
        box.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        fl.setOnClickListener(v -> dlg.dismiss());
        box.setOnClickListener(v -> {});

        int maxW = getResources().getDisplayMetrics().widthPixels - UiHelper.dp(this, 32);
        int dlgW = Math.min(maxW, UiHelper.dp(this, 420));
        int maxH = (int)(getResources().getDisplayMetrics().heightPixels * 0.70f);
        fl.addView(box, new FrameLayout.LayoutParams(dlgW, maxH, Gravity.CENTER));
        dlg.setContentView(fl);
        activeOptionsDialog = dlg;
        dlg.setOnDismissListener(d -> activeOptionsDialog = null);
        dlg.show();
        UiHelper.wireTvDialog(dlg, fl, box);
    }

    private View createOptionRow(String title, String subtitle, View.OnClickListener listener) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(UiHelper.dp(this, 14), UiHelper.dp(this, 12), UiHelper.dp(this, 14), UiHelper.dp(this, 12));
        row.setBackground(UiHelper.createSelectableRowBg(this, false));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, UiHelper.dp(this, 6));
        row.setLayoutParams(lp);
        row.setFocusable(true);
        row.setFocusableInTouchMode(false);
        row.setClickable(true);

        TextView tvT = new TextView(this);
        tvT.setText(title);
        tvT.setTextColor(Color.WHITE);
        tvT.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        tvT.setTypeface(Typeface.DEFAULT_BOLD);
        row.addView(tvT, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (!TextUtils.isEmpty(subtitle)) {
            TextView tvSub = new TextView(this);
            tvSub.setText(subtitle);
            tvSub.setTextColor(Color.parseColor("#8E9EB5"));
            tvSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            tvSub.setPadding(UiHelper.dp(this, 8), 0, 0, 0);
            row.addView(tvSub);
        }

        row.setOnClickListener(listener);
        return row;
    }

    private void showSpeedDialog() {
        final float[] speeds = {0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f};
        final String[] labels = {"0.5x", "0.75x", "1.0x (Normal)", "1.25x", "1.5x", "2.0x"};

        final Dialog dlg = new Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        Window w = dlg.getWindow();
        if (w != null) w.setBackgroundDrawableResource(android.R.color.transparent);
        dlg.setCanceledOnTouchOutside(true);

        FrameLayout fl = new FrameLayout(this);
        fl.setBackgroundColor(Color.parseColor("#CC080B14"));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(UiHelper.dp(this, 20), UiHelper.dp(this, 18), UiHelper.dp(this, 20), UiHelper.dp(this, 18));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#E6120D10"));
        bg.setCornerRadius(UiHelper.dp(this, 14));
        bg.setStroke(UiHelper.dp(this, 1), Color.parseColor("#3B2023"));
        root.setBackground(bg);

        TextView title = new TextView(this);
        title.setText("⏱ Playback Speed");
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setPadding(0, 0, 0, UiHelper.dp(this, 14));
        root.addView(title);

        for (int i = 0; i < speeds.length; i++) {
            final float speed = speeds[i];
            final String label = labels[i];
            TextView tv = UiHelper.createPillButton(this, label);
            tv.setPadding(UiHelper.dp(this, 14), UiHelper.dp(this, 12), UiHelper.dp(this, 14), UiHelper.dp(this, 12));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, 0, 0, UiHelper.dp(this, 6));
            tv.setLayoutParams(lp);
            tv.setOnClickListener(v -> {
                if (player != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    try {
                        PlaybackParams pp = player.getPlaybackParams();
                        pp.setSpeed(speed);
                        player.setPlaybackParams(pp);
                        Toast.makeText(PlayerActivity.this, "Speed set to " + label, Toast.LENGTH_SHORT).show();
                    } catch (Throwable t) {
                        Toast.makeText(PlayerActivity.this, "Speed change failed: " + t.getMessage(), Toast.LENGTH_SHORT).show();
                    }
                }
                dlg.dismiss();
            });
            root.addView(tv);
        }

        fl.setOnClickListener(v -> dlg.dismiss());
        root.setOnClickListener(v -> {});

        int maxW = getResources().getDisplayMetrics().widthPixels - UiHelper.dp(this, 32);
        int dlgW = Math.min(maxW, UiHelper.dp(this, 320));
        fl.addView(root, new FrameLayout.LayoutParams(dlgW, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        dlg.setContentView(fl);
        dlg.show();
        UiHelper.wireTvDialog(dlg, fl, root);
    }

    private void showResizeDialog() {
        final String[] modes = {"Fit (Original Aspect)", "Fill (Crop Edges)", "Stretch (16:9)"};
        final Dialog dlg = new Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        Window w = dlg.getWindow();
        if (w != null) w.setBackgroundDrawableResource(android.R.color.transparent);
        dlg.setCanceledOnTouchOutside(true);

        FrameLayout fl = new FrameLayout(this);
        fl.setBackgroundColor(Color.parseColor("#CC080B14"));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(UiHelper.dp(this, 20), UiHelper.dp(this, 18), UiHelper.dp(this, 20), UiHelper.dp(this, 18));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#E6120D10"));
        bg.setCornerRadius(UiHelper.dp(this, 14));
        bg.setStroke(UiHelper.dp(this, 1), Color.parseColor("#3B2023"));
        root.setBackground(bg);

        TextView title = new TextView(this);
        title.setText("📐 Video Aspect Ratio");
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setPadding(0, 0, 0, UiHelper.dp(this, 14));
        root.addView(title);

        for (int i = 0; i < modes.length; i++) {
            final int modeIdx = i;
            final String label = modes[i];
            TextView tv = UiHelper.createPillButton(this, label);
            tv.setPadding(UiHelper.dp(this, 14), UiHelper.dp(this, 12), UiHelper.dp(this, 14), UiHelper.dp(this, 12));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, 0, 0, UiHelper.dp(this, 6));
            tv.setLayoutParams(lp);
            tv.setOnClickListener(v -> {
                if (modeIdx == 0) {
                    zoomScaleX = 1.0f;
                    zoomScaleY = 1.0f;
                } else if (modeIdx == 1) {
                    zoomScaleX = 1.25f;
                    zoomScaleY = 1.25f;
                } else {
                    zoomScaleX = 1.0f;
                    zoomScaleY = 1.15f;
                }
                applyVideoSize();
                Toast.makeText(PlayerActivity.this, "Aspect Ratio: " + label, Toast.LENGTH_SHORT).show();
                dlg.dismiss();
            });
            root.addView(tv);
        }

        fl.setOnClickListener(v -> dlg.dismiss());
        root.setOnClickListener(v -> {});

        int maxW = getResources().getDisplayMetrics().widthPixels - UiHelper.dp(this, 32);
        int dlgW = Math.min(maxW, UiHelper.dp(this, 320));
        fl.addView(root, new FrameLayout.LayoutParams(dlgW, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        dlg.setContentView(fl);
        dlg.show();
        UiHelper.wireTvDialog(dlg, fl, root);
    }

    private void switchToCdnStream() {
        if (!isTorrentMode) {
            Toast.makeText(this, "Already playing Fast \u26A1 stream", Toast.LENGTH_SHORT).show();
            return;
        }
        if (originalCdnUrls == null || epIndex < 0 || epIndex >= originalCdnUrls.size() || TextUtils.isEmpty(originalCdnUrls.get(epIndex))) {
            Toast.makeText(this, "Fast \u26A1 stream URL not available", Toast.LENGTH_SHORT).show();
            return;
        }
        isTorrentMode = false;
        currentTorrentItem = null;
        handler.removeCallbacks(torrPollTask);
        if (dedicatedLoaderOverlay != null) dedicatedLoaderOverlay.setVisibility(View.GONE);
        String cdnUrl = originalCdnUrls.get(epIndex);
        urls.set(epIndex, cdnUrl);
        Toast.makeText(this, "Switching back to Fast \u26A1 stream...", Toast.LENGTH_SHORT).show();
        startPlayback(epIndex);
        buildPortraitBottomView();
    }

    private void showAudioTrackSelectionDialog() {
        if (activeAudioDialog != null && activeAudioDialog.isShowing()) return;
        if (!isPrepared || player == null || audioTrackIndices.isEmpty()) {
            Toast.makeText(this, "No alternate audio tracks available", Toast.LENGTH_SHORT).show();
            return;
        }
        final Dialog dlg = new Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawableResource(android.R.color.transparent);
        }
        dlg.setCanceledOnTouchOutside(true);

        FrameLayout fl = new FrameLayout(this);
        fl.setBackgroundColor(Color.parseColor("#CC080B14"));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(UiHelper.dp(this, 20), UiHelper.dp(this, 18), UiHelper.dp(this, 20), UiHelper.dp(this, 18));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#E6120D10"));
        bg.setCornerRadius(UiHelper.dp(this, 14));
        bg.setStroke(UiHelper.dp(this, 1), Color.parseColor("#3B2023"));
        root.setBackground(bg);

        LinearLayout headerRow = new LinearLayout(this);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        headerRow.setPadding(0, 0, 0, UiHelper.dp(this, 14));

        TextView title = new TextView(this);
        title.setText("Audio Tracks");
        PlayerIcons.setStartIcon(title, PlayerIcons.AUDIO, 18, PlayerIcons.ICON_LIGHT_RED);
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        headerRow.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView btnClose = UiHelper.createPillButton(this, "");
        PlayerIcons.setIconOnly(btnClose, PlayerIcons.CLOSE, 16, Color.WHITE);
        btnClose.setTextSize(14f);
        btnClose.setPadding(UiHelper.dp(this, 12), UiHelper.dp(this, 6), UiHelper.dp(this, 12), UiHelper.dp(this, 6));
        btnClose.setOnClickListener(v -> dlg.dismiss());
        headerRow.addView(btnClose);
        root.addView(headerRow);

        View firstTrackRow = null;
        for (int i = 0; i < audioTrackIndices.size(); i++) {
            final int trackIdx = i;
            final boolean isSelected = (i == audioChoice);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(UiHelper.dp(this, 12), UiHelper.dp(this, 10), UiHelper.dp(this, 12), UiHelper.dp(this, 10));
            row.setBackground(UiHelper.createSelectableRowBg(this, isSelected));
            row.setFocusable(true);
            row.setFocusableInTouchMode(false);
            row.setClickable(true);
            if (isSelected || firstTrackRow == null) {
                firstTrackRow = row;
            }
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.setMargins(0, 0, 0, UiHelper.dp(this, 6));
            row.setLayoutParams(rlp);

            TextView tvName = new TextView(this);
            String label = (i < audioTrackLabels.size()) ? audioTrackLabels.get(i) : ("Track " + (i + 1));
            tvName.setText((isSelected ? "✓  " : "    ") + label);
            tvName.setTextColor(isSelected ? Color.parseColor("#FF483E") : Color.WHITE);
            tvName.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            tvName.setTypeface(isSelected ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            row.addView(tvName, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            row.setOnClickListener(v -> {
                audioChoice = trackIdx;
                try {
                    int track = audioTrackIndices.get(audioChoice).intValue();
                    player.selectTrack(track);
                    long curPos = player.getCurrentPosition();
                    player.seekTo((int) curPos);
                    btnAudio.setText("Audio: " + label);
                    Toast.makeText(this, "Audio Track: " + label, Toast.LENGTH_SHORT).show();
                } catch (Throwable t) {
                    Toast.makeText(this, "Audio switch failed: " + t.getMessage(), Toast.LENGTH_SHORT).show();
                }
                dlg.dismiss();
            });
            root.addView(row);
        }

        fl.setOnClickListener(v -> dlg.dismiss());
        root.setOnClickListener(v -> {});

        int maxW = getResources().getDisplayMetrics().widthPixels - UiHelper.dp(this, 32);
        int dlgW = Math.min(maxW, UiHelper.dp(this, 360));
        fl.addView(root, new FrameLayout.LayoutParams(dlgW, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        dlg.setContentView(fl);
        activeAudioDialog = dlg;
        dlg.setOnDismissListener(d -> activeAudioDialog = null);
        dlg.show();
        UiHelper.wireTvDialog(dlg, fl, root);
        if (firstTrackRow != null) {
            final View target = firstTrackRow;
            target.post(target::requestFocus);
        }
    }

    private void renderPortraitEpisodesList() {
        if (portraitEpisodesList == null || urls == null) return;
        portraitEpisodesList.removeAllViews();

        for (int i = 0; i < urls.size(); i++) {
            final int targetIdx = i;
            final boolean isCurrent = (i == epIndex);
            int epNum = parseEpNumber(i);

            String epName = (epTitles != null && i < epTitles.size() && !TextUtils.isEmpty(epTitles.get(i)))
                    ? epTitles.get(i) : ("Episode " + epNum);
            String epClean = epName.replaceFirst("(?i)^s\\s*\\d+[:\\s._-]*e(?:p|pisode)?\\s*\\d+\\s*[-–:]?\\s*", "").trim();
            epClean = epClean.replaceFirst("(?i)^ep(?:isode)?\\s*\\d+\\s*[-–:]?\\s*", "").trim();
            if (TextUtils.isEmpty(epClean) || epClean.matches("^\\d+$")) {
                epClean = seasonNum == 0 ? ("Special " + epNum) : ("Episode " + epNum);
            }

            String epThumb = (epPics != null && i < epPics.size() && !TextUtils.isEmpty(epPics.get(i))) ? epPics.get(i) : vodPic;
            String epOverview = (epOverviews != null && i < epOverviews.size()) ? epOverviews.get(i) : "";

            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setPadding(UiHelper.dp(this, 8), UiHelper.dp(this, 8), UiHelper.dp(this, 8), UiHelper.dp(this, 8));
            GradientDrawable cbg = new GradientDrawable();
            cbg.setColor(Color.parseColor(isCurrent ? "#241014" : "#140E10"));
            cbg.setCornerRadius(UiHelper.dp(this, 8));
            cbg.setStroke(UiHelper.dp(this, isCurrent ? 2 : 1), Color.parseColor(isCurrent ? "#E50914" : "#2A181B"));
            card.setBackground(cbg);

            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            clp.setMargins(0, 0, 0, UiHelper.dp(this, 8));
            card.setLayoutParams(clp);

            // Left: 16:9 Thumbnail matching media_1795369608792_b5bceffc.jpg (126x71dp)
            FrameLayout thumbFrame = new FrameLayout(this);
            thumbFrame.setLayoutParams(new LinearLayout.LayoutParams(UiHelper.dp(this, 126), UiHelper.dp(this, 71)));

            ImageView ivThumb = new ImageView(this);
            ivThumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
            thumbFrame.addView(ivThumb, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            if (!TextUtils.isEmpty(epThumb)) {
                ImageLoader.load(ivThumb, epThumb, UiHelper.dp(this, 260));
            } else {
                ivThumb.setBackgroundColor(Color.parseColor("#1F1517"));
            }

            // Play icon at bottom-left corner
            TextView tvPlayIcon = new TextView(this);
            tvPlayIcon.setText("▶");
            tvPlayIcon.setTextColor(Color.WHITE);
            tvPlayIcon.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            tvPlayIcon.setPadding(UiHelper.dp(this, 4), UiHelper.dp(this, 2), UiHelper.dp(this, 4), UiHelper.dp(this, 2));
            GradientDrawable pibg = new GradientDrawable();
            pibg.setColor(Color.parseColor("#80000000"));
            pibg.setCornerRadius(UiHelper.dp(this, 3));
            tvPlayIcon.setBackground(pibg);
            FrameLayout.LayoutParams pilp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.START);
            pilp.setMargins(UiHelper.dp(this, 5), 0, 0, UiHelper.dp(this, 5));
            thumbFrame.addView(tvPlayIcon, pilp);

            card.addView(thumbFrame);

            // Right: Disney+ Hotstar style metadata column
            LinearLayout infoCol = new LinearLayout(this);
            infoCol.setOrientation(LinearLayout.VERTICAL);
            infoCol.setPadding(UiHelper.dp(this, 12), 0, 0, 0);
            LinearLayout.LayoutParams iclp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            infoCol.setLayoutParams(iclp);

            TextView tvEpTitle = new TextView(this);
            tvEpTitle.setText((i + 1) + ". " + epClean);
            tvEpTitle.setTextColor(Color.parseColor(isCurrent ? "#FF483E" : "#FFFFFF"));
            tvEpTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
            tvEpTitle.setTypeface(Typeface.DEFAULT_BOLD);
            tvEpTitle.setMaxLines(2);
            tvEpTitle.setEllipsize(TextUtils.TruncateAt.END);
            infoCol.addView(tvEpTitle);

            TextView tvMeta = new TextView(this);
            String metaStr = (seasonNum == 0 ? "Special " : ("S" + seasonNum + " E")) + epNum;
            if (!TextUtils.isEmpty(vodYear)) metaStr += " • " + vodYear;
            tvMeta.setText(metaStr);
            tvMeta.setTextColor(Color.parseColor("#8E8E93"));
            tvMeta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            tvMeta.setPadding(0, UiHelper.dp(this, 3), 0, 0);
            infoCol.addView(tvMeta);

            if (!TextUtils.isEmpty(epOverview)) {
                TextView tvOver = new TextView(this);
                tvOver.setText(epOverview);
                tvOver.setTextColor(Color.parseColor("#8E8E93"));
                tvOver.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
                tvOver.setMaxLines(3);
                tvOver.setEllipsize(TextUtils.TruncateAt.END);
                tvOver.setPadding(0, UiHelper.dp(this, 4), 0, 0);
                infoCol.addView(tvOver);
            }

            card.addView(infoCol);
            card.setOnClickListener(v -> switchEpisode(targetIdx));
            portraitEpisodesList.addView(card);
        }
    }

    private TextView createMetaBadge(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(Color.parseColor("#E0E0E0"));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(UiHelper.dp(this, 8), UiHelper.dp(this, 3), UiHelper.dp(this, 8), UiHelper.dp(this, 3));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#261719"));
        bg.setCornerRadius(UiHelper.dp(this, 4));
        bg.setStroke(UiHelper.dp(this, 1), Color.parseColor("#3B2023"));
        tv.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, UiHelper.dp(this, 6), 0);
        tv.setLayoutParams(lp);
        return tv;
    }

    private String formatCurrentEpisodeTitle() {
        int epNum = (epIndex == getIntent().getIntExtra("index", 0) && intentEpisodeNum > 0) ? intentEpisodeNum : parseEpNumber(epIndex);
        String epRaw = (epIndex == getIntent().getIntExtra("index", 0) && !TextUtils.isEmpty(intentEpTitle))
                ? intentEpTitle
                : ((epTitles != null && epIndex >= 0 && epIndex < epTitles.size()) ? epTitles.get(epIndex) : "");
        String epNameClean = epRaw;
        if (!TextUtils.isEmpty(epNameClean)) {
            epNameClean = epNameClean.replaceFirst("(?i)^s\\s*\\d+[:\\s._-]*e(?:p|pisode)?\\s*\\d+\\s*[-–:·•.]?\\s*", "").trim();
            epNameClean = epNameClean.replaceFirst("(?i)^ep(?:isode)?\\s*\\d+\\s*[-–:·•.]?\\s*", "").trim();
            epNameClean = epNameClean.replaceFirst("^[-–:·•. ]+", "").trim();
        }
        if (TextUtils.isEmpty(epNameClean) || epNameClean.matches("^\\d+$")) {
            epNameClean = "";
        }
        String displayTitle;
        if (isSeries) {
            String seStr = seasonNum == 0 ? ("Special " + epNum) : ("S" + seasonNum + ":E" + epNum);
            displayTitle = vodTitle + " • " + seStr + (!TextUtils.isEmpty(epNameClean) ? (" • " + epNameClean) : "");
        } else {
            displayTitle = vodTitle + (!TextUtils.isEmpty(vodYear) ? (" (" + vodYear + ")") : "");
        }
        if (currentTorrentItem != null && !TextUtils.isEmpty(currentTorrentItem.quality)) {
            displayTitle += " [" + currentTorrentItem.quality + "]";
        }
        return displayTitle;
    }

    private void fetchEpisodeMetadataIfMissing() {
        if (!isSeries || TextUtils.isEmpty(vodTitle)) return;
        boolean needsFetch = epOverviews == null || epOverviews.isEmpty();
        if (!needsFetch && epTitles != null) {
            boolean allNumeric = true;
            for (String t : epTitles) {
                if (!TextUtils.isEmpty(t) && !t.matches("^\\d+$") && !t.startsWith("Ep ")) {
                    allNumeric = false;
                    break;
                }
            }
            needsFetch = allNumeric;
        }
        if (!needsFetch) return;

        TorrentioApi.resolveImdbId(vodTitle, vodYear, isSeries, new TorrentioApi.Callback<String>() {
            @Override
            public void onSuccess(String imdbId) {
                if (TextUtils.isEmpty(imdbId) || isFinishing()) return;
                if (seasonNum == 0) {
                    TorrentioApi.fetchSpecials(imdbId, new TorrentioApi.Callback<List<TorrentioApi.EpisodeMetadata>>() {
                        @Override
                        public void onSuccess(List<TorrentioApi.EpisodeMetadata> specials) {
                            if (specials == null || specials.isEmpty() || isFinishing()) return;
                            if (epOverviews == null) epOverviews = new ArrayList<>();
                            while (epOverviews.size() < urls.size()) epOverviews.add("");
                            if (epTitles == null) epTitles = new ArrayList<>();
                            while (epTitles.size() < urls.size()) epTitles.add("");
                            if (epPics == null) epPics = new ArrayList<>();
                            while (epPics.size() < urls.size()) epPics.add("");

                            for (int i = 0; i < urls.size(); i++) {
                                int epN = parseEpNumber(i);
                                for (TorrentioApi.EpisodeMetadata sp : specials) {
                                    if (sp.episode == epN) {
                                        epTitles.set(i, sp.title);
                                        epOverviews.set(i, sp.overview);
                                        if (!TextUtils.isEmpty(sp.thumbnail)) epPics.set(i, sp.thumbnail);
                                        break;
                                    }
                                }
                            }
                            runOnUiThread(() -> {
                                if (tvTitle != null) tvTitle.setText(formatCurrentEpisodeTitle());
                                buildPortraitBottomView();
                            });
                        }
                        @Override public void onError(Exception error) {}
                    });
                } else {
                    TorrentioApi.fetchEpisodeMetadata(imdbId, seasonNum, new TorrentioApi.Callback<java.util.Map<Integer, TorrentioApi.EpisodeMetadata>>() {
                        @Override
                        public void onSuccess(java.util.Map<Integer, TorrentioApi.EpisodeMetadata> map) {
                            if (map == null || map.isEmpty() || isFinishing()) return;
                            if (epOverviews == null) epOverviews = new ArrayList<>();
                            while (epOverviews.size() < urls.size()) epOverviews.add("");
                            if (epTitles == null) epTitles = new ArrayList<>();
                            while (epTitles.size() < urls.size()) epTitles.add("");
                            if (epPics == null) epPics = new ArrayList<>();
                            while (epPics.size() < urls.size()) epPics.add("");

                            for (int i = 0; i < urls.size(); i++) {
                                int epN = parseEpNumber(i);
                                TorrentioApi.EpisodeMetadata m = map.get(epN);
                                if (m != null) {
                                    epTitles.set(i, m.title);
                                    epOverviews.set(i, m.overview);
                                    if (!TextUtils.isEmpty(m.thumbnail)) epPics.set(i, m.thumbnail);
                                }
                            }
                            runOnUiThread(() -> {
                                if (tvTitle != null) tvTitle.setText(formatCurrentEpisodeTitle());
                                buildPortraitBottomView();
                            });
                        }
                        @Override public void onError(Exception error) {}
                    });
                }
            }
            @Override public void onError(Exception error) {}
        });
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        surfaceHolder = holder;
        surfaceReady = true;
        if (player != null) {
            try {
                player.setDisplay(surfaceHolder);
            } catch (Throwable ignored) {}
            stopMediaPlaybackService();
        } else {
            startPlayback(epIndex);
        }
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
        applyVideoSize();
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        surfaceReady = false;
        boolean tv = UiHelper.isTv(this);
        boolean bgAllowed = getSharedPreferences("naveenflix_prefs", Context.MODE_PRIVATE)
                .getBoolean("bg_playback_enabled", getSharedPreferences("naveenflix_prefs", Context.MODE_PRIVATE).getBoolean("bg_play_enabled", !tv));
        if (!tv && bgAllowed && player != null && isPrepared && player.isPlaying()) {
            try {
                player.setDisplay(null);
                startMediaPlaybackService();
            } catch (Throwable t) {
                releasePlayer();
        handler.removeCallbacks(loadTimeoutTask);
        handler.postDelayed(loadTimeoutTask, isTorrentMode ? 40000L : 15000L);
            }
        } else {
            releasePlayer();
        handler.removeCallbacks(loadTimeoutTask);
        handler.postDelayed(loadTimeoutTask, isTorrentMode ? 40000L : 15000L);
        }
    }

    private int parseEpNumber(int index) {
        if (index == epIndex && intentEpisodeNum > 0) {
            return intentEpisodeNum;
        }
        if (epTitles != null && index >= 0 && index < epTitles.size()) {
            String t = epTitles.get(index);
            if (!TextUtils.isEmpty(t)) {
                Matcher sem = Pattern.compile("(?i)s\\s*\\d+[:\\s._-]*e(?:p|pisode)?\\s*(\\d+)").matcher(t);
                if (sem.find()) {
                    try {
                        return Integer.parseInt(sem.group(1));
                    } catch (Exception ignored) {}
                }
                Matcher epm = Pattern.compile("(?i)\\b(?:ep|episode|e)\\s*(\\d+)\\b").matcher(t);
                if (epm.find()) {
                    try {
                        return Integer.parseInt(epm.group(1));
                    } catch (Exception ignored) {}
                }
            }
        }
        return index + 1;
    }

    private void switchEpisode(int newIndex) {
        if (urls == null || newIndex < 0 || newIndex >= urls.size()) return;
        saveProgressNow(true, false);
        releasePlayer();
        handler.removeCallbacks(loadTimeoutTask);
        handler.postDelayed(loadTimeoutTask, isTorrentMode ? 40000L : 15000L);
        epIndex = newIndex;
        initialResumeMs = 0L;

        final String raw = urls.get(epIndex);
        if (isTorrentMode && (raw == null || (!raw.startsWith("http://127.0.0.1:8090") && !raw.startsWith("http://localhost:8090")))) {
            bufferingSpinner.setVisibility(View.VISIBLE);
            final int nextEpNum = parseEpNumber(epIndex);
            if (tvTitle != null) {
                tvTitle.setText(vodTitle + " - Loading Ep " + nextEpNum + " Torrent...");
            }
            TorrentioApi.resolveImdbId(vodTitle, vodYear, isSeries, new TorrentioApi.Callback<String>() {
                @Override
                public void onSuccess(String imdbId) {
                    TorrentioApi.fetchStreams(imdbId, seasonNum, nextEpNum, isSeries, new TorrentioApi.Callback<List<TorrentStreamItem>>() {
                        @Override
                        public void onSuccess(List<TorrentStreamItem> streams) {
                            if (streams == null || streams.isEmpty()) {
                                Toast.makeText(PlayerActivity.this, "No torrent found for Ep " + nextEpNum + ", playing standard stream", Toast.LENGTH_SHORT).show();
                                startPlayback(epIndex);
                                return;
                            }
                            TorrentStreamItem matched = null;
                            if (currentTorrentItem != null && !TextUtils.isEmpty(currentTorrentItem.infoHash)) {
                                for (TorrentStreamItem s : streams) {
                                    if (currentTorrentItem.infoHash.equalsIgnoreCase(s.infoHash)) {
                                        matched = s;
                                        break;
                                    }
                                }
                            }
                            if (matched == null && currentTorrentItem != null) {
                                for (TorrentStreamItem s : streams) {
                                    if (currentTorrentItem.quality.equalsIgnoreCase(s.quality)) {
                                        matched = s;
                                        break;
                                    }
                                }
                            }
                            if (matched == null) {
                                matched = streams.get(0);
                            }
                            final TorrentStreamItem chosen = matched;
                            currentTorrentItem = chosen;
                            TorrServerManager.get().ensureEngineReady(PlayerActivity.this, new TorrServerManager.EngineCallback() {
                                @Override
                                public void onProgress(String status, int percent) {}

                                @Override
                                public void onReady(String serverBaseUrl) {
                                    TorrServerManager.get().resolveTorrentFile(chosen, seasonNum, nextEpNum, new TorrServerManager.FileResolveListener() {
                                        @Override
                                        public void onResolved(int fileId, String fileName, String streamUrl) {
                                            urls.set(epIndex, streamUrl);
                                            if (names != null && epIndex < names.size()) {
                                                names.set(epIndex, vodTitle + " - Ep " + nextEpNum + " [" + chosen.quality + "]");
                                            }
                                            startPlayback(epIndex);
                                        }

                                        @Override
                                        public void onTimeoutOrError(String fallbackStreamUrl) {
                                            urls.set(epIndex, fallbackStreamUrl);
                                            if (names != null && epIndex < names.size()) {
                                                names.set(epIndex, vodTitle + " - Ep " + nextEpNum + " [" + chosen.quality + "]");
                                            }
                                            startPlayback(epIndex);
                                        }
                                    });
                                }

                                @Override
                                public void onError(String message) {
                                    Toast.makeText(PlayerActivity.this, "Torrent error: " + message + ", playing standard stream", Toast.LENGTH_SHORT).show();
                                    startPlayback(epIndex);
                                }
                            });
                        }

                        @Override
                        public void onError(Exception error) {
                            Toast.makeText(PlayerActivity.this, "Torrent fetch failed: " + error.getMessage(), Toast.LENGTH_SHORT).show();
                            startPlayback(epIndex);
                        }
                    });
                }

                @Override
                public void onError(Exception error) {
                    Toast.makeText(PlayerActivity.this, "IMDb resolution failed: " + error.getMessage(), Toast.LENGTH_SHORT).show();
                    startPlayback(epIndex);
                }
            });
            return;
        }

        startPlayback(epIndex);
    }

    private void openTorrentPickerInPlayer() {
        if (player != null && player.isPlaying()) {
            player.pause();
            setPlayPauseBtnState(false);
        }
        int epNum = parseEpNumber(epIndex);
        final long curPos = player != null ? player.getCurrentPosition() : 0L;
        String curEpTitle = (epTitles != null && epIndex >= 0 && epIndex < epTitles.size()) ? epTitles.get(epIndex) : "";

        TorrentPickerDialog dlg = new TorrentPickerDialog(
                this,
                vodTitle,
                vodYear,
                isSeries,
                seasonNum,
                epNum,
                120,
                curEpTitle,
                (item, streamUrl) -> {
                    isTorrentMode = true;
                    currentTorrentItem = item;
                    if (urls != null && epIndex >= 0 && epIndex < urls.size()) {
                        urls.set(epIndex, streamUrl);
                    }
                    saveProgressNow(false, false);
                    releasePlayer();
        handler.removeCallbacks(loadTimeoutTask);
        handler.postDelayed(loadTimeoutTask, isTorrentMode ? 40000L : 15000L);
                    initialResumeMs = curPos;
                    startPlayback(epIndex);
                    Toast.makeText(PlayerActivity.this, "Switched to: " + item.quality + " (" + item.provider + ")", Toast.LENGTH_LONG).show();
                }
        );
        dlg.show();
    }

    private void startPlayback(int index) {
        if (!surfaceReady) return;
        if ((urls == null || urls.isEmpty()) && vodId > 0) {
            if (initialResumeMs >= 0L) {
                pendingSeekMs = initialResumeMs;
            } else {
                WatchHistoryDb.WatchEntry h0 = WatchHistoryDb.get(this).getLatestForVod(vodId, index);
                if (h0 != null) {
                    pendingSeekMs = Math.max(0L, h0.positionMs);
                    estimatedDurationMs = Math.max(0L, h0.durationMs);
                }
            }
            updatePreloadSeekBarUi();
            if (dedicatedLoaderOverlay != null) dedicatedLoaderOverlay.setVisibility(View.VISIBLE);
            if (tvLoaderTitle != null) {
                tvLoaderTitle.setText("Loading " + (!TextUtils.isEmpty(vodTitle) ? vodTitle : "stream") + "...");
                tvLoaderTitle.setVisibility(View.VISIBLE);
            }
            Executors.newSingleThreadExecutor().execute(() -> {
                try {
                    final FilmApi.VodDetail d = FilmApi.getVodDetail(vodId, vodAudioType);
                    if (d == null || d.episodes == null || d.episodes.isEmpty()) {
                        throw new Exception("No playable episodes");
                    }
                    final boolean series = d.episodes.size() > 1;
                    final ArrayList<String> fUrls = new ArrayList<String>(d.episodes.size());
                    final ArrayList<String> fNames = new ArrayList<String>(d.episodes.size());
                    final ArrayList<String> fEpTitles = new ArrayList<String>(d.episodes.size());
                    final ArrayList<String> fEpPics = new ArrayList<String>(d.episodes.size());
                    final ArrayList<String> fEpOverviews = new ArrayList<String>(d.episodes.size());
                    for (int idx = 0; idx < d.episodes.size(); idx++) {
                        FilmApi.EpisodeItem ep = d.episodes.get(idx);
                        fUrls.add(ep.rawUrl);
                        fEpTitles.add(ep.title);
                        fNames.add(d.title + (series ? (" \u00b7 " + ep.title) : ""));
                        fEpPics.add(!TextUtils.isEmpty(ep.pic) ? ep.pic : d.pic);
                        fEpOverviews.add(ep.overview != null ? ep.overview : "");
                    }
                    final int targetIdx = Math.max(0, Math.min(fUrls.size() - 1, index));
                    runOnUiThread(() -> {
                        if (isFinishing()) return;
                        urls = fUrls;
                        originalCdnUrls = new ArrayList<String>(fUrls);
                        names = fNames;
                        epTitles = fEpTitles;
                        epPics = fEpPics;
                        epOverviews = fEpOverviews;
                        vodDesc = d.blurb != null ? d.blurb : "";
                        vodTitle = d.title;
                        vodPic = d.pic;
                        vodYear = d.year;
                        vodScore = d.score;
                        vodLang = d.lang;
                        isSeries = series;
                        epIndex = targetIdx;
                        startPlayback(epIndex);
                    });
                } catch (final Throwable t) {
                    runOnUiThread(() -> {
                        if (isFinishing()) return;
                        if (dedicatedLoaderOverlay != null) dedicatedLoaderOverlay.setVisibility(View.GONE);
                        Toast.makeText(PlayerActivity.this, "Load failed: " + t.getMessage(), Toast.LENGTH_LONG).show();
                        finish();
                    });
                }
            });
            return;
        }
        releasePlayer();
        handler.removeCallbacks(loadTimeoutTask);
        handler.postDelayed(loadTimeoutTask, isTorrentMode ? 40000L : 15000L);
        isPrepared = false;
        virtualSeekPosMs = -1L;
        sessionBasePosMs = -1L;
        isSeeking = false;
        if (seekHud != null) seekHud.setVisibility(View.GONE);

        if (initialResumeMs >= 0L) {
            pendingSeekMs = initialResumeMs;
            initialResumeMs = -1L;
        } else if (pendingSeekMs <= 0L) {
            pendingSeekMs = vodId > 0 ? WatchHistoryDb.get(this).getEpisodePosition(vodId, index) : 0L;
        }
        if (estimatedDurationMs <= 0L && vodId > 0) {
            WatchHistoryDb.WatchEntry he = WatchHistoryDb.get(this).getLatestForVod(vodId, index);
            if (he != null && he.durationMs > 0L) estimatedDurationMs = he.durationMs;
        }
        updatePreloadSeekBarUi();
        if (seekBar != null) seekBar.requestFocus();
        seekSettled = pendingSeekMs < 3000L;
        lastDbSaveAtMs = 0L;

        audioTrackIndices.clear();
        audioTrackLabels.clear();
        audioChoice = -1;
        subTrackIndices.clear();
        subTrackLabels.clear();
        btnAudio.setText("Audio: Default");
        btnSub.setText("Subtitles");
        activeOpenSubCues = null;
        embeddedSubText = "";
        subPreviewText = "";
        subPreviewUntilMs = 0L;
        showSubtitleText("");
        if (cachedOpenSubEp != index) {
            cachedOpenSubs = null;
            cachedOpenSubEp = -1;
        }

        // Auto-restore cached subtitle from DB if previously saved (or download from synced URL)
        if (vodId > 0) {
            WatchHistoryDb.WatchEntry hEntry = WatchHistoryDb.get(this).getLatestForVod(vodId, index);
            if (hEntry != null && !TextUtils.isEmpty(hEntry.subPath)) {
                java.io.File sf = new java.io.File(hEntry.subPath);
                if (sf.exists()) {
                    try {
                        String srtContent = new String(java.nio.file.Files.readAllBytes(sf.toPath()), "UTF-8");
                        List<OpenSubHelper.Cue> cues = OpenSubHelper.parseSrt(srtContent);
                        if (!cues.isEmpty()) {
                            activeOpenSubCues = cues;
                            currentSubPath = hEntry.subPath;
                            currentSubName = !TextUtils.isEmpty(hEntry.subName) ? hEntry.subName : "Saved";
                            btnSub.setText(currentSubName);
                            Log.i(TAG, "Restored cached subtitle: " + currentSubName + " (" + cues.size() + " cues)");
                        }
                    } catch (Throwable t) {
                        Log.w(TAG, "Failed reading cached subtitle: " + t.getMessage());
                    }
                }
            }
            if (activeOpenSubCues == null && hEntry != null && !TextUtils.isEmpty(hEntry.subSourceUrl)) {
                final String syncSubUrl = hEntry.subSourceUrl;
                final String syncSubName = !TextUtils.isEmpty(hEntry.subName) ? hEntry.subName : "Synced";
                final int targetEp = index;
                subExec.execute(() -> {
                    try {
                        String rawSrt = OpenSubHelper.httpGetText(syncSubUrl);
                        List<OpenSubHelper.Cue> cues = OpenSubHelper.parseSrt(rawSrt);
                        if (!cues.isEmpty()) {
                            java.io.File subDir = new java.io.File(getCacheDir(), "subs");
                            if (!subDir.exists()) subDir.mkdirs();
                            java.io.File subFile = new java.io.File(subDir, "vod_" + vodId + "_s" + seasonNum + "_e" + targetEp + ".srt");
                            try (java.io.FileOutputStream fos = new java.io.FileOutputStream(subFile)) {
                                fos.write(rawSrt.getBytes("UTF-8"));
                            }
                            runOnUiThread(() -> {
                                if (isFinishing() || epIndex != targetEp) return;
                                activeOpenSubCues = cues;
                                currentSubPath = subFile.getAbsolutePath();
                                currentSubName = syncSubName;
                                btnSub.setText(currentSubName);
                            });
                        }
                    } catch (Throwable ignored) {}
                });
            }
        }
        if (isTorrentMode) {
            bufferingSpinner.setVisibility(View.GONE);
            if (dedicatedLoaderOverlay != null) dedicatedLoaderOverlay.setVisibility(View.VISIBLE);
            handler.removeCallbacks(torrPollTask);
            handler.post(torrPollTask);
        } else {
            bufferingSpinner.setVisibility(View.VISIBLE);
            if (dedicatedLoaderOverlay != null) dedicatedLoaderOverlay.setVisibility(View.GONE);
        }

        tvTitle.setText(formatCurrentEpisodeTitle());
        buildPortraitBottomView();
        btnPrevEp.setVisibility(index > 0 ? View.VISIBLE : View.GONE);
        btnNextEp.setVisibility(index + 1 < urls.size() ? View.VISIBLE : View.GONE);

        final String rawUrl = urls.get(index);
        final boolean isLocalFile = rawUrl != null && (rawUrl.startsWith("/") || rawUrl.startsWith("file://"));
        final String streamUrl;
        if (isLocalFile) {
            streamUrl = rawUrl.startsWith("file://") ? rawUrl.substring(7) : rawUrl;
            Log.i(TAG, "Starting local offline playback: " + streamUrl);
        } else if (rawUrl != null && (rawUrl.startsWith("http://127.0.0.1:8090") || rawUrl.startsWith("http://localhost:8090"))) {
            streamUrl = rawUrl;
            Log.i(TAG, "Starting direct TorrServer stream: " + streamUrl);
        } else {
            final String pphlsUrl = FilmApi.proxyStreamUrl(rawUrl);
            streamUrl = LocalRangeProxy.get().wrap(pphlsUrl);
            Log.i(TAG, "Starting stream: " + streamUrl + " (via " + pphlsUrl + ")");
        }

        try {
            player = new MediaPlayer();
            player.setAudioStreamType(AudioManager.STREAM_MUSIC);
            player.setDisplay(surfaceHolder);
            player.setScreenOnWhilePlaying(true);
            if (isLocalFile) {
                java.io.File lf = new java.io.File(streamUrl);
                if (lf.exists()) {
                    try (java.io.FileInputStream fis = new java.io.FileInputStream(lf)) {
                        player.setDataSource(fis.getFD());
                    }
                } else {
                    player.setDataSource(streamUrl);
                }
            } else {
                player.setDataSource(streamUrl);
            }
            player.setOnVideoSizeChangedListener((mp, w, h) -> {
                videoW = w;
                videoH = h;
                applyVideoSize();
            });
            player.setOnTimedTextListener((mp, timedText) -> {
                final String txt = (timedText != null && timedText.getText() != null)
                        ? timedText.getText().replaceAll("<[^>]+>", "").trim()
                        : "";
                handler.post(() -> {
                    embeddedSubText = txt;
                    if (activeOpenSubCues == null) {
                        showSubtitleText(embeddedSubText);
                    }
                });
            });
            player.setOnInfoListener((mp, what, extra) -> {
                if (what == MediaPlayer.MEDIA_INFO_BUFFERING_START) {
                    bufferingSpinner.setVisibility(View.VISIBLE);
                } else if (what == MediaPlayer.MEDIA_INFO_BUFFERING_END || what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
                    bufferingSpinner.setVisibility(View.GONE);
                }
                return false;
            });
            player.setOnBufferingUpdateListener((mp, percent) -> {
                if (seekBar != null && isPrepared) {
                    seekBar.setSecondaryProgress(percent * 10);
                }
            });
            player.setOnSeekCompleteListener(mp -> {
                int pos = 0;
                try { pos = mp.getCurrentPosition(); } catch (Throwable ignored) {}
                Log.i("NaveenFlix", "SEEK_COMPLETE pos=" + pos + " hasPending=" + hasPendingSeek);
                if (!hasPendingSeek) {
                    handler.removeCallbacks(clearSeekingSafetyTask);
                    isSeeking = false;
                }
            });
            player.setOnPreparedListener(mp -> {
                handler.removeCallbacks(loadTimeoutTask);
                isPrepared = true;
                torrRetryCount = 0;
                cdnRetryCount = 0;
                handler.removeCallbacks(torrPollTask);
                bufferingSpinner.setVisibility(View.GONE);
                if (dedicatedLoaderOverlay != null) dedicatedLoaderOverlay.setVisibility(View.GONE);
                inspectTracks();
                handler.postDelayed(this::inspectTracks, 1500);
                handler.postDelayed(this::inspectTracks, 3500);
                int dur = 0;
                try {
                    dur = mp.getDuration();
                } catch (Throwable ignored) {
                }
                if (pendingSeekMs >= 3000L && (dur <= 0 || pendingSeekMs < dur - 10000L)) {
                    try {
                        lastCommittedSeekPosMs = pendingSeekMs;
                        suppressProgressSyncUntilMs = SystemClock.elapsedRealtime() + 1800L;
                        mp.seekTo((int) pendingSeekMs);
                        Toast.makeText(this, "Resuming from " + fmtTime((int) pendingSeekMs), Toast.LENGTH_SHORT).show();
                    } catch (Throwable ignored) {
                    }
                }
                if (suppressAutoPlayOnPrepare) {
                    suppressAutoPlayOnPrepare = false;
                    wasPlayingBeforeSeek = false;
                    setPlayPauseBtnState(false);
                    updateCenterPauseHud();
                } else {
                    mp.start();
                    wasPlayingBeforeSeek = true;
                    setPlayPauseBtnState(true);
                }
                saveProgressRecord(pendingSeekMs, Math.max(0L, dur), false);
                if (btnPortraitPlay != null) btnPortraitPlay.setText(mp.isPlaying() ? "\u23F8" : "\u25B6");
                if (seekBar != null) seekBar.requestFocus();
                else btnPlayPause.requestFocus();
                resetHideTimer();
            });
            player.setOnCompletionListener(mp -> {
                saveCompletedEpisode();
                if (epIndex + 1 < urls.size()) {
                    switchEpisode(epIndex + 1);
                } else {
                    setOsdVisible(true);
                    setPlayPauseBtnState(false);
                }
            });
            player.setOnErrorListener((mp, what, extra) -> {
                Log.w(TAG, "MediaPlayer onError: what=" + what + ", extra=" + extra);
                if (isTorrentMode && torrRetryCount < 8) {
                    torrRetryCount++;
                    if (dedicatedLoaderOverlay != null) dedicatedLoaderOverlay.setVisibility(View.VISIBLE);
                    bufferingSpinner.setVisibility(View.GONE);
                    handler.postDelayed(() -> {
                        if (!isFinishing() && !isDestroyed()) {
                            startPlayback(index);
                        }
                    }, 2500);
                    return true;
                }
                if (!isTorrentMode && cdnRetryCount < 3) {
                    cdnRetryCount++;
                    String curRef = (urls != null && index >= 0 && index < urls.size()) ? urls.get(index) : "";
                    LocalRangeProxy.get().invalidateStream(curRef, cdnRetryCount >= 1);
                    bufferingSpinner.setVisibility(View.VISIBLE);
                    long delayMs = cdnRetryCount == 1 ? 600L : (cdnRetryCount == 2 ? 1200L : 2000L);
                    handler.postDelayed(() -> {
                        if (!isFinishing() && !isDestroyed()) {
                            startPlayback(index);
                        }
                    }, delayMs);
                    return true;
                }
                bufferingSpinner.setVisibility(View.GONE);
                Toast.makeText(this, "Playback error (" + what + "/" + extra + ")", Toast.LENGTH_LONG).show();
                setOsdVisible(true);
                return true;
            });
            player.prepareAsync();
            handler.removeCallbacks(tickTask);
            handler.post(tickTask);
        } catch (Throwable t) {
            bufferingSpinner.setVisibility(View.GONE);
            Toast.makeText(this, "Player failed: " + t.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void inspectTracks() {
        if (player == null) return;
        try {
            MediaPlayer.TrackInfo[] info = player.getTrackInfo();
            if (info == null) return;

            audioTrackIndices.clear();
            audioTrackLabels.clear();
            subTrackIndices.clear();
            subTrackLabels.clear();

            for (int i = 0; i < info.length; i++) {
                int t = info[i].getTrackType();
                String lang = info[i].getLanguage();
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
                    try {
                        MediaFormat fmt = info[i].getFormat();
                        if (fmt != null) {
                            if (fmt.containsKey("title") && !TextUtils.isEmpty(fmt.getString("title"))) {
                                lang = fmt.getString("title");
                            } else if (fmt.containsKey(MediaFormat.KEY_LANGUAGE) && !TextUtils.isEmpty(fmt.getString(MediaFormat.KEY_LANGUAGE))) {
                                lang = fmt.getString(MediaFormat.KEY_LANGUAGE);
                            }
                        }
                    } catch (Throwable ignored) {}
                }
                if (TextUtils.isEmpty(lang) || "und".equalsIgnoreCase(lang)) {
                    lang = "Track " + (i + 1);
                }
                if (t == MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_AUDIO) {
                    audioTrackIndices.add(Integer.valueOf(i));
                    audioTrackLabels.add(lang.toUpperCase(Locale.US));
                } else if (t == MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_TIMEDTEXT
                        || t == MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_SUBTITLE) {
                    subTrackIndices.add(Integer.valueOf(i));
                    subTrackLabels.add(lang.toUpperCase(Locale.US));
                }
            }
            if (!audioTrackLabels.isEmpty()) {
                if (audioChoice < 0 || audioChoice >= audioTrackLabels.size()) {
                    audioChoice = 0;
                    int preferredIndex = -1;
                    String prefLangCode = BackendApiClient.get().getPreferredLanguage(this);

                    // Priority 1: User's Preferred Content Language from Profile Settings
                    for (int i = 0; i < audioTrackLabels.size(); i++) {
                        String label = audioTrackLabels.get(i).toUpperCase(Locale.US);
                        if (matchesAudioLang(label, prefLangCode)) {
                            preferredIndex = i;
                            break;
                        }
                    }

                    // Priority 2: Fallback to ENGLISH / ENG / EN
                    if (preferredIndex < 0 && !"en".equalsIgnoreCase(prefLangCode)) {
                        for (int i = 0; i < audioTrackLabels.size(); i++) {
                            String label = audioTrackLabels.get(i).toUpperCase(Locale.US);
                            if (matchesAudioLang(label, "en")) {
                                preferredIndex = i;
                                break;
                            }
                        }
                    }

                    if (preferredIndex >= 0) {
                        audioChoice = preferredIndex;
                        try {
                            player.selectTrack(audioTrackIndices.get(audioChoice).intValue());
                            long curPos = player.getCurrentPosition();
                            player.seekTo((int) curPos);
                        } catch (Throwable ignored) {}
                    }
                }

                btnAudio.setText("Audio: " + audioTrackLabels.get(audioChoice)
                        + (audioTrackLabels.size() > 1 ? " (" + (audioChoice + 1) + "/" + audioTrackLabels.size() + ")" : ""));
            }
            btnSub.setVisibility(View.VISIBLE);
        } catch (Throwable ignored) {
        }
    }

    private static boolean matchesAudioLang(String label, String code) {
        if (TextUtils.isEmpty(label) || TextUtils.isEmpty(code)) return false;
        String c = code.toLowerCase(Locale.US).trim();
        if ("ta".equals(c)) return label.contains("TAMIL") || label.contains("TAM") || label.equals("TA");
        if ("en".equals(c)) return label.contains("ENGLISH") || label.contains("ENG") || label.equals("EN");
        if ("hi".equals(c)) return label.contains("HINDI") || label.contains("HIN") || label.equals("HI");
        if ("te".equals(c)) return label.contains("TELUGU") || label.contains("TEL") || label.equals("TE");
        if ("ml".equals(c)) return label.contains("MALAYALAM") || label.contains("MAL") || label.equals("ML");
        if ("kn".equals(c)) return label.contains("KANNADA") || label.contains("KAN") || label.equals("KN");
        return label.contains(c.toUpperCase(Locale.US));
    }

    private void cycleAudioTrack() {
        if (!isPrepared || player == null || audioTrackIndices.isEmpty()) {
            Toast.makeText(this, "No alternate audio tracks available", Toast.LENGTH_SHORT).show();
            return;
        }
        audioChoice = (audioChoice + 1) % audioTrackIndices.size();
        try {
            int track = audioTrackIndices.get(audioChoice).intValue();
            player.selectTrack(track);
            // Micro-seek forces NuPlayer demuxer/decoder pipeline to flush and re-sync
            long curPos = player.getCurrentPosition();
            player.seekTo((int) curPos);
            String label = audioTrackLabels.get(audioChoice);
            btnAudio.setText("Audio: " + label + (audioTrackIndices.size() > 1 ? " (" + (audioChoice + 1) + "/" + audioTrackIndices.size() + ")" : ""));
            Toast.makeText(this, "Audio Track: " + label, Toast.LENGTH_SHORT).show();
        } catch (Throwable t) {
            Toast.makeText(this, "Audio switch failed: " + t.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void cycleSubTrack() {
        if (!isPrepared || player == null || subTrackIndices.isEmpty()) return;
        try {
            if (subChoice >= 0 && subChoice < subTrackIndices.size()) {
                player.deselectTrack(subTrackIndices.get(subChoice).intValue());
            }
            subChoice++;
            if (subChoice >= subTrackIndices.size()) {
                subChoice = -1;
                btnSub.setText("Sub: Off");
                embeddedSubText = "";
                if (activeOpenSubCues == null) {
                    showSubtitleText("");
                }
            } else {
                activeOpenSubCues = null;
                subPreviewUntilMs = 0L;
                player.selectTrack(subTrackIndices.get(subChoice).intValue());
                String label = subTrackLabels.get(subChoice);
                btnSub.setText("Sub: " + label);
                Toast.makeText(this, "Subtitle: " + label, Toast.LENGTH_SHORT).show();
            }
        } catch (Throwable ignored) {
        }
    }

    private void toggleOrientation() {
        isLandscape = !isLandscape;
        setRequestedOrientation(isLandscape
                ? ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                : ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        updateLayoutForOrientation();
        resetHideTimer();
    }

    private void updateRotateLabel() {
        if (btnRotate != null) {
            btnRotate.setText(isLandscape ? "🗗 Portrait" : "⛶ Fullscreen");
        }
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        isLandscape = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE;
        updateLayoutForOrientation();
    }

    private int getStatusBarHeight() {
        int result = 0;
        int resourceId = getResources().getIdentifier("status_bar_height", "dimen", "android");
        if (resourceId > 0) {
            result = getResources().getDimensionPixelSize(resourceId);
        }
        return result;
    }

    private void updateLayoutForOrientation() {
        boolean tv = UiHelper.isTv(this);
        if (tv || isLandscape) {
            if (videoContainer != null) {
                LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT);
                videoContainer.setLayoutParams(vlp);
                videoContainer.setPadding(0, 0, 0, 0);
            }
            if (portraitBottomScroll != null) {
                portraitBottomScroll.setVisibility(View.GONE);
            }
            if (btnScroll != null) {
                btnScroll.setVisibility(View.VISIBLE);
            }
            if (btnSettingsTop != null) btnSettingsTop.setVisibility(View.GONE);
            if (btnSettingsBottom != null) btnSettingsBottom.setVisibility(View.VISIBLE);
            if (btnSeekNextEp != null) btnSeekNextEp.setVisibility(View.GONE);
            if (btnSeekFullscreen != null) btnSeekFullscreen.setVisibility(View.GONE);
            if (osdBottom != null) {
                GradientDrawable botScrim = new GradientDrawable(
                        GradientDrawable.Orientation.BOTTOM_TOP,
                        new int[]{Color.parseColor("#D9000000"), Color.parseColor("#66000000"), Color.TRANSPARENT});
                osdBottom.setBackground(botScrim);
            }
            setImmersive();
        } else {
            int sw = getResources().getDisplayMetrics().widthPixels;
            int sbH = getStatusBarHeight();
            // 20% taller video container + status bar padding to prevent notch and status bar cutoff
            int vh = Math.round((sw * 9f / 16f) * 1.20f) + sbH;
            if (videoContainer != null) {
                LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, vh);
                videoContainer.setLayoutParams(vlp);
                videoContainer.setPadding(0, sbH, 0, 0);
            }
            if (portraitBottomScroll != null) {
                portraitBottomScroll.setVisibility(View.VISIBLE);
            }
            if (btnScroll != null) {
                btnScroll.setVisibility(View.GONE);
            }
            if (btnSettingsTop != null) btnSettingsTop.setVisibility(View.VISIBLE);
            if (btnSettingsBottom != null) btnSettingsBottom.setVisibility(View.GONE);
            boolean hasNext = isSeries && urls != null && epIndex + 1 < urls.size();
            if (btnSeekNextEp != null) btnSeekNextEp.setVisibility(hasNext ? View.VISIBLE : View.GONE);
            if (btnSeekFullscreen != null) btnSeekFullscreen.setVisibility(View.VISIBLE);
            if (osdBottom != null) {
                osdBottom.setBackgroundColor(Color.TRANSPARENT);
            }
            clearImmersive();
        }
        updateRotateLabel();
        if (videoContainer != null) {
            videoContainer.post(this::applyVideoSize);
        }
    }

    private void clearImmersive() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
            getWindow().setStatusBarColor(Color.parseColor("#0A0708"));
            getWindow().setNavigationBarColor(Color.parseColor("#0A0708"));
        }
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
    }

    private void applyVideoSize() {
        ViewGroup container = videoContainer != null ? videoContainer : root;
        if (container == null) return;
        int rw = container.getWidth();
        int rh = container.getHeight();
        if (rw <= 0 || rh <= 0 || videoW <= 0 || videoH <= 0) return;

        int baseW = rw;
        int baseH = rh;
        if (!fillScreen) {
            float vAspect = (float) videoW / (float) videoH;
            float sAspect = (float) rw / (float) rh;
            if (vAspect > sAspect) {
                baseH = Math.round(rw / vAspect);
            } else {
                baseW = Math.round(rh * vAspect);
            }
        }
        int finalW = Math.max(10, Math.round(baseW * zoomScaleX));
        int finalH = Math.max(10, Math.round(baseH * zoomScaleY));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(finalW, finalH, Gravity.CENTER);
        surfaceView.setLayoutParams(lp);
    }

    private void updateZoomButtonLabel() {
        if (btnZoom == null) return;
        if (zoomScaleX == 1.0f && zoomScaleY == 1.0f) {
            btnZoom.setText(fillScreen ? "Aspect: Fill 16:9" : "Aspect: Fit");
        } else if (zoomScaleX == zoomScaleY) {
            btnZoom.setText("Zoom: " + Math.round(zoomScaleX * 100f) + "%");
        } else {
            btnZoom.setText(Math.round(zoomScaleX * 100f) + "% x " + Math.round(zoomScaleY * 100f) + "%");
        }
    }

    private void showZoomDialog() {
        final Dialog dlg = new Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        Window w = dlg.getWindow();
        if (w != null) w.setBackgroundDrawableResource(android.R.color.transparent);

        FrameLayout fl = new FrameLayout(this);
        fl.setBackgroundColor(Color.parseColor("#CC050811"));

        ScrollView sv = new ScrollView(this);
        boolean isTv = UiHelper.isTv(this);
        int maxW = getResources().getDisplayMetrics().widthPixels - UiHelper.dp(this, 32);
        int dlgW = isTv ? UiHelper.dp(this, 440) : Math.min(maxW, UiHelper.dp(this, 400));
        FrameLayout.LayoutParams svlp = new FrameLayout.LayoutParams(
                dlgW, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        sv.setLayoutParams(svlp);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(UiHelper.dp(this, 24), UiHelper.dp(this, 20), UiHelper.dp(this, 24), UiHelper.dp(this, 20));

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#0B0C0E"));
        bg.setCornerRadius(UiHelper.dp(this, 14));
        bg.setStroke(UiHelper.dp(this, 1), Color.parseColor("#2E323B"));
        box.setBackground(bg);

        TextView tvHeading = new TextView(this);
        tvHeading.setText("Video Zoom & Aspect Ratio");
        PlayerIcons.setStartIcon(tvHeading, PlayerIcons.ZOOM, 18, PlayerIcons.ICON_LIGHT_RED);
        tvHeading.setTextColor(Color.WHITE);
        tvHeading.setTextSize(17f);
        tvHeading.setTypeface(Typeface.DEFAULT_BOLD);
        tvHeading.setPadding(0, 0, 0, UiHelper.dp(this, 14));
        box.addView(tvHeading);

        // Aspect Presets Row
        TextView tvPresetsLabel = new TextView(this);
        tvPresetsLabel.setText("Presets:");
        tvPresetsLabel.setTextColor(Color.parseColor("#9CB1CD"));
        tvPresetsLabel.setTextSize(12f);
        box.addView(tvPresetsLabel);

        LinearLayout presetsRow = new LinearLayout(this);
        presetsRow.setOrientation(LinearLayout.HORIZONTAL);
        presetsRow.setPadding(0, UiHelper.dp(this, 6), 0, UiHelper.dp(this, 14));

        TextView btnFit = UiHelper.createPillButton(this, "Fit");
        TextView btnFill = UiHelper.createPillButton(this, "Fill 16:9");
        TextView btnPreset125 = UiHelper.createPillButton(this, "125%");
        TextView btnPreset150 = UiHelper.createPillButton(this, "150%");

        presetsRow.addView(btnFit);
        presetsRow.addView(btnFill);
        presetsRow.addView(btnPreset125);
        presetsRow.addView(btnPreset150);
        box.addView(presetsRow);

        // Linked Zoom Toggle Row
        LinearLayout linkRow = new LinearLayout(this);
        linkRow.setOrientation(LinearLayout.HORIZONTAL);
        linkRow.setGravity(Gravity.CENTER_VERTICAL);
        linkRow.setPadding(0, 0, 0, UiHelper.dp(this, 12));

        TextView btnLinkToggle = UiHelper.createPillButton(this, isLinkedZoom ? "🔗 Linked Zoom: ON (Uniform)" : "🔓 Linked Zoom: OFF (Separate X/Y)");
        linkRow.addView(btnLinkToggle);
        box.addView(linkRow);

        // Zoom Controls Container
        final LinearLayout controlsContainer = new LinearLayout(this);
        controlsContainer.setOrientation(LinearLayout.VERTICAL);
        box.addView(controlsContainer);

        final Runnable updateUi = new Runnable() {
            @Override
            public void run() {
                controlsContainer.removeAllViews();
                btnLinkToggle.setText(isLinkedZoom ? "🔗 Linked Zoom: ON (Uniform)" : "🔓 Linked Zoom: OFF (Separate X/Y)");
                btnLinkToggle.setSelected(isLinkedZoom);

                if (isLinkedZoom) {
                    LinearLayout row = new LinearLayout(PlayerActivity.this);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(0, UiHelper.dp(PlayerActivity.this, 6), 0, UiHelper.dp(PlayerActivity.this, 6));

                    TextView tvLbl = new TextView(PlayerActivity.this);
                    tvLbl.setText("Uniform Zoom:");
                    tvLbl.setTextColor(Color.WHITE);
                    tvLbl.setTextSize(14f);
                    tvLbl.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
                    row.addView(tvLbl);

                    TextView btnMinus = UiHelper.createPillButton(PlayerActivity.this, "➖ -5%");
                    final TextView tvVal = new TextView(PlayerActivity.this);
                    tvVal.setText(Math.round(zoomScaleX * 100f) + "%");
                    tvVal.setTextColor(Color.parseColor("#FFD54F"));
                    tvVal.setTextSize(15f);
                    tvVal.setTypeface(Typeface.DEFAULT_BOLD);
                    tvVal.setGravity(Gravity.CENTER);
                    tvVal.setPadding(UiHelper.dp(PlayerActivity.this, 12), 0, UiHelper.dp(PlayerActivity.this, 12), 0);
                    TextView btnPlus = UiHelper.createPillButton(PlayerActivity.this, "➕ +5%");

                    btnMinus.setOnClickListener(v -> {
                        zoomScaleX = Math.max(0.5f, zoomScaleX - 0.05f);
                        zoomScaleY = zoomScaleX;
                        applyVideoSize();
                        updateZoomButtonLabel();
                        tvVal.setText(Math.round(zoomScaleX * 100f) + "%");
                    });
                    btnPlus.setOnClickListener(v -> {
                        zoomScaleX = Math.min(3.0f, zoomScaleX + 0.05f);
                        zoomScaleY = zoomScaleX;
                        applyVideoSize();
                        updateZoomButtonLabel();
                        tvVal.setText(Math.round(zoomScaleX * 100f) + "%");
                    });

                    row.addView(btnMinus);
                    row.addView(tvVal);
                    row.addView(btnPlus);
                    controlsContainer.addView(row);
                } else {
                    // Horizontal (X)
                    LinearLayout rowX = new LinearLayout(PlayerActivity.this);
                    rowX.setOrientation(LinearLayout.HORIZONTAL);
                    rowX.setGravity(Gravity.CENTER_VERTICAL);
                    rowX.setPadding(0, UiHelper.dp(PlayerActivity.this, 6), 0, UiHelper.dp(PlayerActivity.this, 6));

                    TextView tvLblX = new TextView(PlayerActivity.this);
                    tvLblX.setText("↔ Width (X):");
                    tvLblX.setTextColor(Color.WHITE);
                    tvLblX.setTextSize(14f);
                    tvLblX.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
                    rowX.addView(tvLblX);

                    TextView btnMinusX = UiHelper.createPillButton(PlayerActivity.this, "➖ -5%");
                    final TextView tvValX = new TextView(PlayerActivity.this);
                    tvValX.setText(Math.round(zoomScaleX * 100f) + "%");
                    tvValX.setTextColor(Color.parseColor("#4FC3F7"));
                    tvValX.setTextSize(15f);
                    tvValX.setTypeface(Typeface.DEFAULT_BOLD);
                    tvValX.setGravity(Gravity.CENTER);
                    tvValX.setPadding(UiHelper.dp(PlayerActivity.this, 12), 0, UiHelper.dp(PlayerActivity.this, 12), 0);
                    TextView btnPlusX = UiHelper.createPillButton(PlayerActivity.this, "➕ +5%");

                    btnMinusX.setOnClickListener(v -> {
                        zoomScaleX = Math.max(0.5f, zoomScaleX - 0.05f);
                        applyVideoSize();
                        updateZoomButtonLabel();
                        tvValX.setText(Math.round(zoomScaleX * 100f) + "%");
                    });
                    btnPlusX.setOnClickListener(v -> {
                        zoomScaleX = Math.min(3.0f, zoomScaleX + 0.05f);
                        applyVideoSize();
                        updateZoomButtonLabel();
                        tvValX.setText(Math.round(zoomScaleX * 100f) + "%");
                    });
                    rowX.addView(btnMinusX);
                    rowX.addView(tvValX);
                    rowX.addView(btnPlusX);
                    controlsContainer.addView(rowX);

                    // Vertical (Y)
                    LinearLayout rowY = new LinearLayout(PlayerActivity.this);
                    rowY.setOrientation(LinearLayout.HORIZONTAL);
                    rowY.setGravity(Gravity.CENTER_VERTICAL);
                    rowY.setPadding(0, UiHelper.dp(PlayerActivity.this, 6), 0, UiHelper.dp(PlayerActivity.this, 6));

                    TextView tvLblY = new TextView(PlayerActivity.this);
                    tvLblY.setText("↕ Height (Y):");
                    tvLblY.setTextColor(Color.WHITE);
                    tvLblY.setTextSize(14f);
                    tvLblY.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
                    rowY.addView(tvLblY);

                    TextView btnMinusY = UiHelper.createPillButton(PlayerActivity.this, "➖ -5%");
                    final TextView tvValY = new TextView(PlayerActivity.this);
                    tvValY.setText(Math.round(zoomScaleY * 100f) + "%");
                    tvValY.setTextColor(Color.parseColor("#81C784"));
                    tvValY.setTextSize(15f);
                    tvValY.setTypeface(Typeface.DEFAULT_BOLD);
                    tvValY.setGravity(Gravity.CENTER);
                    tvValY.setPadding(UiHelper.dp(PlayerActivity.this, 12), 0, UiHelper.dp(PlayerActivity.this, 12), 0);
                    TextView btnPlusY = UiHelper.createPillButton(PlayerActivity.this, "➕ +5%");

                    btnMinusY.setOnClickListener(v -> {
                        zoomScaleY = Math.max(0.5f, zoomScaleY - 0.05f);
                        applyVideoSize();
                        updateZoomButtonLabel();
                        tvValY.setText(Math.round(zoomScaleY * 100f) + "%");
                    });
                    btnPlusY.setOnClickListener(v -> {
                        zoomScaleY = Math.min(3.0f, zoomScaleY + 0.05f);
                        applyVideoSize();
                        updateZoomButtonLabel();
                        tvValY.setText(Math.round(zoomScaleY * 100f) + "%");
                    });
                    rowY.addView(btnMinusY);
                    rowY.addView(tvValY);
                    rowY.addView(btnPlusY);
                    controlsContainer.addView(rowY);
                }
            }
        };

        btnLinkToggle.setOnClickListener(v -> {
            isLinkedZoom = !isLinkedZoom;
            if (isLinkedZoom) {
                zoomScaleY = zoomScaleX;
                applyVideoSize();
                updateZoomButtonLabel();
            }
            updateUi.run();
        });

        btnFit.setOnClickListener(v -> {
            fillScreen = false;
            zoomScaleX = 1.0f;
            zoomScaleY = 1.0f;
            applyVideoSize();
            updateZoomButtonLabel();
            updateUi.run();
        });

        btnFill.setOnClickListener(v -> {
            fillScreen = true;
            zoomScaleX = 1.0f;
            zoomScaleY = 1.0f;
            applyVideoSize();
            updateZoomButtonLabel();
            updateUi.run();
        });

        btnPreset125.setOnClickListener(v -> {
            zoomScaleX = 1.25f;
            zoomScaleY = 1.25f;
            applyVideoSize();
            updateZoomButtonLabel();
            updateUi.run();
        });

        btnPreset150.setOnClickListener(v -> {
            zoomScaleX = 1.50f;
            zoomScaleY = 1.50f;
            applyVideoSize();
            updateZoomButtonLabel();
            updateUi.run();
        });

        updateUi.run();

        LinearLayout bottomRow = new LinearLayout(this);
        bottomRow.setOrientation(LinearLayout.HORIZONTAL);
        bottomRow.setGravity(Gravity.END);
        bottomRow.setPadding(0, UiHelper.dp(this, 16), 0, 0);

        TextView btnReset = UiHelper.createPillButton(this, "Reset");
        PlayerIcons.setStartIcon(btnReset, PlayerIcons.REFRESH, 14, PlayerIcons.ICON_LIGHT_RED);
        btnReset.setOnClickListener(v -> {
            fillScreen = false;
            zoomScaleX = 1.0f;
            zoomScaleY = 1.0f;
            applyVideoSize();
            updateZoomButtonLabel();
            updateUi.run();
        });

        TextView btnDone = UiHelper.createPillButton(this, "✓ Done");
        btnDone.setOnClickListener(v -> dlg.dismiss());

        bottomRow.addView(btnReset);
        bottomRow.addView(btnDone);
        box.addView(bottomRow);

        sv.addView(box);
        fl.addView(sv);
        dlg.setContentView(fl);
        dlg.show();
        UiHelper.wireTvDialog(dlg, fl, box);
    }

    private void showEpisodesDialog() {
        if (urls == null || urls.isEmpty()) {
            Toast.makeText(this, "No episodes list available", Toast.LENGTH_SHORT).show();
            return;
        }

        if (!isLandscape && !UiHelper.isTv(this) && portraitBottomScroll != null && portraitEpisodesList != null) {
            portraitBottomScroll.smoothScrollTo(0, portraitEpisodesList.getTop());
            return;
        }

        final Dialog dlg = new Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        Window w = dlg.getWindow();
        if (w != null) w.setBackgroundDrawableResource(android.R.color.transparent);

        FrameLayout rootFl = new FrameLayout(this);
        rootFl.setBackgroundColor(Color.parseColor("#99000000"));

        boolean tv = UiHelper.isTv(this);
        int drawerW = Math.min(UiHelper.dp(this, 540), (int)(getResources().getDisplayMetrics().widthPixels * 0.72f));
        FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(drawerW, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.RIGHT);

        LinearLayout drawer = new LinearLayout(this);
        drawer.setOrientation(LinearLayout.VERTICAL);
        drawer.setLayoutParams(dlp);
        GradientDrawable dbg = new GradientDrawable();
        dbg.setColor(Color.parseColor("#F50A0708"));
        dbg.setStroke(UiHelper.dp(this, 1), Color.parseColor("#2A181B"));
        drawer.setBackground(dbg);
        drawer.setPadding(UiHelper.dp(this, 20), UiHelper.dp(this, 16), UiHelper.dp(this, 20), UiHelper.dp(this, 16));

        LinearLayout headerRow = new LinearLayout(this);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        headerRow.setPadding(0, 0, 0, UiHelper.dp(this, 14));

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tclp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        titleCol.setLayoutParams(tclp);

        TextView tvHeading = new TextView(this);
        tvHeading.setText("Episodes (" + urls.size() + ")");
        tvHeading.setTextColor(Color.WHITE);
        tvHeading.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f);
        tvHeading.setTypeface(Typeface.DEFAULT_BOLD);
        titleCol.addView(tvHeading);

        TextView tvSub = new TextView(this);
        tvSub.setText(vodTitle + " · " + (seasonNum == 0 ? "Specials" : ("Season " + seasonNum)));
        tvSub.setTextColor(Color.parseColor("#FF483E"));
        tvSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        titleCol.addView(tvSub);

        headerRow.addView(titleCol);

        TextView btnClose = UiHelper.createPillButton(this, "Close");
        PlayerIcons.setStartIcon(btnClose, PlayerIcons.CLOSE, 14, Color.WHITE);
        btnClose.setOnClickListener(v -> dlg.dismiss());
        headerRow.addView(btnClose);

        drawer.addView(headerRow);

        ScrollView sv = new ScrollView(this);
        sv.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        sv.setVerticalScrollBarEnabled(true);

        LinearLayout listCol = new LinearLayout(this);
        listCol.setOrientation(LinearLayout.VERTICAL);
        View focusedItem = null;

        for (int i = 0; i < urls.size(); i++) {
            final int targetIdx = i;
            final boolean isCurrent = (i == epIndex);
            int epNum = parseEpNumber(i);

            String rawTitle = (epTitles != null && i < epTitles.size() && !TextUtils.isEmpty(epTitles.get(i)))
                    ? epTitles.get(i) : ("Episode " + epNum);
            String epClean = rawTitle.replaceFirst("(?i)^s\\s*\\d+[:\\s._-]*e(?:p|pisode)?\\s*\\d+\\s*[-–:]?\\s*", "").trim();
            epClean = epClean.replaceFirst("(?i)^ep(?:isode)?\\s*\\d+\\s*[-–:]?\\s*", "").trim();
            if (TextUtils.isEmpty(epClean) || epClean.matches("^\\d+$")) {
                epClean = seasonNum == 0 ? ("Special " + epNum) : ("Episode " + epNum);
            }

            String epThumb = (epPics != null && i < epPics.size() && !TextUtils.isEmpty(epPics.get(i))) ? epPics.get(i) : vodPic;
            String epOverview = (epOverviews != null && i < epOverviews.size()) ? epOverviews.get(i) : "";

            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setFocusable(true);
            card.setClickable(true);
            card.setPadding(UiHelper.dp(this, 8), UiHelper.dp(this, 8), UiHelper.dp(this, 8), UiHelper.dp(this, 8));

            GradientDrawable cardBg = new GradientDrawable();
            cardBg.setColor(Color.parseColor(isCurrent ? "#241014" : "#140E10"));
            cardBg.setCornerRadius(UiHelper.dp(this, 8));
            cardBg.setStroke(UiHelper.dp(this, isCurrent ? 2 : 1), Color.parseColor(isCurrent ? "#E50914" : "#2A181B"));
            card.setBackground(cardBg);

            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.setMargins(0, 0, 0, UiHelper.dp(this, 8));
            card.setLayoutParams(clp);

            // Left: 16:9 Thumbnail (120x68dp)
            FrameLayout thumbFrame = new FrameLayout(this);
            thumbFrame.setLayoutParams(new LinearLayout.LayoutParams(UiHelper.dp(this, 120), UiHelper.dp(this, 68)));

            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            thumbFrame.addView(iv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            if (!TextUtils.isEmpty(epThumb)) {
                ImageLoader.load(iv, epThumb, UiHelper.dp(this, 220));
            } else {
                iv.setBackgroundColor(Color.parseColor("#1B1214"));
            }

            TextView tvBadge = new TextView(this);
            tvBadge.setText(seasonNum == 0 ? ("SP " + epNum) : ("EP " + epNum));
            tvBadge.setTextColor(Color.WHITE);
            tvBadge.setTextSize(10f);
            tvBadge.setTypeface(Typeface.DEFAULT_BOLD);
            tvBadge.setPadding(UiHelper.dp(this, 6), UiHelper.dp(this, 2), UiHelper.dp(this, 6), UiHelper.dp(this, 2));
            GradientDrawable badgeBg = new GradientDrawable();
            badgeBg.setColor(Color.parseColor(isCurrent ? "#E50914" : "#CC101115"));
            badgeBg.setCornerRadius(UiHelper.dp(this, 4));
            tvBadge.setBackground(badgeBg);
            FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.LEFT);
            blp.setMargins(UiHelper.dp(this, 4), UiHelper.dp(this, 4), 0, 0);
            thumbFrame.addView(tvBadge, blp);

            if (isCurrent) {
                TextView tvPlaying = new TextView(this);
                tvPlaying.setText("PLAYING");
                tvPlaying.setTextColor(Color.parseColor("#FF483E"));
                tvPlaying.setTextSize(9f);
                tvPlaying.setTypeface(Typeface.DEFAULT_BOLD);
                tvPlaying.setPadding(UiHelper.dp(this, 4), UiHelper.dp(this, 1), UiHelper.dp(this, 4), UiHelper.dp(this, 1));
                GradientDrawable pbg = new GradientDrawable();
                pbg.setColor(Color.parseColor("#E612080A"));
                pbg.setCornerRadius(UiHelper.dp(this, 3));
                tvPlaying.setBackground(pbg);
                FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.RIGHT);
                plp.setMargins(0, 0, UiHelper.dp(this, 4), UiHelper.dp(this, 4));
                thumbFrame.addView(tvPlaying, plp);
            }

            TextView tvEpPlayIcon = new TextView(this);
            tvEpPlayIcon.setText("▶");
            tvEpPlayIcon.setTextColor(Color.WHITE);
            tvEpPlayIcon.setTextSize(9f);
            tvEpPlayIcon.setGravity(Gravity.CENTER);
            tvEpPlayIcon.setPadding(UiHelper.dp(this, 4), UiHelper.dp(this, 1), UiHelper.dp(this, 4), UiHelper.dp(this, 1));
            GradientDrawable pilbg = new GradientDrawable();
            pilbg.setColor(Color.parseColor("#99000000"));
            pilbg.setCornerRadius(UiHelper.dp(this, 3));
            tvEpPlayIcon.setBackground(pilbg);
            FrameLayout.LayoutParams pilp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.LEFT);
            pilp.setMargins(UiHelper.dp(this, 4), 0, 0, UiHelper.dp(this, 4));
            thumbFrame.addView(tvEpPlayIcon, pilp);

            card.addView(thumbFrame);

            // Right: Episode Info Column
            LinearLayout infoCol = new LinearLayout(this);
            infoCol.setOrientation(LinearLayout.VERTICAL);
            infoCol.setPadding(UiHelper.dp(this, 12), 0, 0, 0);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            infoCol.setLayoutParams(ilp);

            TextView tvTitleItem = new TextView(this);
            tvTitleItem.setText((i + 1) + ". " + epClean);
            tvTitleItem.setTextColor(Color.parseColor(isCurrent ? "#FF483E" : "#FFFFFF"));
            tvTitleItem.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            tvTitleItem.setTypeface(Typeface.DEFAULT_BOLD);
            tvTitleItem.setSingleLine(true);
            tvTitleItem.setEllipsize(TextUtils.TruncateAt.END);
            infoCol.addView(tvTitleItem);

            TextView tvSubItem = new TextView(this);
            tvSubItem.setText((seasonNum == 0 ? "Special " : ("Season " + seasonNum + " · Episode ")) + epNum);
            tvSubItem.setTextColor(Color.parseColor("#8E8E93"));
            tvSubItem.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            tvSubItem.setPadding(0, UiHelper.dp(this, 2), 0, 0);
            infoCol.addView(tvSubItem);

            if (!TextUtils.isEmpty(epOverview)) {
                TextView tvPlot = new TextView(this);
                tvPlot.setText(epOverview);
                tvPlot.setTextColor(Color.parseColor("#6E6E73"));
                tvPlot.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
                tvPlot.setMaxLines(2);
                tvPlot.setEllipsize(TextUtils.TruncateAt.END);
                tvPlot.setPadding(0, UiHelper.dp(this, 4), 0, 0);
                infoCol.addView(tvPlot);
            }

            card.addView(infoCol);

            card.setOnFocusChangeListener((v, hasFocus) -> {
                cardBg.setColor(Color.parseColor(hasFocus ? "#35151A" : (isCurrent ? "#241014" : "#140E10")));
                cardBg.setStroke(UiHelper.dp(PlayerActivity.this, hasFocus || isCurrent ? 2 : 1),
                        Color.parseColor(hasFocus ? "#FF483E" : (isCurrent ? "#E50914" : "#2A181B")));
            });

            card.setOnClickListener(v -> {
                dlg.dismiss();
                if (targetIdx != epIndex) {
                    switchEpisode(targetIdx);
                }
            });

            if (isCurrent) {
                focusedItem = card;
            }

            listCol.addView(card);
        }

        sv.addView(listCol);
        drawer.addView(sv);

        drawer.setOnClickListener(v -> {});
        rootFl.addView(drawer);
        rootFl.setOnClickListener(v -> dlg.dismiss());

        dlg.setCanceledOnTouchOutside(true);
        dlg.setContentView(rootFl);
        dlg.show();
        UiHelper.wireTvDialog(dlg, rootFl, drawer);

        if (focusedItem != null && tv) {
            final View f = focusedItem;
            f.post(() -> f.requestFocus());
        }
    }

    private void handleDownloadClick() {
        showPlayerDownloadOptions();
    }

    private void togglePlayPause() {
        if (!isPrepared || player == null) return;
        if (player.isPlaying()) {
            player.pause();
            saveProgressNow(true, false);
            setPlayPauseBtnState(false);
            setOsdVisible(true);
            handler.removeCallbacks(hideOsdTask);
            updateCenterPauseHud();
            updateMediaPlaybackNotification(false);
        } else {
            player.start();
            setPlayPauseBtnState(true);
            resetHideTimer();
            updateCenterPauseHud();
            updateMediaPlaybackNotification(true);
        }
    }

    private void seekDelta(int deltaMs) {
        if (!isPrepared || player == null) return;
        int dur = player.getDuration();
        if (dur <= 0) return;
        int target = Math.max(0, Math.min(dur, player.getCurrentPosition() + deltaMs));
        player.seekTo(target);
        seekSettled = true;
        saveProgressRecord(target, dur, false);
        updateProgressUi();
        loadSkipTimesForCurrentItem();
        if (osdOverlay.getVisibility() != View.VISIBLE) {
            setOsdVisible(true);
        } else {
            resetHideTimer();
        }
    }

    private static int getEffectiveStepSec(long holdDurationMs, int streak) {
        if (streak >= 12 || holdDurationMs >= 4000L) {
            return 180;
        } else if (streak >= 8 || holdDurationMs >= 2500L) {
            return 80;
        } else if (streak >= 5 || holdDurationMs >= 1400L) {
            return 40;
        } else if (streak >= 3 || holdDurationMs >= 600L) {
            return 20;
        } else {
            return 10;
        }
    }

    private static int getThrottleInterval(long holdDurationMs, int streak) {
        if (streak >= 8 || holdDurationMs >= 2500L) {
            return 110;
        } else if (streak >= 3 || holdDurationMs >= 600L) {
            return 150;
        } else {
            return 200;
        }
    }

    private static String getSpeedLabel(int stepSec) {
        if (stepSec >= 180) return " (8x Turbo)";
        if (stepSec >= 80) return " (4x Fast)";
        if (stepSec >= 40) return " (2x Fast)";
        if (stepSec >= 20) return " (1.5x)";
        return "";
    }

    private static String fmtDelta(int totalSec) {
        int abs = Math.abs(totalSec);
        if (abs < 60) {
            return abs + "s";
        }
        int m = abs / 60;
        int s = abs % 60;
        if (s == 0) {
            return m + "m";
        }
        return String.format(Locale.US, "%dm %02ds", m, s);
    }

    private void updatePreloadSeekBarUi() {
        long pos = Math.max(0L, pendingSeekMs);
        long effDur = estimatedDurationMs > 0L ? estimatedDurationMs : Math.max(pos + 600000L, 3600000L);
        if (seekBar != null) {
            seekBar.setProgress((int) Math.min(1000L, (pos * 1000L) / Math.max(1L, effDur)));
        }
        if (tvTime != null) {
            tvTime.setText(fmtTime((int) pos) + " / " + (estimatedDurationMs > 0L ? fmtTime((int) estimatedDurationMs) : "--:--"));
        }
    }

    private void performAccelSeek(int dir, boolean isHoldRepeat) {
        if (!isPrepared || player == null) {
            long now = SystemClock.elapsedRealtime();
            if (isHoldRepeat && dir == lastDpadSeekDir && (now - lastDpadSeekTime) < 1400L) {
                dpadTapStreak++;
            } else {
                seekSessionStartTimeMs = now;
                dpadTapStreak = 1;
                lastDpadSeekDir = dir;
            }
            lastDpadSeekTime = now;
            long holdDur = isHoldRepeat ? Math.max(0L, now - seekSessionStartTimeMs) : 0L;
            int stepSec = getEffectiveStepSec(holdDur, dpadTapStreak);
            long base = pendingSeekMs >= 0L ? pendingSeekMs : 0L;
            long next = Math.max(0L, base + (dir * stepSec * 1000L));
            if (estimatedDurationMs > 0L) next = Math.min(estimatedDurationMs, next);
            pendingSeekMs = next;
            seekSettled = pendingSeekMs < 3000L;
            wasPlayingBeforeSeek = true;
            updatePreloadSeekBarUi();
            if (!isFullOsdShowing()) showQuickSeekOsd();
            String sign = dir > 0 ? "+" : "-";
            String txt = dir > 0 ? (sign + fmtDelta(stepSec) + "  >>") : ("<<  " + sign + fmtDelta(stepSec));
            showSeekHudAtSide(txt, dir);
            return;
        }
        int dur = player.getDuration();
        if (dur <= 0) return;

        long now = SystemClock.elapsedRealtime();

        long holdDuration = (isHoldRepeat && dir == lastDpadSeekDir && seekSessionStartTimeMs > 0L)
                ? Math.max(0L, now - seekSessionStartTimeMs) : 0L;
        int throttleMs = getThrottleInterval(holdDuration, isHoldRepeat ? dpadTapStreak : 1);

        if (dir == lastDpadSeekDir && (now - lastDpadSeekTime) < throttleMs) {
            return;
        }

        if (isHoldRepeat && dir == lastDpadSeekDir && (now - lastDpadSeekTime) < 1400L) {
            // Continuation of continuous hold -> accelerate
            dpadTapStreak++;
            holdDuration = Math.max(0L, now - seekSessionStartTimeMs);
        } else {
            // Fresh press (or released & pressed again quickly) -> keep base 10s step (no acceleration)
            seekSessionStartTimeMs = now;
            dpadTapStreak = 1;
            holdDuration = 0L;
            if ((isSeeking || hasPendingSeek || lastCommittedSeekPosMs >= 0) && (now - lastDpadSeekTime) < 2000L) {
                if (virtualSeekPosMs < 0) {
                    virtualSeekPosMs = lastCommittedSeekPosMs >= 0 ? lastCommittedSeekPosMs : Math.max(0, player.getCurrentPosition());
                }
                if (dir != lastDpadSeekDir || sessionBasePosMs < 0) {
                    sessionBasePosMs = virtualSeekPosMs;
                }
                lastDpadSeekDir = dir;
            } else {
                lastDpadSeekDir = dir;
                int cur = (SystemClock.elapsedRealtime() < suppressProgressSyncUntilMs && lastCommittedSeekPosMs >= 0)
                        ? (int) lastCommittedSeekPosMs
                        : Math.max(0, player.getCurrentPosition());
                sessionBasePosMs = cur;
                virtualSeekPosMs = cur;
                wasPlayingBeforeSeek = player.isPlaying();
                if (wasPlayingBeforeSeek) {
                    try { player.pause(); } catch (Throwable ignored) {}
                }
            }
        }
        lastDpadSeekTime = now;
        isSeeking = true;
        hasPendingSeek = true;

        int stepSec = getEffectiveStepSec(holdDuration, dpadTapStreak);
        int deltaMs = dir * stepSec * 1000;

        if (virtualSeekPosMs < 0) {
            virtualSeekPosMs = lastCommittedSeekPosMs >= 0 ? lastCommittedSeekPosMs : Math.max(0, player.getCurrentPosition());
        }
        if (dir > 0 && virtualSeekPosMs >= dur - 1000L && isSeries && urls != null && epIndex + 1 < urls.size()) {
            handler.removeCallbacks(commitSeekTask);
            handler.removeCallbacks(hideQuickSeekTask);
            handler.removeCallbacks(hideSeekHudTask);
            isSeeking = false;
            hasPendingSeek = false;
            virtualSeekPosMs = -1L;
            sessionBasePosMs = -1L;
            if (seekHud != null) seekHud.setVisibility(View.GONE);
            switchEpisode(epIndex + 1);
            return;
        }
        virtualSeekPosMs = Math.max(0, Math.min(dur, virtualSeekPosMs + deltaMs));
        int target = (int) virtualSeekPosMs;
        Log.i("NaveenFlix", "SEEK_DT dir=" + dir + " target=" + target + " base=" + sessionBasePosMs);

        if (dur > 0 && seekBar != null) {
            seekBar.setProgress((int) ((target * 1000L) / dur));
        }
        if (tvTime != null) {
            tvTime.setText(fmtTime(target) + " / " + fmtTime(dur));
        }

        if (isFullOsdShowing()) {
            resetHideTimer();
        } else {
            showQuickSeekOsd();
        }

        if (seekHud != null) {
            if (sessionBasePosMs < 0) sessionBasePosMs = virtualSeekPosMs - deltaMs;
            long totalDeltaMs = virtualSeekPosMs - sessionBasePosMs;
            int totalSec = (int) (totalDeltaMs / 1000L);
            if (totalSec == 0) totalSec = dir * stepSec;
            String sign = totalSec >= 0 ? "+" : "-";
            String speedTag = getSpeedLabel(stepSec);
            String text = dir >= 0
                    ? (sign + fmtDelta(totalSec) + speedTag + "  >>")
                    : ("<<  " + sign + fmtDelta(totalSec) + speedTag);
            showSeekHudAtSide(text, dir);
        }
        updateCenterPauseHud();

        handler.removeCallbacks(commitSeekTask);
        handler.postDelayed(commitSeekTask, 550);
    }

    private void updateProgressUi() {
        if (!isPrepared || player == null || isSeeking || hasPendingSeek
                || SystemClock.elapsedRealtime() < suppressProgressSyncUntilMs) return;
        try {
            int cur = Math.max(0, player.getCurrentPosition());
            int dur = Math.max(0, player.getDuration());
            tvTime.setText(fmtTime(cur) + " / " + fmtTime(dur));
            if (dur > 0) {
                seekBar.setProgress((int) ((cur * 1000L) / dur));
            }
            if (btnPortraitPlay != null) {
                btnPortraitPlay.setText(player.isPlaying() ? "\u23F8" : "\u25B6");
            }
            updateSubtitleOverlay(cur);
            updateSkipSegmentButton(cur, dur);
            if (player.isPlaying()) {
                saveProgressNow(false, true);
            }
        } catch (Throwable ignored) {
        }
    }

    private void loadSkipTimesForCurrentItem() {
        final String key = (vodTitle != null ? vodTitle : "") + ":" + vodYear + ":" + (isSeries ? (seasonNum + ":" + (epIndex + 1)) : "m");
        if (key.equals(activeSkipKey)) return;
        activeSkipKey = key;
        activeSkipSegments = null;
        dismissedSkipType = "";
        currentSkipType = "";
        currentSkipEndMs = -1L;
        if (btnSkipSegment != null) btnSkipSegment.setVisibility(View.GONE);
        if (TextUtils.isEmpty(vodTitle)) return;
        final int targetEp = epIndex + 1;
        TorrentioApi.resolveImdbId(vodTitle, vodYear, isSeries, new TorrentioApi.Callback<String>() {
            @Override
            public void onSuccess(String imdbId) {
                if (TextUtils.isEmpty(imdbId) || isFinishing() || !key.equals(activeSkipKey)) return;
                SkipTimesApi.fetchAsync(imdbId, isSeries, seasonNum, targetEp, segs -> runOnUiThread(() -> {
                    if (!isFinishing() && key.equals(activeSkipKey)) {
                        activeSkipSegments = segs;
                    }
                }));
            }
            @Override
            public void onError(Exception error) {}
        });
    }

    private void updateSkipSegmentButton(int curMs, int durMs) {
        if (btnSkipSegment == null) return;
        if (activeSkipSegments == null || activeSkipSegments.isEmpty()) {
            if (btnSkipSegment.getVisibility() != View.GONE) btnSkipSegment.setVisibility(View.GONE);
            return;
        }
        String type = "";
        String label = "";
        long endMs = -1L;
        if (activeSkipSegments.recap != null && inSegment(curMs, durMs, activeSkipSegments.recap)) {
            type = "recap";
            label = "Skip Recap";
            endMs = activeSkipSegments.recap.endMs;
        } else if (activeSkipSegments.intro != null && inSegment(curMs, durMs, activeSkipSegments.intro)) {
            type = "intro";
            label = "Skip Intro";
            endMs = activeSkipSegments.intro.endMs;
        } else if (activeSkipSegments.credits != null && inSegment(curMs, durMs, activeSkipSegments.credits)) {
            type = "credits";
            label = (isSeries && urls != null && epIndex + 1 < urls.size()) ? "Next Episode" : "Skip Credits";
            endMs = activeSkipSegments.credits.endMs;
        }
        if (!TextUtils.isEmpty(type) && !type.equals(dismissedSkipType)) {
            boolean newlyShown = btnSkipSegment.getVisibility() != View.VISIBLE || !type.equals(currentSkipType);
            currentSkipType = type;
            currentSkipEndMs = endMs;
            if (newlyShown) {
                btnSkipSegment.setText(label);
                btnSkipSegment.setVisibility(View.VISIBLE);
                btnSkipSegment.bringToFront();
                if (UiHelper.isTv(this) && !isFullOsdShowing()) {
                    btnSkipSegment.requestFocus();
                }
            }
        } else if (btnSkipSegment.getVisibility() != View.GONE) {
            btnSkipSegment.setVisibility(View.GONE);
            currentSkipType = "";
        }
    }

    private static boolean inSegment(int curMs, int durMs, SkipTimesApi.Segment seg) {
        if (seg == null) return false;
        long end = seg.endMs > 0 ? seg.endMs : (durMs > 0 ? durMs : Long.MAX_VALUE);
        return curMs >= seg.startMs && curMs < end - 1000L;
    }

    private void performSkipSegment() {
        if (btnSkipSegment != null) btnSkipSegment.setVisibility(View.GONE);
        String type = currentSkipType;
        long endMs = currentSkipEndMs;
        dismissedSkipType = type;
        currentSkipType = "";
        if ("credits".equals(type) && isSeries && urls != null && epIndex + 1 < urls.size()) {
            switchEpisode(epIndex + 1);
            return;
        }
        if (isPrepared && player != null && endMs > 0) {
            int dur = Math.max(0, player.getDuration());
            int target = dur > 0 ? (int) Math.min(dur - 500, endMs) : (int) endMs;
            try {
                player.seekTo(target);
                saveProgressRecord(target, dur, true);
            } catch (Throwable ignored) {}
        }
    }

    private void showSubtitleText(String rawText) {
        if (subtitleView == null) return;
        String normalized = rawText != null ? rawText.trim() : "";
        if (TextUtils.isEmpty(normalized)) {
            if (subtitleView.getVisibility() != View.INVISIBLE) {
                subtitleView.setText("");
                subtitleView.setVisibility(View.INVISIBLE);
            }
        } else {
            if (!normalized.equals(subtitleView.getText().toString())) {
                subtitleView.setText(normalized);
            }
            if (subtitleView.getVisibility() != View.VISIBLE) {
                subtitleView.setVisibility(View.VISIBLE);
            }
            if (subOverlay != null) {
                subOverlay.bringToFront();
            }
        }
    }

    private void updateSubtitleOverlay(long posMs) {
        if (subtitleView == null) return;
        List<OpenSubHelper.Cue> cues = activeOpenSubCues;
        if (cues != null && !cues.isEmpty()) {
            long adjustedPos = Math.max(0, posMs + subOffsetMs);
            String text = OpenSubHelper.findActiveText(cues, adjustedPos);
            if (!TextUtils.isEmpty(text)) {
                subPreviewUntilMs = 0L;
                showSubtitleText(text);
                return;
            }
            if (SystemClock.elapsedRealtime() < subPreviewUntilMs && !TextUtils.isEmpty(subPreviewText)) {
                showSubtitleText(subPreviewText);
                return;
            }
            showSubtitleText("");
            return;
        }
        showSubtitleText(embeddedSubText);
    }

    private void showUnifiedSubtitlesDialog() {
        if (activeSubDialog != null && activeSubDialog.isShowing()) return;
        handler.removeCallbacks(hideOsdTask);
        inspectTracks();
        final int targetEp = epIndex;
        final int epNum = (targetEp == epIndex && intentEpisodeNum > 0) ? intentEpisodeNum : parseEpNumber(targetEp);
        final boolean isTv = UiHelper.isTv(this);

        final Dialog dlg = new Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawableResource(android.R.color.transparent);
        }
        dlg.setCanceledOnTouchOutside(true);

        FrameLayout fl = new FrameLayout(this);
        fl.setBackgroundColor(Color.parseColor("#CC080B14"));

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int padH = isTv ? UiHelper.dp(this, 24) : UiHelper.dp(this, 16);
        int padV = isTv ? UiHelper.dp(this, 20) : UiHelper.dp(this, 16);
        box.setPadding(padH, padV, padH, padV);

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#101422"));
        bg.setCornerRadius(UiHelper.dp(this, 14));
        bg.setStroke(UiHelper.dp(this, 1), Color.parseColor("#26324D"));
        box.setBackground(bg);

        // Header
        LinearLayout headerRow = new LinearLayout(this);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tclp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        titleCol.setLayoutParams(tclp);

        TextView tvHeading = new TextView(this);
        tvHeading.setText("💬 Subtitles & Audio Sync");
        tvHeading.setTextColor(Color.WHITE);
        tvHeading.setTextSize(isTv ? 18f : 16f);
        tvHeading.setTypeface(Typeface.DEFAULT_BOLD);
        titleCol.addView(tvHeading);

        String epRaw = (targetEp == epIndex && !TextUtils.isEmpty(intentEpTitle))
                ? intentEpTitle
                : ((epTitles != null && targetEp >= 0 && targetEp < epTitles.size()) ? epTitles.get(targetEp) : "");
        String epNameClean = epRaw;
        if (!TextUtils.isEmpty(epNameClean)) {
            epNameClean = epNameClean.replaceFirst("(?i)^s\\s*\\d+[:\\s._-]*e(?:p|pisode)?\\s*\\d+\\s*[-–:]?\\s*", "").trim();
            epNameClean = epNameClean.replaceFirst("(?i)^ep(?:isode)?\\s*\\d+\\s*[-–:]?\\s*", "").trim();
        }
        TextView tvSub = new TextView(this);
        String sLabel = seasonNum == 0 ? ("Special E" + epNum) : ("S" + seasonNum + " E" + epNum);
        String subText = isSeries ? (vodTitle + " • " + sLabel + (!TextUtils.isEmpty(epNameClean) ? (" - " + epNameClean) : "")) : vodTitle;
        tvSub.setText(subText);
        tvSub.setTextColor(Color.parseColor("#8E9EB5"));
        tvSub.setTextSize(12f);
        tvSub.setPadding(0, UiHelper.dp(this, 3), 0, 0);
        titleCol.addView(tvSub);

        headerRow.addView(titleCol);

        TextView btnClose = UiHelper.createPillButton(this, "Close");
        PlayerIcons.setStartIcon(btnClose, PlayerIcons.CLOSE, 14, Color.WHITE);
        if (!isTv) {
            btnClose.setTextSize(13f);
        }
        btnClose.setOnClickListener(v -> dlg.dismiss());
        headerRow.addView(btnClose);
        box.addView(headerRow);

        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(true);
        LinearLayout.LayoutParams sclp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        sclp.setMargins(0, UiHelper.dp(this, 12), 0, UiHelper.dp(this, 10));
        scroll.setLayoutParams(sclp);

        LinearLayout contentCol = new LinearLayout(this);
        contentCol.setOrientation(LinearLayout.VERTICAL);

        // Section 1: Subtitle Timing Sync Controls
        final TextView tvSyncHeader = new TextView(this);
        tvSyncHeader.setText("⏱ Subtitle Sync Offset (" + (subOffsetMs >= 0 ? "+" : "") + subOffsetMs + " ms)");
        tvSyncHeader.setTextColor(Color.parseColor("#E50914"));
        tvSyncHeader.setTextSize(13f);
        tvSyncHeader.setTypeface(Typeface.DEFAULT_BOLD);
        tvSyncHeader.setPadding(0, UiHelper.dp(this, 6), 0, UiHelper.dp(this, 6));
        contentCol.addView(tvSyncHeader);

        LinearLayout syncRow = new LinearLayout(this);
        syncRow.setOrientation(LinearLayout.HORIZONTAL);

        TextView btnSyncMinus = UiHelper.createPillButton(this, "− 250 ms");
        TextView btnSyncReset = UiHelper.createPillButton(this, "0 ms (Reset)");
        TextView btnSyncPlus = UiHelper.createPillButton(this, "+ 250 ms");

        LinearLayout.LayoutParams slp1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        slp1.setMargins(0, 0, UiHelper.dp(this, 6), 0);
        btnSyncMinus.setLayoutParams(slp1);
        btnSyncMinus.setTextSize(12f);

        LinearLayout.LayoutParams slp2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        slp2.setMargins(0, 0, UiHelper.dp(this, 6), 0);
        btnSyncReset.setLayoutParams(slp2);
        btnSyncReset.setTextSize(12f);

        LinearLayout.LayoutParams slp3 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        btnSyncPlus.setLayoutParams(slp3);
        btnSyncPlus.setTextSize(12f);

        btnSyncMinus.setOnClickListener(v -> {
            subOffsetMs -= 250L;
            tvSyncHeader.setText("⏱ Subtitle Sync Offset (" + (subOffsetMs >= 0 ? "+" : "") + subOffsetMs + " ms)");
            if (player != null && isPrepared) updateSubtitleOverlay(Math.max(0, player.getCurrentPosition()));
            Toast.makeText(PlayerActivity.this, "Sync: " + (subOffsetMs >= 0 ? "+" : "") + subOffsetMs + " ms", Toast.LENGTH_SHORT).show();
        });
        btnSyncReset.setOnClickListener(v -> {
            subOffsetMs = 0L;
            tvSyncHeader.setText("⏱ Subtitle Sync Offset (0 ms)");
            if (player != null && isPrepared) updateSubtitleOverlay(Math.max(0, player.getCurrentPosition()));
            Toast.makeText(PlayerActivity.this, "Sync Reset", Toast.LENGTH_SHORT).show();
        });
        btnSyncPlus.setOnClickListener(v -> {
            subOffsetMs += 250L;
            tvSyncHeader.setText("⏱ Subtitle Sync Offset (" + (subOffsetMs >= 0 ? "+" : "") + subOffsetMs + " ms)");
            if (player != null && isPrepared) updateSubtitleOverlay(Math.max(0, player.getCurrentPosition()));
            Toast.makeText(PlayerActivity.this, "Sync: " + (subOffsetMs >= 0 ? "+" : "") + subOffsetMs + " ms", Toast.LENGTH_SHORT).show();
        });

        syncRow.addView(btnSyncMinus);
        syncRow.addView(btnSyncReset);
        syncRow.addView(btnSyncPlus);
        contentCol.addView(syncRow);

        // Section 2: Subtitle Size
        TextView tvSizeHeader = new TextView(this);
        tvSizeHeader.setText("🔤 Text Size");
        tvSizeHeader.setTextColor(Color.parseColor("#E50914"));
        tvSizeHeader.setTextSize(13f);
        tvSizeHeader.setTypeface(Typeface.DEFAULT_BOLD);
        tvSizeHeader.setPadding(0, UiHelper.dp(this, 12), 0, UiHelper.dp(this, 6));
        contentCol.addView(tvSizeHeader);

        LinearLayout sizeRow = new LinearLayout(this);
        sizeRow.setOrientation(LinearLayout.HORIZONTAL);

        TextView btnSizeSm = UiHelper.createPillButton(this, "Small");
        TextView btnSizeMd = UiHelper.createPillButton(this, "Normal");
        TextView btnSizeLg = UiHelper.createPillButton(this, "Large");

        btnSizeSm.setLayoutParams(slp1);
        btnSizeSm.setTextSize(12f);
        btnSizeMd.setLayoutParams(slp2);
        btnSizeMd.setTextSize(12f);
        btnSizeLg.setLayoutParams(slp3);
        btnSizeLg.setTextSize(12f);

        btnSizeSm.setOnClickListener(v -> {
            subTextSizeOption = 0;
            if (subtitleView != null) subtitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, isTv ? 16f : 13f);
            Toast.makeText(PlayerActivity.this, "Size: Small", Toast.LENGTH_SHORT).show();
        });
        btnSizeMd.setOnClickListener(v -> {
            subTextSizeOption = 1;
            if (subtitleView != null) subtitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, isTv ? 21f : 16f);
            Toast.makeText(PlayerActivity.this, "Size: Normal", Toast.LENGTH_SHORT).show();
        });
        btnSizeLg.setOnClickListener(v -> {
            subTextSizeOption = 2;
            if (subtitleView != null) subtitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, isTv ? 27f : 21f);
            Toast.makeText(PlayerActivity.this, "Size: Large", Toast.LENGTH_SHORT).show();
        });

        sizeRow.addView(btnSizeSm);
        sizeRow.addView(btnSizeMd);
        sizeRow.addView(btnSizeLg);
        contentCol.addView(sizeRow);

        // Section 3: Subtitles Off Button
        TextView tvOffHeader = new TextView(this);
        tvOffHeader.setText("Actions");
        PlayerIcons.setStartIcon(tvOffHeader, PlayerIcons.SETTINGS, 15, PlayerIcons.ICON_LIGHT_RED);
        tvOffHeader.setTextColor(Color.parseColor("#E50914"));
        tvOffHeader.setTextSize(13f);
        tvOffHeader.setTypeface(Typeface.DEFAULT_BOLD);
        tvOffHeader.setPadding(0, UiHelper.dp(this, 12), 0, UiHelper.dp(this, 6));
        contentCol.addView(tvOffHeader);

        TextView btnOff = UiHelper.createPillButton(this, "Disable Subtitles (Off)");
        PlayerIcons.setStartIcon(btnOff, PlayerIcons.CLOSE, 14, PlayerIcons.ICON_LIGHT_RED);
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        btnOff.setLayoutParams(olp);
        btnOff.setOnClickListener(v -> {
            if (subChoice >= 0 && subChoice < subTrackIndices.size() && player != null && isPrepared) {
                try { player.deselectTrack(subTrackIndices.get(subChoice).intValue()); } catch (Throwable ignored) {}
            }
            subChoice = -1;
            activeOpenSubCues = null;
            embeddedSubText = "";
            subPreviewUntilMs = 0L;
            showSubtitleText("");
            btnSub.setText("Subtitles");
            dlg.dismiss();
            Toast.makeText(PlayerActivity.this, "Subtitles Disabled", Toast.LENGTH_SHORT).show();
        });
        contentCol.addView(btnOff);

        // Section 4: Inbuilt & Torrent Subtitles
        final LinearLayout torrentSubContainer = new LinearLayout(this);
        torrentSubContainer.setOrientation(LinearLayout.VERTICAL);
        contentCol.addView(torrentSubContainer);

        if (!subTrackIndices.isEmpty()) {
            TextView tvEmbHeader = new TextView(this);
            tvEmbHeader.setText("Embedded Tracks (from video container)");
        PlayerIcons.setStartIcon(tvEmbHeader, PlayerIcons.SUBTITLES, 15, PlayerIcons.ICON_LIGHT_RED);
            tvEmbHeader.setTextColor(Color.parseColor("#E50914"));
            tvEmbHeader.setTextSize(13f);
            tvEmbHeader.setTypeface(Typeface.DEFAULT_BOLD);
            tvEmbHeader.setPadding(0, UiHelper.dp(this, 14), 0, UiHelper.dp(this, 6));
            torrentSubContainer.addView(tvEmbHeader);

            for (int k = 0; k < subTrackIndices.size(); k++) {
                final int trackIdx = k;
                final String label = subTrackLabels.get(k);
                TextView btnTrack = UiHelper.createPillButton(this, "Track " + (k + 1) + ": " + label);
                LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                tlp.setMargins(0, 0, 0, UiHelper.dp(this, 6));
                btnTrack.setLayoutParams(tlp);
                btnTrack.setOnClickListener(v -> {
                    activeOpenSubCues = null;
                    subPreviewUntilMs = 0L;
                    if (player != null && isPrepared) {
                        try {
                            if (subChoice >= 0 && subChoice < subTrackIndices.size()) {
                                player.deselectTrack(subTrackIndices.get(subChoice).intValue());
                            }
                            player.selectTrack(subTrackIndices.get(trackIdx).intValue());
                        } catch (Throwable ignored) {}
                    }
                    subChoice = trackIdx;
                    btnSub.setText("Sub: " + label);
                    dlg.dismiss();
                    Toast.makeText(PlayerActivity.this, "Embedded Subtitle: " + label, Toast.LENGTH_SHORT).show();
                });
                torrentSubContainer.addView(btnTrack);
            }
        }

        String aHash = currentTorrentItem != null ? currentTorrentItem.infoHash : "";
        if (TextUtils.isEmpty(aHash) && urls != null && epIndex >= 0 && epIndex < urls.size()) {
            String u = urls.get(epIndex);
            if (!TextUtils.isEmpty(u) && u.contains("link=")) {
                try {
                    android.net.Uri parsedUri = android.net.Uri.parse(u);
                    aHash = parsedUri.getQueryParameter("link");
                } catch (Exception ignored) {}
            }
        }
        final String activeHash = aHash != null ? aHash : "";
        if (!TextUtils.isEmpty(activeHash)) {
            TorrServerManager.get().fetchTorrentFiles(activeHash, files -> {
                if (isFinishing() || !dlg.isShowing()) return;
                if (files != null && !files.isEmpty()) {
                    TextView tvTHeader = new TextView(this);
                    tvTHeader.setText("Torrent Inbuilt Subtitles (" + files.size() + " files found)");
        PlayerIcons.setStartIcon(tvTHeader, PlayerIcons.SUBTITLES, 15, PlayerIcons.ICON_LIGHT_RED);
                    tvTHeader.setTextColor(Color.parseColor("#E50914"));
                    tvTHeader.setTextSize(13f);
                    tvTHeader.setTypeface(Typeface.DEFAULT_BOLD);
                    tvTHeader.setPadding(0, UiHelper.dp(this, 14), 0, UiHelper.dp(this, 6));
                    torrentSubContainer.addView(tvTHeader);

                    for (final TorrServerManager.TorrentFileInfo f : files) {
                        TextView btnTSub = UiHelper.createPillButton(this, f.lang + " (" + f.path + ")");
        PlayerIcons.setStartIcon(btnTSub, PlayerIcons.SUBTITLES, 14, PlayerIcons.ICON_LIGHT_RED);
                        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                        tlp.setMargins(0, 0, 0, UiHelper.dp(this, 6));
                        btnTSub.setLayoutParams(tlp);
                        btnTSub.setOnClickListener(v -> {
                            Toast.makeText(PlayerActivity.this, "Loading " + f.lang + " subtitle...", Toast.LENGTH_SHORT).show();
                            final String subStreamUrl = "http://127.0.0.1:8090/stream?link=" + activeHash + "&index=" + f.id + "&play";
                            subExec.execute(() -> {
                                try {
                                    final List<OpenSubHelper.Cue> parsed = OpenSubHelper.downloadAndParseSrt(subStreamUrl);
                                    runOnUiThread(() -> {
                                        if (isFinishing()) return;
                                        if (parsed.isEmpty()) {
                                            Toast.makeText(PlayerActivity.this, "Subtitle file was empty", Toast.LENGTH_SHORT).show();
                                        } else {
                                            if (subChoice >= 0 && subChoice < subTrackIndices.size() && player != null && isPrepared) {
                                                try { player.deselectTrack(subTrackIndices.get(subChoice).intValue()); } catch (Throwable ignored) {}
                                                subChoice = -1;
                                            }
                                            embeddedSubText = "";
                                            activeOpenSubCues = parsed;
                                            currentSubName = f.lang;
                                            try {
                                                java.io.File subDir = new java.io.File(getCacheDir(), "subs");
                                                if (!subDir.exists()) subDir.mkdirs();
                                                java.io.File subFile = new java.io.File(subDir, "vod_" + vodId + "_s" + seasonNum + "_e" + epIndex + ".srt");
                                                String rawSrt = OpenSubHelper.httpGetText(subStreamUrl);
                                                try (java.io.FileOutputStream fos = new java.io.FileOutputStream(subFile)) {
                                                    fos.write(rawSrt.getBytes("UTF-8"));
                                                }
                                                currentSubPath = subFile.getAbsolutePath();
                                            } catch (Throwable t) {
                                                Log.w(TAG, "Failed caching torrent sub: " + t.getMessage());
                                            }
                                            btnSub.setText("Sub: " + f.lang);
                                            dlg.dismiss();
                                            Toast.makeText(PlayerActivity.this, "Inbuilt Subtitle: " + f.lang + " (" + parsed.size() + " lines)", Toast.LENGTH_SHORT).show();
                                            saveProgressNow(false, false);
                                        }
                                    });
                                } catch (Throwable t) {
                                    runOnUiThread(() -> Toast.makeText(PlayerActivity.this, "Failed loading torrent subtitle: " + t.getMessage(), Toast.LENGTH_SHORT).show());
                                }
                            });
                        });
                        torrentSubContainer.addView(btnTSub);
                    }
                }
            });
        }

        // Section 5: Online Subtitles (Internet)
        TextView tvOpenHeader = new TextView(this);
        tvOpenHeader.setText("Online Subtitles (Internet)");
        PlayerIcons.setStartIcon(tvOpenHeader, PlayerIcons.GLOBE, 15, PlayerIcons.ICON_LIGHT_RED);
        tvOpenHeader.setTextColor(Color.parseColor("#E50914"));
        tvOpenHeader.setTextSize(13f);
        tvOpenHeader.setTypeface(Typeface.DEFAULT_BOLD);
        tvOpenHeader.setPadding(0, UiHelper.dp(this, 14), 0, UiHelper.dp(this, 6));
        contentCol.addView(tvOpenHeader);

        final LinearLayout openSubContainer = new LinearLayout(this);
        openSubContainer.setOrientation(LinearLayout.VERTICAL);
        contentCol.addView(openSubContainer);

        scroll.addView(contentCol);
        box.addView(scroll);

        int maxW = getResources().getDisplayMetrics().widthPixels - UiHelper.dp(this, 32);
        int dlgW = Math.min(maxW, UiHelper.dp(this, 500));
        int maxH = getResources().getDisplayMetrics().heightPixels - UiHelper.dp(this, 40);
        fl.setOnClickListener(v -> dlg.dismiss());
        box.setOnClickListener(v -> {});
        fl.addView(box, new FrameLayout.LayoutParams(dlgW, Math.min(maxH, UiHelper.dp(this, 520)), Gravity.CENTER));

        dlg.setContentView(fl);
        activeSubDialog = dlg;
        dlg.setOnDismissListener(d -> {
            activeSubDialog = null;
            resetHideTimer();
        });
        dlg.show();
        UiHelper.wireTvDialog(dlg, fl, box);

        // Populate Online Subtitles
        if (cachedOpenSubEp == targetEp && cachedOpenSubs != null) {
            renderOpenSubItems(openSubContainer, cachedOpenSubs, dlg);
        } else {
            TextView tvLoading = new TextView(this);
            String searchPrompt = seasonNum == 0 ? ("Special E" + epNum) : ("S" + seasonNum + " E" + epNum);
            tvLoading.setText("Searching Online Subtitles for " + searchPrompt + "...");
            tvLoading.setTextColor(Color.parseColor("#8E9EB5"));
            tvLoading.setTextSize(13f);
            tvLoading.setPadding(0, UiHelper.dp(this, 8), 0, UiHelper.dp(this, 8));
            openSubContainer.addView(tvLoading);

            final String baseTitle = !TextUtils.isEmpty(vodTitle) ? vodTitle : ((names != null && targetEp < names.size()) ? names.get(targetEp) : "");
            final String epLabel = (epTitles != null && targetEp >= 0 && targetEp < epTitles.size()) ? epTitles.get(targetEp) : "";
            final boolean seriesMode = isSeries || (urls != null && urls.size() > 1);

            subExec.execute(() -> {
                try {
                    final List<OpenSubHelper.SubItem> items = OpenSubHelper.fetchSubtitles(baseTitle, vodYear, seasonNum, epNum, epLabel, seriesMode, null);
                    runOnUiThread(() -> {
                        if (isFinishing() || !dlg.isShowing()) return;
                        cachedOpenSubs = items;
                        cachedOpenSubEp = targetEp;
                        renderOpenSubItems(openSubContainer, items, dlg);
                    });
                } catch (Throwable t) {
                    runOnUiThread(() -> {
                        if (isFinishing() || !dlg.isShowing()) return;
                        openSubContainer.removeAllViews();
                        TextView tvErr = new TextView(PlayerActivity.this);
                        tvErr.setText("Failed to load online subtitles: " + t.getMessage());
                        tvErr.setTextColor(Color.parseColor("#FF6B6B"));
                        tvErr.setTextSize(13f);
                        openSubContainer.addView(tvErr);
                    });
                }
            });
        }
    }

    private void renderOpenSubItems(LinearLayout container, List<OpenSubHelper.SubItem> items, Dialog dlg) {
        container.removeAllViews();
        if (items == null || items.isEmpty()) {
            TextView tvEmpty = new TextView(this);
            tvEmpty.setText("No online subtitles found for this episode");
            tvEmpty.setTextColor(Color.parseColor("#8E9EB5"));
            tvEmpty.setTextSize(13f);
            tvEmpty.setPadding(0, UiHelper.dp(this, 6), 0, UiHelper.dp(this, 6));
            container.addView(tvEmpty);
            return;
        }

        for (final OpenSubHelper.SubItem item : items) {
            TextView btnItem = UiHelper.createPillButton(this, item.title);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, 0, 0, UiHelper.dp(this, 6));
            btnItem.setLayoutParams(lp);
            btnItem.setOnClickListener(v -> {
                Toast.makeText(this, "Loading " + item.lang + " subtitle...", Toast.LENGTH_SHORT).show();
                subExec.execute(() -> {
                    try {
                        String rawSrt = OpenSubHelper.httpGetText(item.url);
                        final List<OpenSubHelper.Cue> parsed = OpenSubHelper.parseSrt(rawSrt);
                        runOnUiThread(() -> {
                            if (isFinishing()) return;
                            if (parsed.isEmpty()) {
                                Toast.makeText(this, "Subtitle file was empty", Toast.LENGTH_SHORT).show();
                            } else {
                                if (subChoice >= 0 && subChoice < subTrackIndices.size() && player != null && isPrepared) {
                                    try { player.deselectTrack(subTrackIndices.get(subChoice).intValue()); } catch (Throwable ignored) {}
                                    subChoice = -1;
                                }
                                embeddedSubText = "";
                                activeOpenSubCues = parsed;
                                currentSubName = item.lang;
                                try {
                                    java.io.File subDir = new java.io.File(getCacheDir(), "subs");
                                    if (!subDir.exists()) subDir.mkdirs();
                                    java.io.File subFile = new java.io.File(subDir, "vod_" + vodId + "_s" + seasonNum + "_e" + epIndex + ".srt");
                                    try (java.io.FileOutputStream fos = new java.io.FileOutputStream(subFile)) {
                                        fos.write(rawSrt.getBytes("UTF-8"));
                                    }
                                    currentSubPath = subFile.getAbsolutePath();
                                } catch (Throwable t) {
                                    Log.w(TAG, "Failed caching subtitle: " + t.getMessage());
                                }
                                subPreviewText = "[" + item.lang + "] Subtitles ready (" + parsed.size() + " lines)";
                                subPreviewUntilMs = SystemClock.elapsedRealtime() + 2500L;
                                btnSub.setText("Sub: " + item.lang);
                                if (player != null && isPrepared) {
                                    updateSubtitleOverlay(Math.max(0, player.getCurrentPosition()));
                                } else {
                                    showSubtitleText(subPreviewText);
                                }
                                dlg.dismiss();
                                Toast.makeText(this, "Loaded " + parsed.size() + " lines (" + item.lang + ")", Toast.LENGTH_SHORT).show();
                                WatchHistoryDb.get(getApplicationContext()).updateSubtitleSource(vodId, item.lang, item.url);
                                CloudSyncManager.get().markVodDirty(getApplicationContext(), vodId);
                                saveProgressNow(true, true);
                            }
                        });
                    } catch (Throwable t) {
                        runOnUiThread(() -> Toast.makeText(this, "Failed to download subtitle: " + t.getMessage(), Toast.LENGTH_SHORT).show());
                    }
                });
            });
            container.addView(btnItem);
        }
    }

    private void saveCompletedEpisode() {
        if (vodId <= 0) return;
        long dur = 0L;
        try {
            if (player != null && isPrepared) {
                dur = Math.max(0L, player.getDuration());
            }
        } catch (Throwable ignored) {
        }
        saveProgressRecord(0L, dur, false);
    }

    private void saveProgressNow(boolean force, boolean async) {
        if (vodId <= 0 || !isPrepared || player == null) return;
        long now = SystemClock.elapsedRealtime();
        if (!force && now - lastDbSaveAtMs < 5000L) return;
        long cur;
        long dur;
        try {
            cur = Math.max(0L, player.getCurrentPosition());
            dur = Math.max(0L, player.getDuration());
        } catch (Throwable t) {
            return;
        }
        if (!seekSettled) {
            if (cur >= Math.max(0L, pendingSeekMs - 8000L)) {
                seekSettled = true;
            } else if (force) {
                cur = pendingSeekMs;
            } else {
                return;
            }
        }
        if (cur < 3000L && !force) return;
        if (dur > 0 && cur >= dur - 10000L) {
            cur = 0L;
        }
        lastDbSaveAtMs = now;
        saveProgressRecord(cur, dur, true);
    }

    private void saveProgressRecord(final long posMs, final long durMs, boolean async) {
        if (vodId <= 0) return;
        final String baseTitle = !TextUtils.isEmpty(vodTitle) ? vodTitle
                : ((names != null && epIndex < names.size()) ? names.get(epIndex) : "");
        final String epLabel = (epTitles != null && epIndex >= 0 && epIndex < epTitles.size() && epTitles.size() > 1)
                ? epTitles.get(epIndex) : "";
        final int idx = epIndex;
        final String curStreamUrl = (urls != null && epIndex >= 0 && epIndex < urls.size()) ? urls.get(epIndex) : "";
        final String torJson = currentTorrentItem != null ? currentTorrentItem.toJsonString() : "";
        Runnable task = () -> {
            WatchHistoryDb.get(getApplicationContext()).saveProgress(
                    vodId, baseTitle, vodPic, vodYear, vodScore, vodLang, vodAudioType, idx, epLabel, posMs, durMs,
                    isTorrentMode, curStreamUrl, torJson, currentSubPath, currentSubName);
            CloudSyncManager.get().markVodDirty(getApplicationContext(), vodId);
            CloudSyncManager.get().pushIfDirtyAsync(getApplicationContext(), !async);
        };
        if (async) {
            if (!dbExec.isShutdown()) {
                dbExec.execute(task);
            } else {
                new Thread(task, "WatchHistory-Saver").start();
            }
        } else {
            task.run();
        }
    }

    private static String fmtTime(int ms) {
        int totalSec = ms / 1000;
        int h = totalSec / 3600;
        int m = (totalSec % 3600) / 60;
        int s = totalSec % 60;
        if (h > 0) return String.format(Locale.US, "%d:%02d:%02d", h, m, s);
        return String.format(Locale.US, "%02d:%02d", m, s);
    }

    private void setOsdVisible(boolean visible) {
        boolean wasFullyVisible = isFullOsdShowing();
        if (visible) {
            boolean isPhonePortrait = !isLandscape && !UiHelper.isTv(this);
            if (osdTop != null) osdTop.setVisibility(View.VISIBLE);
            if (btnScroll != null) btnScroll.setVisibility(isPhonePortrait ? View.GONE : View.VISIBLE);
            if (btnSettingsTop != null) btnSettingsTop.setVisibility(isPhonePortrait ? View.VISIBLE : View.GONE);
            if (btnSettingsBottom != null) btnSettingsBottom.setVisibility(isPhonePortrait ? View.GONE : View.VISIBLE);
            if (seekRow != null) seekRow.setVisibility(View.VISIBLE);
            if (osdBottom != null) osdBottom.setVisibility(View.VISIBLE);
            if (btnSeekNextEp != null) {
                boolean hasNext = isPhonePortrait && isSeries && urls != null && epIndex + 1 < urls.size();
                btnSeekNextEp.setVisibility(hasNext ? View.VISIBLE : View.GONE);
            }
            if (btnSeekFullscreen != null) {
                btnSeekFullscreen.setVisibility(isPhonePortrait ? View.VISIBLE : View.GONE);
            }
            if (seekHud != null) seekHud.setVisibility(View.GONE);
        }
        osdOverlay.setVisibility(visible ? View.VISIBLE : View.GONE);
        updateCenterPauseHud();
        if (subtitleView != null && subtitleView.getLayoutParams() instanceof FrameLayout.LayoutParams) {
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) subtitleView.getLayoutParams();
            lp.bottomMargin = UiHelper.dp(this, visible ? 114 : 28);
            subtitleView.setLayoutParams(lp);
        }
        if (visible) {
            if (!wasFullyVisible) {
                if (seekBar != null) seekBar.requestFocus();
                else if (btnPlayPause != null) btnPlayPause.requestFocus();
            }
            resetHideTimer();
        }
    }

    private void showQuickSeekOsd() {
        if (osdTop != null) osdTop.setVisibility(View.GONE);
        if (btnScroll != null) btnScroll.setVisibility(View.GONE);
        if (btnSettingsBottom != null) btnSettingsBottom.setVisibility(View.GONE);
        if (seekRow != null) seekRow.setVisibility(View.VISIBLE);
        if (osdBottom != null) osdBottom.setVisibility(View.VISIBLE);
        osdOverlay.setVisibility(View.VISIBLE);
        if (subtitleView != null && subtitleView.getLayoutParams() instanceof FrameLayout.LayoutParams) {
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) subtitleView.getLayoutParams();
            lp.bottomMargin = UiHelper.dp(this, 70);
            subtitleView.setLayoutParams(lp);
        }
        handler.removeCallbacks(hideOsdTask);
        handler.removeCallbacks(hideQuickSeekTask);
        handler.postDelayed(hideQuickSeekTask, 2000);
    }

    private void resetHideTimer() {
        handler.removeCallbacks(hideOsdTask);
        if (isPrepared && player != null && (player.isPlaying() || wasPlayingBeforeSeek || isSeeking)) {
            handler.postDelayed(hideOsdTask, 4500);
        }
    }

    private void setImmersive() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(lp);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            getWindow().setDecorFitsSystemWindows(false);
            android.view.WindowInsetsController ctrl = getWindow().getInsetsController();
            if (ctrl != null) {
                ctrl.hide(android.view.WindowInsets.Type.statusBars() | android.view.WindowInsets.Type.navigationBars());
                ctrl.setSystemBarsBehavior(android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        }
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    private boolean isFullOsdShowing() {
        if (osdOverlay == null || osdOverlay.getVisibility() != View.VISIBLE) return false;
        if (!isLandscape && !UiHelper.isTv(this)) {
            return osdTop != null && osdTop.getVisibility() == View.VISIBLE;
        }
        return btnScroll != null && btnScroll.getVisibility() == View.VISIBLE;
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            int keyCode = event.getKeyCode();
            if (keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
                togglePlayPause();
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_MENU || keyCode == KeyEvent.KEYCODE_INFO) {
                setOsdVisible(!isFullOsdShowing());
                return true;
            }

            if (!isPrepared) {
                View curPre = getCurrentFocus();
                boolean inTopOrBtns = false;
                if (isFullOsdShowing() && curPre != null) {
                    if (isViewInBtnRow(curPre)) {
                        inTopOrBtns = true;
                    } else if (osdTop != null) {
                        android.view.ViewParent p = curPre.getParent();
                        while (p != null) {
                            if (p == osdTop) { inTopOrBtns = true; break; }
                            p = p.getParent();
                        }
                    }
                }
                if (!inTopOrBtns) {
                    if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_MEDIA_REWIND) {
                        performAccelSeek(-1, event.getRepeatCount() > 0);
                        return true;
                    }
                    if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT || keyCode == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) {
                        performAccelSeek(1, event.getRepeatCount() > 0);
                        return true;
                    }
                }
            }

            // When controls are showing:
            if (isFullOsdShowing()) {
                // If focus is on play/pause or nearby buttons in btnRow and user presses UP -> focus SeekBar
                if (keyCode == KeyEvent.KEYCODE_DPAD_UP && (seekBar != null && !seekBar.isFocused())) {
                    View curFocus = getCurrentFocus();
                    if (curFocus != null && isViewInBtnRow(curFocus)) {
                        seekBar.requestFocus();
                        resetHideTimer();
                        return true;
                    }
                }

                // If SeekBar is focused, DPAD Left/Right uses same accelerated seek (hold-only acceleration), DPAD Down returns to play/pause
                if (seekBar != null && seekBar.isFocused()) {
                    if (keyCode == KeyEvent.KEYCODE_DPAD_UP && osdTop != null && osdTop.getVisibility() == View.VISIBLE) {
                        if (isSeeking) {
                            handler.removeCallbacks(commitSeekTask);
                            commitSeekTask.run();
                        }
                        if (osdTop.getChildCount() > 0) {
                            osdTop.getChildAt(osdTop.getChildCount() - 1).requestFocus();
                        }
                        resetHideTimer();
                        return true;
                    }
                    if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_MEDIA_REWIND) {
                        performAccelSeek(-1, event.getRepeatCount() > 0);
                        return true;
                    }
                    if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT || keyCode == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) {
                        performAccelSeek(1, event.getRepeatCount() > 0);
                        return true;
                    }
                    if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                        if (isSeeking) {
                            handler.removeCallbacks(commitSeekTask);
                            commitSeekTask.run();
                        }
                        if (btnNextEp != null && btnNextEp.getVisibility() == View.VISIBLE && btnNextEp.isEnabled()) {
                            btnNextEp.requestFocus();
                        } else if (btnPrevEp != null && btnPrevEp.getVisibility() == View.VISIBLE && btnPrevEp.isEnabled()) {
                            btnPrevEp.requestFocus();
                        } else if (btnPlayPause != null) {
                            btnPlayPause.requestFocus();
                        }
                        resetHideTimer();
                        return true;
                    }
                    if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
                        if (hasPendingSeek) {
                            handler.removeCallbacks(commitSeekTask);
                            commitSeekTask.run();
                            resetHideTimer();
                            return true;
                        }
                        togglePlayPause();
                        resetHideTimer();
                        return true;
                    }
                }
            }

            if (!isFullOsdShowing()) {
                if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_MEDIA_REWIND) {
                    performAccelSeek(-1, event.getRepeatCount() > 0);
                    return true;
                }
                if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT || keyCode == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) {
                    performAccelSeek(1, event.getRepeatCount() > 0);
                    return true;
                }
                if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
                    if (hasPendingSeek) {
                        handler.removeCallbacks(commitSeekTask);
                        commitSeekTask.run();
                        hideQuickSeekTask.run();
                        return true;
                    }
                    togglePlayPause();
                    return true;
                }
                if (keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                    if (hasPendingSeek) {
                        handler.removeCallbacks(commitSeekTask);
                        commitSeekTask.run();
                    }
                    setOsdVisible(true);
                    return true;
                }
            } else {
                resetHideTimer();
            }

            if (keyCode == KeyEvent.KEYCODE_BACK) {
                if (!UiHelper.isTv(this) && isLandscape) {
                    onBackPressed();
                    return true;
                }
                if (isFullOsdShowing()) {
                    boolean isPaused = (isPrepared && player != null && !player.isPlaying()) || !isPrepared;
                    if (isPaused) {
                        onBackPressed();
                        return true;
                    }
                    setOsdVisible(false);
                    return true;
                }
                if (!UiHelper.isCompactPortrait(this) && isPrepared && player != null && player.isPlaying()) {
                    onBackPressed();
                    return true;
                }
                // If playback is buffering, not ready, or paused, exit immediately
                if (!isPrepared || (player != null && !player.isPlaying())) {
                    onBackPressed();
                    return true;
                }
                onBackPressed();
                return true;
            }
        } else if (event.getAction() == KeyEvent.ACTION_UP) {
            int keyCode = event.getKeyCode();
            if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
                    || keyCode == KeyEvent.KEYCODE_MEDIA_REWIND || keyCode == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) {
                dpadTapStreak = 0;
                seekSessionStartTimeMs = 0L;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    private boolean isViewInBtnRow(View v) {
        if (v == null || btnScroll == null) return false;
        View cur = v;
        while (cur != null) {
            if (cur == btnScroll) return true;
            if (cur.getParent() instanceof View) {
                cur = (View) cur.getParent();
            } else {
                break;
            }
        }
        return false;
    }

    private void setupGestures() {
        touchSlop = ViewConfiguration.get(this).getScaledTouchSlop();
        gestureDetector = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                gestureMode = MODE_NONE;
                return true;
            }

            @Override
            public boolean onSingleTapConfirmed(MotionEvent e) {
                setOsdVisible(!isFullOsdShowing());
                return true;
            }

            @Override
            public boolean onDoubleTap(MotionEvent e) {
                int screenWidth = root != null && root.getWidth() > 0 ? root.getWidth() : getResources().getDisplayMetrics().widthPixels;
                float x = e.getX();
                if (x < screenWidth * 0.40f) {
                    performDoubleTapSeek(-1);
                    return true;
                } else if (x > screenWidth * 0.60f) {
                    performDoubleTapSeek(1);
                    return true;
                } else if (isLandscape || UiHelper.isTv(PlayerActivity.this)) {
                    togglePlayPause();
                    return true;
                }
                return false;
            }

            @Override
            public boolean onScroll(MotionEvent e1, MotionEvent e2, float distanceX, float distanceY) {
                if (e1 == null || e2 == null) return false;
                if (!UiHelper.isTv(PlayerActivity.this)) {
                    ViewGroup refBox = videoContainer != null ? videoContainer : root;
                    int w = refBox != null && refBox.getWidth() > 0 ? refBox.getWidth() : getResources().getDisplayMetrics().widthPixels;
                    int h = refBox != null && refBox.getHeight() > 0 ? refBox.getHeight() : getResources().getDisplayMetrics().heightPixels;
                    int edgeMargin = UiHelper.dp(PlayerActivity.this, 36);
                    float startX = e1.getX();
                    float startY = e1.getY();
                    if (startX < edgeMargin || startX > (w - edgeMargin) || startY > (h - edgeMargin) || startY < edgeMargin) {
                        return false;
                    }
                }
                float totalDx = e2.getX() - e1.getX();
                float totalDy = e2.getY() - e1.getY();
                float absDx = Math.abs(totalDx);
                float absDy = Math.abs(totalDy);

                if (gestureMode == MODE_NONE) {
                    if (absDx < touchSlop && absDy < touchSlop) {
                        return false;
                    }
                    if (absDx > absDy) {
                        gestureMode = MODE_SEEK;
                        seekStartPosMs = virtualSeekPosMs >= 0 ? virtualSeekPosMs : (player != null ? player.getCurrentPosition() : 0);
                        wasPlayingBeforeSeek = player != null && player.isPlaying();
                        if (wasPlayingBeforeSeek) {
                            try { player.pause(); } catch (Throwable ignored) {}
                        }
                        isSeeking = true;
                    } else {
                        int screenWidth = root != null && root.getWidth() > 0 ? root.getWidth() : getResources().getDisplayMetrics().widthPixels;
                        if (e1.getX() < screenWidth * 0.5f) {
                            gestureMode = MODE_BRIGHTNESS;
                            WindowManager.LayoutParams lp = getWindow().getAttributes();
                            gestureStartBrightness = lp.screenBrightness;
                            if (gestureStartBrightness < 0f) {
                                try {
                                    gestureStartBrightness = Settings.System.getInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS) / 255f;
                                } catch (Throwable t) {
                                    gestureStartBrightness = 0.5f;
                                }
                            }
                        } else {
                            gestureMode = MODE_VOLUME;
                            AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
                            if (am != null) {
                                gestureStartVolume = am.getStreamVolume(AudioManager.STREAM_MUSIC);
                                gestureMaxVolume = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                            }
                        }
                    }
                }

                if (gestureMode == MODE_SEEK) {
                    if (!isPrepared || player == null) return false;
                    int dur = player.getDuration();
                    if (dur <= 0) return false;
                    ViewGroup refBox = videoContainer != null ? videoContainer : root;
                    int screenWidth = refBox != null && refBox.getWidth() > 0 ? refBox.getWidth() : getResources().getDisplayMetrics().widthPixels;
                    if (screenWidth <= 0) screenWidth = 1280;
                    // Faster and responsive seeking: full duration spanned across ~55% screen width
                    float dragFraction = totalDx / (float) (screenWidth * 0.55f);
                    long seekRange = Math.min(dur, Math.max(300000L, (long)(dur * 0.75f)));
                    long deltaMs = (long) (dragFraction * seekRange);
                    virtualSeekPosMs = Math.max(0, Math.min(dur, seekStartPosMs + deltaMs));
                    int target = (int) virtualSeekPosMs;

                    if (seekBar != null) {
                        seekBar.setProgress((int) ((target * 1000L) / dur));
                    }
                    if (tvTime != null) {
                        tvTime.setText(fmtTime(target) + " / " + fmtTime(dur));
                    }
                    showQuickSeekOsd();

                    long totalDeltaMs = virtualSeekPosMs - seekStartPosMs;
                    int totalSec = (int) (totalDeltaMs / 1000L);
                    String text = totalSec >= 0
                            ? ("+" + fmtDelta(Math.abs(totalSec)) + "  >>")
                            : ("<<  -" + fmtDelta(Math.abs(totalSec)));
                    showSeekHudAtSide(text, totalSec >= 0 ? 1 : -1);
                    return true;
                }

                if (gestureMode == MODE_BRIGHTNESS) {
                    ViewGroup refBox = videoContainer != null ? videoContainer : root;
                    int boxHeight = (refBox != null && refBox.getHeight() > 0) ? refBox.getHeight() : getResources().getDisplayMetrics().heightPixels;
                    float swipeRange = Math.min(boxHeight * 0.45f, (float) UiHelper.dp(PlayerActivity.this, 130));
                    if (swipeRange < UiHelper.dp(PlayerActivity.this, 70)) swipeRange = UiHelper.dp(PlayerActivity.this, 70);
                    float delta = (e1.getY() - e2.getY()) / swipeRange;
                    float newBrightness = Math.max(0.01f, Math.min(1.0f, gestureStartBrightness + delta));
                    WindowManager.LayoutParams lp = getWindow().getAttributes();
                    lp.screenBrightness = newBrightness;
                    getWindow().setAttributes(lp);
                    int percent = Math.round(newBrightness * 100f);
                    showGestureHud("☀ Brightness: " + percent + "%");
                    return true;
                }

                if (gestureMode == MODE_VOLUME) {
                    ViewGroup refBox = videoContainer != null ? videoContainer : root;
                    int boxHeight = (refBox != null && refBox.getHeight() > 0) ? refBox.getHeight() : getResources().getDisplayMetrics().heightPixels;
                    float swipeRange = Math.min(boxHeight * 0.45f, (float) UiHelper.dp(PlayerActivity.this, 130));
                    if (swipeRange < UiHelper.dp(PlayerActivity.this, 70)) swipeRange = UiHelper.dp(PlayerActivity.this, 70);
                    float delta = (e1.getY() - e2.getY()) / swipeRange;
                    AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
                    if (am != null && gestureMaxVolume > 0) {
                        int newVol = Math.max(0, Math.min(gestureMaxVolume, Math.round(gestureStartVolume + delta * gestureMaxVolume)));
                        try {
                            am.setStreamVolume(AudioManager.STREAM_MUSIC, newVol, 0);
                        } catch (Throwable ignored) {}
                        int percent = Math.round((newVol / (float) gestureMaxVolume) * 100f);
                        String icon = newVol == 0 ? "🔇" : (percent < 50 ? "🔉" : "🔊");
                        showGestureHud(icon + " Volume: " + percent + "%");
                    }
                    return true;
                }

                return false;
            }

            @Override
            public boolean onFling(MotionEvent e1, MotionEvent e2, float velocityX, float velocityY) {
                // Swipe up for episodes removed per user preference
                return false;
            }
        });
    }

    private void performDoubleTapSeek(int dir) {
        if (!isPrepared || player == null) return;
        int dur = player.getDuration();
        if (dur <= 0) return;

        long now = SystemClock.elapsedRealtime();
        if (dir == lastDoubleTapDir && (now - lastDoubleTapTime) < 900L) {
            doubleTapAccumSec += 10;
        } else {
            doubleTapAccumSec = 10;
            lastDoubleTapDir = dir;
            int cur = (virtualSeekPosMs >= 0 ? (int) virtualSeekPosMs : player.getCurrentPosition());
            sessionBasePosMs = cur;
            virtualSeekPosMs = cur;
        }
        lastDoubleTapTime = now;
        isSeeking = true;
        hasPendingSeek = true;

        int deltaMs = dir * 10000;
        if (virtualSeekPosMs < 0) {
            virtualSeekPosMs = lastCommittedSeekPosMs >= 0 ? lastCommittedSeekPosMs : Math.max(0, player.getCurrentPosition());
        }
        if (dir > 0 && virtualSeekPosMs >= dur - 1000L && isSeries && urls != null && epIndex + 1 < urls.size()) {
            handler.removeCallbacks(commitSeekTask);
            handler.removeCallbacks(hideQuickSeekTask);
            handler.removeCallbacks(hideSeekHudTask);
            isSeeking = false;
            hasPendingSeek = false;
            virtualSeekPosMs = -1L;
            sessionBasePosMs = -1L;
            if (seekHud != null) seekHud.setVisibility(View.GONE);
            switchEpisode(epIndex + 1);
            return;
        }
        virtualSeekPosMs = Math.max(0, Math.min(dur, virtualSeekPosMs + deltaMs));
        int target = (int) virtualSeekPosMs;
        Log.i("NaveenFlix", "SEEK_DT dir=" + dir + " target=" + target + " base=" + sessionBasePosMs);

        if (dur > 0 && seekBar != null) {
            seekBar.setProgress((int) ((target * 1000L) / dur));
        }
        if (tvTime != null) {
            tvTime.setText(fmtTime(target) + " / " + fmtTime(dur));
        }

        showQuickSeekOsd();

        String hotstarBubble = (dir > 0 ? "" : "<<  ") + (dir > 0 ? "+" : "-") + doubleTapAccumSec + "s" + (dir > 0 ? "  >>" : "");
        showSeekHudAtSide(hotstarBubble, dir);

        handler.removeCallbacks(commitSeekTask);
        handler.postDelayed(commitSeekTask, 250);

        handler.removeCallbacks(hideQuickSeekTask);
        handler.postDelayed(hideQuickSeekTask, 2000);
    }

    private static boolean isTouchInsideView(View v, MotionEvent ev) {
        if (v == null || v.getVisibility() != View.VISIBLE) return false;
        int[] loc = new int[2];
        v.getLocationOnScreen(loc);
        float x = ev.getRawX();
        float y = ev.getRawY();
        return x >= loc[0] && x <= (loc[0] + v.getWidth())
                && y >= loc[1] && y <= (loc[1] + v.getHeight());
    }

    private void onTouchActionUp() {
        if (gestureMode == MODE_SEEK) {
            if (virtualSeekPosMs >= 0) {
                hasPendingSeek = true;
                handler.removeCallbacks(commitSeekTask);
                commitSeekTask.run();
            }
            handler.removeCallbacks(hideQuickSeekTask);
            handler.postDelayed(hideQuickSeekTask, 2000);
        } else if (gestureMode == MODE_BRIGHTNESS || gestureMode == MODE_VOLUME) {
            handler.removeCallbacks(hideSeekHudTask);
            handler.postDelayed(hideSeekHudTask, 2000);
        }
        gestureMode = MODE_NONE;
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (gestureMode != MODE_SEEK && (isTouchInsideView(seekRow, ev) || isTouchInsideView(seekBar, ev)
                || isTouchInsideView(centerPauseHud, ev)
                || (isFullOsdShowing() && (isTouchInsideView(osdTop, ev) || isTouchInsideView(osdBottom, ev))))) {
            resetHideTimer();
            return super.dispatchTouchEvent(ev);
        }

        if (!isLandscape && !UiHelper.isTv(this) && videoContainer != null) {
            float y = ev.getY();
            if (y > videoContainer.getHeight()) {
                return super.dispatchTouchEvent(ev);
            }
        }

        boolean handled = false;
        if (gestureDetector != null) {
            handled = gestureDetector.onTouchEvent(ev);
        }

        if (ev.getAction() == MotionEvent.ACTION_UP || ev.getAction() == MotionEvent.ACTION_CANCEL) {
            onTouchActionUp();
        }

        return handled || super.dispatchTouchEvent(ev);
    }

    private void releasePlayer() {
        handler.removeCallbacks(loadTimeoutTask);
        handler.removeCallbacks(tickTask);
        handler.removeCallbacks(hideOsdTask);
        handler.removeCallbacks(hideQuickSeekTask);
        handler.removeCallbacks(commitSeekTask);
        handler.removeCallbacks(torrPollTask);

        final MediaPlayer mp = player;
        if (mp != null) {
            saveProgressNow(true, true);
        }
        player = null;

        if (mp != null) {
            // Release asynchronously on background thread so native NuPlayer doesn't block the UI thread
            new Thread(() -> {
                try { mp.setDisplay(null); } catch (Throwable ignored) {}
                try { mp.reset(); } catch (Throwable ignored) {}
                try { mp.release(); } catch (Throwable ignored) {}
            }, "MediaPlayer-Releaser").start();
        }

        // Clean up TorrServer active torrent stream immediately
        if (urls != null && epIndex >= 0 && epIndex < urls.size()) {
            String u = urls.get(epIndex);
            if (u != null && (u.contains("127.0.0.1:8090") || u.contains("localhost:8090"))) {
                TorrServerManager.get().stopCurrentStream();
            }
        }
    }

    @Override
    public void onBackPressed() {
        if (!UiHelper.isTv(this) && isLandscape) {
            toggleOrientation();
            return;
        }
        if (UiHelper.isTv(this) && isPrepared && player != null && player.isPlaying()) {
            long now = SystemClock.elapsedRealtime();
            if ((now - lastBackPressMs) > 2500L) {
                lastBackPressMs = now;
                Toast.makeText(this, "Press back again to exit", Toast.LENGTH_SHORT).show();
                return;
            }
        }
        // Immediately hide all overlays and play button so no black-screen + play flash appears
        if (centerPauseHud != null) centerPauseHud.setVisibility(View.GONE);
        if (osdOverlay != null) osdOverlay.setVisibility(View.GONE);
        if (seekHud != null) seekHud.setVisibility(View.GONE);
        if (subtitleView != null) subtitleView.setVisibility(View.GONE);
        if (btnSkipSegment != null) btnSkipSegment.setVisibility(View.GONE);
        if (surfaceView != null) surfaceView.setVisibility(View.GONE);

        handler.removeCallbacks(loadTimeoutTask);
        handler.removeCallbacks(tickTask);
        handler.removeCallbacks(hideOsdTask);
        handler.removeCallbacks(hideQuickSeekTask);
        handler.removeCallbacks(commitSeekTask);
        handler.removeCallbacks(torrPollTask);
        handler.removeCallbacks(clearSeekingSafetyTask);

        final MediaPlayer oldPlayer = player;
        if (oldPlayer != null) {
            saveProgressNow(true, true);
        }
        player = null;
        isPrepared = false;
        final String curStreamUrl = (urls != null && epIndex >= 0 && epIndex < urls.size()) ? urls.get(epIndex) : "";
        finish();
        overridePendingTransition(0, 0);
        new Thread(() -> {
            if (oldPlayer != null) {
                try { oldPlayer.setDisplay(null); } catch (Throwable ignored) {}
                try { oldPlayer.stop(); } catch (Throwable ignored) {}
                try { oldPlayer.reset(); } catch (Throwable ignored) {}
                try { oldPlayer.release(); } catch (Throwable ignored) {}
            }
            if (curStreamUrl != null && (curStreamUrl.contains("127.0.0.1:8090") || curStreamUrl.contains("localhost:8090"))) {
                try { TorrServerManager.get().stopCurrentStream(); } catch (Throwable ignored) {}
            }
            try { TorrServerManager.get().stopEngineIfNotDownloading(); } catch (Throwable ignored) {}
        }, "Player-FastExit").start();
    }

    @Override
    protected void onResume() {
        super.onResume();
        TelemetryManager.get().markAppForeground();
        if (!BackendApiClient.get().isApproved(this)) {
            releasePlayer();
        handler.removeCallbacks(loadTimeoutTask);
        handler.postDelayed(loadTimeoutTask, isTorrentMode ? 40000L : 15000L);
            Intent i = new Intent(this, AuthActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            startActivity(i);
            finish();
            return;
        }
        BackendApiClient.get().verifyApprovalAsync(this, () -> releasePlayer());
        if (player != null && surfaceReady) {
            try { player.setDisplay(surfaceHolder); } catch (Throwable ignored) {}
            stopMediaPlaybackService();
        }
    }

    private void startMediaPlaybackService() {
        try {
            MediaPlaybackService.setListener(new MediaPlaybackService.PlaybackControlListener() {
                @Override public void onPlayPause() { runOnUiThread(() -> togglePlayPause()); }
                @Override public void onPrev() { runOnUiThread(() -> switchEpisode(epIndex - 1)); }
                @Override public void onNext() { runOnUiThread(() -> switchEpisode(epIndex + 1)); }
                @Override public void onStop() { runOnUiThread(() -> { releasePlayer(); finish(); }); }
            });
            Intent intent = new Intent(this, MediaPlaybackService.class);
            intent.setAction(MediaPlaybackService.ACTION_START);
            intent.putExtra("title", vodTitle);
            intent.putExtra("ep_title", formatCurrentEpisodeTitle());
            intent.putExtra("is_playing", player != null && player.isPlaying());
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent);
            } else {
                startService(intent);
            }
        } catch (Throwable ignored) {}
    }

    private void updateMediaPlaybackNotification(boolean playing) {
        if (UiHelper.isTv(this)) return;
        try {
            Intent intent = new Intent(this, MediaPlaybackService.class);
            intent.setAction(MediaPlaybackService.ACTION_UPDATE);
            intent.putExtra("title", vodTitle);
            intent.putExtra("ep_title", formatCurrentEpisodeTitle());
            intent.putExtra("is_playing", playing);
            startService(intent);
        } catch (Throwable ignored) {}
    }

    private void stopMediaPlaybackService() {
        try {
            MediaPlaybackService.setListener(null);
            stopService(new Intent(this, MediaPlaybackService.class));
        } catch (Throwable ignored) {}
    }

    @Override
    protected void onPause() {
        if (isFinishing()) {
            super.onPause();
            return;
        }
        super.onPause();
        TelemetryManager.get().flushUsageAndSync(this, true);
        handler.removeCallbacks(commitSeekTask);
        saveProgressNow(true, true);
        boolean tv = UiHelper.isTv(this);
        boolean bgAllowed = getSharedPreferences("naveenflix_prefs", Context.MODE_PRIVATE)
                .getBoolean("bg_playback_enabled", getSharedPreferences("naveenflix_prefs", Context.MODE_PRIVATE).getBoolean("bg_play_enabled", !tv));
        if (!tv && bgAllowed && player != null && isPrepared && player.isPlaying()) {
            startMediaPlaybackService();
        } else {
            if (!tv) suppressAutoPlayOnPrepare = true;
            if (player != null && isPrepared && player.isPlaying()) {
                try { player.pause(); } catch (Throwable ignored) {}
                setPlayPauseBtnState(false);
                if (btnPortraitPlay != null) btnPortraitPlay.setText("\u25B6");
                updateCenterPauseHud();
            }
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        boolean tv = UiHelper.isTv(this);
        boolean bgAllowed = getSharedPreferences("naveenflix_prefs", Context.MODE_PRIVATE)
                .getBoolean("bg_playback_enabled", getSharedPreferences("naveenflix_prefs", Context.MODE_PRIVATE).getBoolean("bg_play_enabled", !tv));
        if (isFinishing() || (tv || !bgAllowed)) {
            stopMediaPlaybackService();
            handler.removeCallbacks(loadTimeoutTask);
            releasePlayer();
            new Thread(() -> TorrServerManager.get().stopEngineIfNotDownloading()).start();
        }
    }

    @Override
    protected void onDestroy() {
        stopMediaPlaybackService();
        if (orientationEventListener != null) {
            try { orientationEventListener.disable(); } catch (Throwable ignored) {}
        }
        handler.removeCallbacks(loadTimeoutTask);
        releasePlayer();
        new Thread(() -> TorrServerManager.get().stopEngineIfNotDownloading()).start();
        try { dbExec.shutdownNow(); } catch (Throwable ignored) {}
        try { subExec.shutdownNow(); } catch (Throwable ignored) {}
        super.onDestroy();
    }
}
