package com.custom.naveenflix;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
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
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Landscape TV home browser displaying catalog channels, carousels, and collections with D-pad navigation.
 */
public class MainActivity extends Activity {
    private final ExecutorService bg = Executors.newFixedThreadPool(2);
    private final ExecutorService trailerBg = Executors.newSingleThreadExecutor();
    private LinearLayout tabBar;
    private LinearLayout sectionsContainer;
    private View progress;
    private View navSkeletonView = null;
    private TextView navSkeletonTitle = null;
    private TextView statusLabel;
    private ScrollView verticalScroll;
    private final List<TextView> tabViews = new ArrayList<TextView>();
    private int homeChannelId = 520;
    private int currentChannelId = 520;
    private static final int TAMILMV_TAB_ID = -9001;
    private static final int SPORTS_TAB_ID = -9002;
    private int loadSeq = 0;
    private List<FilmApi.SectionRow> lastLoadedRows = null;
    private List<TmdbTrendingItem> tmdbTamilMovies = null;
    private List<TmdbTrendingItem> tmdbTamilSeries = null;
    private List<TmdbTrendingItem> tmdbTvShows = null;
    private String activeTrendingLangName = "Tamil";
    private boolean isOpeningTitle = false;
    private int openGeneration = 0;
    private final java.util.Map<String, String> vodBackdropCache = new java.util.concurrent.ConcurrentHashMap<String, String>();
    private final java.util.Map<Integer, List<FilmApi.SectionRow>> channelCache = new java.util.concurrent.ConcurrentHashMap<Integer, List<FilmApi.SectionRow>>();
    private FrameLayout homeHeroWrap;
    private View splashOverlay = null;
    private ImageView homeHeroBackdrop;
    private android.webkit.WebView homeHeroTrailer;
    private final android.os.Handler heroDebounceHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private Runnable pendingHeroTask = null;
    private String activeHeroTitleKey = "";
    private String activeTrailerKey = "";
    private String activeTrailerTitle = "";
    private int lastOrientation = 0;
    private final Runnable telemetryPeriodicTask = new Runnable() {
        @Override
        public void run() {
            TelemetryManager.get().flushUsageAndSync(MainActivity.this, true);
            heroDebounceHandler.postDelayed(this, 30L * 60L * 1000L);
        }
    };
    private boolean userInteracted = false;
    private long lastHomeBackPressMs = 0L;
    private ScrollView leftNavScroll = null;
    private View lastFocusedContentView = null;
    private Runnable pendingNavAutoLoad = null;
    private volatile boolean heroTrailerPlaying = false;
    private android.content.BroadcastReceiver volumeReceiver = null;
    private int lastMusicVolume = -1;
    private String lastHistorySig = "";

    private String computeHistorySig() {
        try {
            List<WatchHistoryDb.WatchEntry> list = WatchHistoryDb.get(this).getRecentHistory(20);
            if (list == null || list.isEmpty()) return "0";
            WatchHistoryDb.WatchEntry top = list.get(0);
            return list.size() + ":" + top.vodId + ":" + top.epIndex + ":" + (top.positionMs / 1000L);
        } catch (Throwable ignored) {
            return "";
        }
    }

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
                if (sysMuted != homeHeroMuted) {
                    setHomeHeroTrailerMuted(sysMuted);
                }
                return;
            }
            int prev = lastMusicVolume;
            lastMusicVolume = curVol;
            if (sysMuted || curVol < prev) {
                if (!homeHeroMuted) setHomeHeroTrailerMuted(true);
            } else if (curVol > prev) {
                if (homeHeroMuted) setHomeHeroTrailerMuted(false);
            }
        } catch (Throwable ignored) {}
    }
    private TextView btnHomeHeroPlayPause = null;
    private TextView btnHomeHeroMute = null;
    private LinearLayout homeHeroControls = null;
    private boolean homeHeroPaused = false;
    private boolean homeHeroMuted = false;

    @Override
    public void onBackPressed() {
        long now = android.os.SystemClock.elapsedRealtime();
        if ((now - lastHomeBackPressMs) > 2500L) {
            lastHomeBackPressMs = now;
            Toast.makeText(this, "Press back again to exit", Toast.LENGTH_SHORT).show();
            return;
        }
        finishAffinity();
    }

    @Override
    public boolean dispatchKeyEvent(android.view.KeyEvent event) {
        if (event != null && event.getAction() == android.view.KeyEvent.ACTION_DOWN) {
            int kc = event.getKeyCode();
            if (kc == android.view.KeyEvent.KEYCODE_VOLUME_DOWN || kc == android.view.KeyEvent.KEYCODE_VOLUME_MUTE || kc == android.view.KeyEvent.KEYCODE_MUTE) {
                setHomeHeroTrailerMuted(true);
            } else if (kc == android.view.KeyEvent.KEYCODE_VOLUME_UP) {
                setHomeHeroTrailerMuted(false);
            }
            userInteracted = true;
            if (event.getKeyCode() == android.view.KeyEvent.KEYCODE_DPAD_RIGHT && leftNavScroll != null && leftNavScroll.getVisibility() == View.VISIBLE) {
                View cur = getCurrentFocus();
                boolean inNav = false;
                if (cur != null) {
                    android.view.ViewParent p = cur.getParent();
                    while (p != null) {
                        if (p == leftNavScroll) { inNav = true; break; }
                        p = p.getParent();
                    }
                }
                if (inNav) {
                    if (pendingNavAutoLoad != null) {
                        heroDebounceHandler.removeCallbacks(pendingNavAutoLoad);
                        pendingNavAutoLoad = null;
                    }
                    leftNavScroll.setVisibility(View.GONE);
                    Integer tagId = (cur != null && cur.getTag() instanceof Integer) ? (Integer) cur.getTag() : null;
                    if (tagId != null && (tagId.intValue() != currentChannelId || findFirstRowHsv() == null)) {
                        int tid = tagId.intValue();
                        if (tid == SPORTS_TAB_ID) {
                            loadSportsTab();
                        } else if (tid == TAMILMV_TAB_ID) {
                            loadTamilMvTab(false);
                        } else {
                            loadChannel(tid);
                        }
                        if (findFirstRowHsv() != null) {
                            focusFirstTileNow();
                        }
                        return true;
                    }
                    if (findFirstRowHsv() != null) {
                        hideNavSkeleton();
                        final View restore = lastFocusedContentView;
                        boolean focused = (restore != null && restore.isAttachedToWindow() && restore.requestFocus());
                        if (!focused) focusFirstTileNow();
                        if (!heroTrailerPlaying && !TextUtils.isEmpty(activeTrailerKey)) {
                            startHomeHeroTrailer(activeTrailerKey);
                        }
                    } else if (currentChannelId == SPORTS_TAB_ID) {
                        loadSportsTab();
                    } else {
                        loadChannel(currentChannelId);
                    }
                    return true;
                }
            }
            if (event.getKeyCode() == android.view.KeyEvent.KEYCODE_DPAD_LEFT && leftNavScroll != null) {
                View cur = getCurrentFocus();
                boolean inNav = false;
                if (cur != null) {
                    android.view.ViewParent p = cur.getParent();
                    while (p != null) {
                        if (p == leftNavScroll) { inNav = true; break; }
                        p = p.getParent();
                    }
                }
                if (!inNav && leftNavScroll.getVisibility() != View.VISIBLE) {
                    boolean atRowStart = false;
                    if (cur != null) {
                        View childInRow = cur;
                        android.view.ViewParent p = cur.getParent();
                        while (p instanceof View) {
                            if (p.getParent() instanceof HorizontalScrollView) {
                                ViewGroup row = (ViewGroup) p;
                                if (row.getChildCount() > 0 && row.getChildAt(0) == childInRow) {
                                    atRowStart = true;
                                }
                                break;
                            }
                            childInRow = (View) p;
                            p = p.getParent();
                        }
                    }
                    if (atRowStart || cur == null || findFirstRowHsv() == null) {
                        lastFocusedContentView = cur;
                        if (pendingHeroTask != null) heroDebounceHandler.removeCallbacks(pendingHeroTask);
                        leftNavScroll.setVisibility(View.VISIBLE);
                        leftNavScroll.post(() -> {
                            for (TextView tv : tabViews) {
                                if (tv.getTag() instanceof Integer && ((Integer) tv.getTag()) == currentChannelId) {
                                    tv.requestFocus();
                                    return;
                                }
                            }
                            if (!tabViews.isEmpty()) tabViews.get(0).requestFocus();
                        });
                        return true;
                    }
                }
            }
            if (event.getKeyCode() == android.view.KeyEvent.KEYCODE_DPAD_UP
                    && sectionsContainer != null) {
                View cur = getCurrentFocus();
                View firstRow = findFirstRowHsv();
                if (cur != null && firstRow != null) {
                    android.view.ViewParent p = cur.getParent();
                    while (p != null) {
                        if (p == firstRow) {
                            if (btnHomeHeroPlayPause != null && btnHomeHeroPlayPause.getVisibility() == View.VISIBLE) {
                                btnHomeHeroPlayPause.requestFocus();
                            }
                            return true;
                        }
                        p = p.getParent();
                    }
                }
            }
            if (event.getKeyCode() == android.view.KeyEvent.KEYCODE_DPAD_DOWN
                    && ((btnHomeHeroPlayPause != null && getCurrentFocus() == btnHomeHeroPlayPause)
                    || (btnHomeHeroMute != null && getCurrentFocus() == btnHomeHeroMute))) {
                focusFirstTile();
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    public boolean dispatchTouchEvent(android.view.MotionEvent ev) {
        if (ev != null && ev.getAction() == android.view.MotionEvent.ACTION_DOWN) {
            userInteracted = true;
        }
        return super.dispatchTouchEvent(ev);
    }

    private static class TmdbTrendingItem {
        int tmdbId;
        String imdbId = "";
        boolean isSeries;
        String title = "";
        String year = "";
        String pic = "";
        String backdrop = "";
        String score = "";
        String overview = "";
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (!BackendApiClient.get().isApproved(this)) {
            startActivity(new Intent(this, AuthActivity.class));
            finish();
            return;
        }
        BackendApiClient.get().verifyApprovalAsync(this, null);
        UiHelper.applyBrowserOrientation(this);
        lastOrientation = getResources().getConfiguration().orientation;
        final boolean phone = UiHelper.isCompactPortrait(this);
        final int hPad = UiHelper.dp(this, phone ? 14 : 24);

        final boolean isLand = !phone;
        FrameLayout homeOuterRoot = new FrameLayout(this);
        homeOuterRoot.setBackgroundColor(Color.parseColor("#0A0708"));

        if (isLand) {
            int screenH = getResources().getDisplayMetrics().heightPixels;
            int heroH = Math.round(screenH * 0.56f);
            homeHeroWrap = new FrameLayout(this);
            homeHeroBackdrop = new ImageView(this);
            homeHeroBackdrop.setScaleType(ImageView.ScaleType.CENTER_CROP);
            homeHeroWrap.addView(homeHeroBackdrop, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            View heroScrim = new View(this);
            heroScrim.setBackground(new GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{Color.parseColor("#660A0708"), Color.parseColor("#440A0708"), Color.parseColor("#FF0A0708")}));
            homeHeroWrap.addView(heroScrim, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            View heroLeftScrim = new View(this);
            heroLeftScrim.setBackground(new GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT,
                    new int[]{Color.parseColor("#CC0A0708"), Color.parseColor("#440A0708"), Color.TRANSPARENT}));
            homeHeroWrap.addView(heroLeftScrim, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            homeOuterRoot.addView(homeHeroWrap, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, heroH, Gravity.TOP));

            homeHeroControls = new LinearLayout(this);
            homeHeroControls.setOrientation(LinearLayout.HORIZONTAL);
            homeHeroControls.setGravity(Gravity.CENTER_VERTICAL);
            homeHeroControls.setVisibility(View.GONE);

            btnHomeHeroMute = UiHelper.createPillButton(this, "");
            PlayerIcons.setIconOnly(btnHomeHeroMute, PlayerIcons.AUDIO, 20, Color.WHITE);
            btnHomeHeroMute.setOnClickListener(v -> setHomeHeroTrailerMuted(!homeHeroMuted));
            LinearLayout.LayoutParams hmpLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            hmpLp.setMargins(0, 0, UiHelper.dp(this, 10), 0);
            homeHeroControls.addView(btnHomeHeroMute, hmpLp);

            btnHomeHeroPlayPause = UiHelper.createPillButton(this, "");
            PlayerIcons.setIconOnly(btnHomeHeroPlayPause, PlayerIcons.PAUSE, 20, Color.WHITE);
            btnHomeHeroPlayPause.setOnClickListener(v -> toggleHomeHeroPlayPause());
            homeHeroControls.addView(btnHomeHeroPlayPause);

            FrameLayout.LayoutParams hppLp = new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
            hppLp.setMargins(0, UiHelper.dp(this, 16), UiHelper.dp(this, 20), 0);
            homeOuterRoot.addView(homeHeroControls, hppLp);
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(isLand ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        root.setBackgroundColor(isLand ? Color.TRANSPARENT : Color.parseColor("#0A0708"));

        // Top navigation bar (portrait) or Left Side Nav Rail (landscape)
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(phone ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setBackgroundColor(Color.parseColor("#080A0F"));
        topBar.setPadding(hPad, UiHelper.dp(this, 10), hPad, UiHelper.dp(this, 8));

        TextView brand = new TextView(this);
        SpannableString brandText = new SpannableString("◆ NAVEENFLIX");
        brandText.setSpan(new ForegroundColorSpan(Color.parseColor("#E50914")), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        brandText.setSpan(new ForegroundColorSpan(Color.parseColor("#F5F7FA")), 1, 8, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        brandText.setSpan(new ForegroundColorSpan(Color.parseColor("#E50914")), 8, 12, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        brand.setText(brandText);
        try {
            brand.setTypeface(Typeface.createFromAsset(getAssets(), "naveenflix.ttf"));
        } catch (Throwable ignored) {
            brand.setTypeface(Typeface.SANS_SERIF);
        }
        brand.setLetterSpacing(0.06f);
        brand.setTextSize(TypedValue.COMPLEX_UNIT_SP, phone ? 19 : 22);
        brand.setPadding(0, 0, UiHelper.dp(this, phone ? 8 : 14), 0);

        HorizontalScrollView tabScroll = new HorizontalScrollView(this);
        tabScroll.setHorizontalScrollBarEnabled(false);
        tabBar = new LinearLayout(this);
        tabBar.setOrientation(LinearLayout.HORIZONTAL);
        tabBar.setGravity(Gravity.CENTER_VERTICAL);
        tabScroll.addView(tabBar);

        TextView btnSearch = UiHelper.createPillButton(this, "");
        PlayerIcons.setIconOnly(btnSearch, PlayerIcons.SEARCH, 24, Color.WHITE);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        slp.setMargins(UiHelper.dp(this, 6), 0, UiHelper.dp(this, 6), 0);
        btnSearch.setLayoutParams(slp);
        btnSearch.setOnClickListener(v -> startActivity(new Intent(this, SearchActivity.class)));

        TextView btnVoice = UiHelper.createPillButton(this, "");
        PlayerIcons.setIconOnly(btnVoice, PlayerIcons.MIC, 24, Color.WHITE);
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        vlp.setMargins(0, 0, UiHelper.dp(this, 6), 0);
        btnVoice.setLayoutParams(vlp);
        btnVoice.setOnClickListener(v -> {
            Intent intent = new Intent(this, SearchActivity.class);
            intent.putExtra("auto_voice", true);
            startActivity(intent);
        });

        TextView btnDownloads = UiHelper.createPillButton(this, phone ? "" : "Downloads");
        if (phone) {
            PlayerIcons.setIconOnly(btnDownloads, PlayerIcons.DOWNLOAD, 24, Color.WHITE);
        } else {
            PlayerIcons.setStartIcon(btnDownloads, PlayerIcons.DOWNLOAD, 18, Color.WHITE);
        }
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        dlp.setMargins(UiHelper.dp(this, 6), 0, UiHelper.dp(this, 6), 0);
        btnDownloads.setLayoutParams(dlp);
        btnDownloads.setOnClickListener(v -> startActivity(new Intent(this, DownloadsActivity.class)));

        TextView btnMenu = UiHelper.createPillButton(this, "\u25BE");
        android.graphics.drawable.Drawable profDrw = PlayerIcons.create(this, PlayerIcons.PROFILE, 24, Color.WHITE);
        btnMenu.setCompoundDrawablesWithIntrinsicBounds(profDrw, null, null, null);
        btnMenu.setCompoundDrawablePadding(UiHelper.dp(this, 4));
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        mlp.setMargins(0, 0, UiHelper.dp(this, 8), 0);
        btnMenu.setLayoutParams(mlp);
        btnMenu.setOnClickListener(v -> showProfileMenu());

        if (phone) {
            LinearLayout topRow1 = new LinearLayout(this);
            topRow1.setOrientation(LinearLayout.HORIZONTAL);
            topRow1.setGravity(Gravity.CENTER_VERTICAL);
            topRow1.addView(brand);
            View spacer = new View(this);
            topRow1.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
            topRow1.addView(btnDownloads);
            topRow1.addView(btnMenu);
            topBar.addView(topRow1, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

            LinearLayout topRow2 = new LinearLayout(this);
            topRow2.setOrientation(LinearLayout.HORIZONTAL);
            topRow2.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams tslp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            topRow2.addView(tabScroll, tslp);
            topRow2.addView(btnSearch);
            LinearLayout.LayoutParams r2lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            r2lp.setMargins(0, UiHelper.dp(this, 8), 0, 0);
            topBar.addView(topRow2, r2lp);
            root.addView(topBar, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        } else {
            // Landscape Left Side Nav Rail
            ScrollView navScroll = new ScrollView(this);
            navScroll.setVerticalScrollBarEnabled(false);
            navScroll.setBackgroundColor(Color.parseColor("#B8080A0F"));

            LinearLayout leftNav = new LinearLayout(this);
            leftNav.setOrientation(LinearLayout.VERTICAL);
            leftNav.setGravity(Gravity.CENTER_HORIZONTAL);
            leftNav.setPadding(UiHelper.dp(this, 4), UiHelper.dp(this, 10), UiHelper.dp(this, 4), UiHelper.dp(this, 12));

            TextView railLogo = new TextView(this);
            railLogo.setText("\u25C6");
            railLogo.setTextColor(Color.parseColor("#E50914"));
            railLogo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
            railLogo.setGravity(Gravity.CENTER);
            railLogo.setPadding(0, UiHelper.dp(this, 4), 0, UiHelper.dp(this, 10));
            railLogo.setOnClickListener(v -> loadChannel(homeChannelId));
            leftNav.addView(railLogo);

            leftNav.addView(createLeftRailItem(PlayerIcons.SEARCH, "Search", false, v -> startActivity(new Intent(this, SearchActivity.class))));
            leftNav.addView(createLeftRailItem(PlayerIcons.MIC, "Voice", false, v -> {
                Intent intent = new Intent(this, SearchActivity.class);
                intent.putExtra("auto_voice", true);
                startActivity(intent);
            }));

            tabBar.setOrientation(LinearLayout.VERTICAL);
            tabBar.setGravity(Gravity.CENTER_HORIZONTAL);
            if (tabBar.getParent() instanceof ViewGroup) {
                ((ViewGroup) tabBar.getParent()).removeView(tabBar);
            }
            leftNav.addView(tabBar, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

            leftNav.addView(createLeftRailItem(PlayerIcons.DOWNLOAD, "Saved", false, v -> startActivity(new Intent(this, DownloadsActivity.class))));
            leftNav.addView(createLeftRailItem(PlayerIcons.PROFILE, "Profile", false, v -> showProfileMenu()));

            navScroll.addView(leftNav);
            leftNavScroll = navScroll;
            leftNavScroll.setVisibility(View.GONE);
            leftNavScroll.getViewTreeObserver().addOnGlobalFocusChangeListener((oldFocus, newFocus) -> {
                if (newFocus == null || leftNavScroll == null || leftNavScroll.getVisibility() != View.VISIBLE) return;
                boolean inNav = false;
                android.view.ViewParent p = newFocus.getParent();
                while (p != null) {
                    if (p == leftNavScroll) { inNav = true; break; }
                    p = p.getParent();
                }
                if (!inNav) {
                    leftNavScroll.setVisibility(View.GONE);
                }
            });
            root.addView(navScroll, new LinearLayout.LayoutParams(UiHelper.dp(this, 68), LinearLayout.LayoutParams.MATCH_PARENT));
        }

        LinearLayout contentHost = root;
        if (isLand) {
            contentHost = new LinearLayout(this);
            contentHost.setOrientation(LinearLayout.VERTICAL);
            root.addView(contentHost, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));
        }

        // Subtle loader (status text hidden so no Ready/Proxy/D-Pad clutter appears)
        statusLabel = new TextView(this);
        statusLabel.setVisibility(View.GONE);
        contentHost.addView(statusLabel);

        if (isLand) {
            View heroSpacer = new View(this);
            heroSpacer.setFocusable(false);
            int heroSpaceH = Math.round(getResources().getDisplayMetrics().heightPixels * 0.42f);
            contentHost.addView(heroSpacer, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, heroSpaceH));
        }

        verticalScroll = new ScrollView(this);
        verticalScroll.setVerticalScrollBarEnabled(true);
        verticalScroll.setClipToPadding(true);
        sectionsContainer = new LinearLayout(this);
        sectionsContainer.setOrientation(LinearLayout.VERTICAL);
        sectionsContainer.setPadding(hPad, UiHelper.dp(this, 6), hPad, UiHelper.dp(this, 28));
        verticalScroll.addView(sectionsContainer);
        verticalScroll.getViewTreeObserver().addOnGlobalFocusChangeListener((oldFocus, newFocus) -> {
            if (newFocus == null || sectionsContainer == null) return;
            View firstRow = findFirstRowHsv();
            if (firstRow == null) return;
            android.view.ViewParent p = newFocus.getParent();
            while (p != null) {
                if (p == firstRow) {
                    verticalScroll.post(() -> verticalScroll.smoothScrollTo(0, 0));
                    break;
                }
                p = p.getParent();
            }
        });
        FrameLayout contentOverlayHost = new FrameLayout(this);
        contentOverlayHost.addView(verticalScroll, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // Pre-built reusable skeleton view for zero-lag fast rail scrolling
        LinearLayout skWrap = new LinearLayout(this);
        skWrap.setOrientation(LinearLayout.VERTICAL);
        skWrap.setPadding(hPad, UiHelper.dp(this, 10), hPad, UiHelper.dp(this, 12));
        skWrap.setVisibility(View.GONE);
        skWrap.setFocusable(false);
        skWrap.setClickable(false);
        navSkeletonTitle = new TextView(this);
        navSkeletonTitle.setTextColor(Color.WHITE);
        navSkeletonTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        navSkeletonTitle.setTypeface(Typeface.DEFAULT_BOLD);
        navSkeletonTitle.setPadding(UiHelper.dp(this, 6), 0, 0, UiHelper.dp(this, 12));
        skWrap.addView(navSkeletonTitle);
        LinearLayout skRow = new LinearLayout(this);
        skRow.setOrientation(LinearLayout.HORIZONTAL);
        int skW = UiHelper.dp(this, UiHelper.isTv(this) ? 134 : 114);
        int skH = UiHelper.dp(this, UiHelper.isTv(this) ? 190 : 162);
        for (int i = 0; i < 6; i++) {
            View skCard = new View(this);
            GradientDrawable gd = new GradientDrawable();
            gd.setColor(Color.parseColor("#141720"));
            gd.setStroke(UiHelper.dp(this, 1), Color.parseColor("#1FFFFFFF"));
            gd.setCornerRadius(UiHelper.dp(this, 10));
            skCard.setBackground(gd);
            LinearLayout.LayoutParams slp2 = new LinearLayout.LayoutParams(skW, skH);
            slp2.setMargins(0, 0, UiHelper.dp(this, 12), 0);
            skRow.addView(skCard, slp2);
        }
        skWrap.addView(skRow);
        navSkeletonView = skWrap;
        contentOverlayHost.addView(navSkeletonView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        progress = UiHelper.createRedSpinner(this, 44);
        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(
                UiHelper.dp(this, 44), UiHelper.dp(this, 44), Gravity.CENTER);
        contentOverlayHost.addView(progress, plp);
        contentHost.addView(contentOverlayHost, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        homeOuterRoot.addView(root, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        LinearLayout splash = new LinearLayout(this);
        splash.setOrientation(LinearLayout.VERTICAL);
        splash.setGravity(Gravity.CENTER);
        splash.setBackgroundColor(Color.parseColor("#0A0C10"));
        splash.setClickable(true);
        splash.setFocusable(false);
        TextView splashDiamond = new TextView(this);
        splashDiamond.setText("\u25C6");
        splashDiamond.setTextColor(Color.parseColor("#E50914"));
        splashDiamond.setTextSize(TypedValue.COMPLEX_UNIT_SP, 44);
        splashDiamond.setGravity(Gravity.CENTER);
        splash.addView(splashDiamond);
        TextView splashWord = new TextView(this);
        android.text.SpannableString ss = new android.text.SpannableString("NAVEENFLIX");
        ss.setSpan(new android.text.style.ForegroundColorSpan(Color.WHITE), 0, 6, 0);
        ss.setSpan(new android.text.style.ForegroundColorSpan(Color.parseColor("#E50914")), 6, 10, 0);
        splashWord.setText(ss);
        splashWord.setTextSize(TypedValue.COMPLEX_UNIT_SP, 30);
        splashWord.setTypeface(Typeface.DEFAULT_BOLD);
        splashWord.setLetterSpacing(0.14f);
        splashWord.setGravity(Gravity.CENTER);
        splashWord.setPadding(0, UiHelper.dp(this, 10), 0, UiHelper.dp(this, 20));
        splash.addView(splashWord);
        View splashBar = UiHelper.createRedSpinner(this, 40);
        splash.addView(splashBar, new LinearLayout.LayoutParams(UiHelper.dp(this, 40), UiHelper.dp(this, 40)));
        splashOverlay = splash;
        homeOuterRoot.addView(splashOverlay, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        heroDebounceHandler.postDelayed(this::hideSplashOverlay, 8000L);
        setContentView(homeOuterRoot);
        renderHomeWithHistory(null);
        bootstrap();
    }

    private void showFirstLoadBanner() {
        TextView notice = new TextView(this);
        notice.setText("\u23F3 First-time setup & catalog loading may take up to 3 minutes. Please keep the app open...");
        notice.setTextColor(Color.parseColor("#FFE082"));
        notice.setBackgroundColor(Color.parseColor("#14161A"));
        notice.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        notice.setTypeface(Typeface.DEFAULT_BOLD);
        notice.setPadding(UiHelper.dp(this, 14), UiHelper.dp(this, 12), UiHelper.dp(this, 14), UiHelper.dp(this, 12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, UiHelper.dp(this, 8), 0, UiHelper.dp(this, 10));
        sectionsContainer.addView(notice, 0, lp);
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (newConfig.orientation != lastOrientation) {
            lastOrientation = newConfig.orientation;
            stopHomeHeroTrailer();
            recreate();
        }
    }

    private void sendHeroTrailerCommand(String cmd) {
        if (homeHeroTrailer == null) return;
        try {
            String js = "(function(){var f=document.querySelector('iframe');"
                    + "if(f&&f.contentWindow){f.contentWindow.postMessage(JSON.stringify({event:'command',func:'" + cmd + "',args:[]}),'*');}})();";
            homeHeroTrailer.evaluateJavascript(js, null);
        } catch (Throwable ignored) {}
    }

    @Override
    protected void onPause() {
        if (pendingHeroTask != null) heroDebounceHandler.removeCallbacks(pendingHeroTask);
        if (homeHeroTrailer != null) {
            try {
                if (!homeHeroPaused && homeHeroTrailer.getVisibility() == View.VISIBLE) {
                    sendHeroTrailerCommand("pauseVideo");
                }
                homeHeroTrailer.onPause();
            } catch (Throwable ignored) {}
        }
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (volumeReceiver != null) {
            try { unregisterReceiver(volumeReceiver); } catch (Throwable ignored) {}
            volumeReceiver = null;
        }
        if (pendingHeroTask != null) heroDebounceHandler.removeCallbacks(pendingHeroTask);
        heroDebounceHandler.removeCallbacks(telemetryPeriodicTask);
        if (homeHeroTrailer != null) {
            try {
                homeHeroTrailer.onPause();
                homeHeroTrailer.loadUrl("about:blank");
                if (homeHeroWrap != null) homeHeroWrap.removeView(homeHeroTrailer);
                homeHeroTrailer.destroy();
            } catch (Throwable ignored) {}
            homeHeroTrailer = null;
        }
        trailerBg.shutdownNow();
        bg.shutdownNow();
        super.onDestroy();
    }

    @Override
    protected void onStop() {
        super.onStop();
        heroDebounceHandler.removeCallbacks(telemetryPeriodicTask);
        TelemetryManager.get().flushUsageAndSync(this, true);
    }

    @Override
    protected void onResume() {
        super.onResume();
        registerVolumeSync();
        syncMuteFromSystem();
        TelemetryManager.get().markAppForeground();
        TelemetryManager.get().flushUsageAndSync(this, false);
        heroDebounceHandler.removeCallbacks(telemetryPeriodicTask);
        heroDebounceHandler.postDelayed(telemetryPeriodicTask, 30L * 60L * 1000L);
        if (homeHeroTrailer != null && homeHeroTrailer.getVisibility() == View.VISIBLE && !TextUtils.isEmpty(activeTrailerKey)) {
            try {
                homeHeroTrailer.onResume();
                if (!homeHeroPaused) {
                    sendHeroTrailerCommand("playVideo");
                }
            } catch (Throwable ignored) {}
        }
        isOpeningTitle = false;
        openGeneration++;
        if (!BackendApiClient.get().isApproved(this)) {
            startActivity(new Intent(this, AuthActivity.class));
            finish();
            return;
        }
        BackendApiClient.get().verifyApprovalAsync(this, null);
        if (currentChannelId == homeChannelId) {
            String curSig = computeHistorySig();
            if (sectionsContainer.getChildCount() == 0 || !curSig.equals(lastHistorySig)) {
                userInteracted = false;
                hideNavSkeleton();
                renderHomeWithHistory(lastLoadedRows);
            }
        } else if (sectionsContainer.getChildCount() == 0) {
            List<FilmApi.SectionRow> cached = channelCache.get(currentChannelId);
            if (cached != null && !cached.isEmpty()) {
                hideNavSkeleton();
                if (progress != null) progress.setVisibility(View.GONE);
                renderSections(cached);
            }
        }
        CloudSyncManager.get().pullAndMergeAsync(this, updated -> {
            if (updated) {
                runOnUiThread(() -> {
                    if (currentChannelId == homeChannelId) {
                        String curSig = computeHistorySig();
                        if (!curSig.equals(lastHistorySig)) {
                            renderHomeWithHistory(lastLoadedRows);
                        }
                    }
                });
            }
        });
    }

    private void bootstrap() {
        AppConfigManager.get().refreshAsync(this, false, (cfg, fromNet) -> runOnUiThread(() -> {
            if (isFinishing()) return;
            if (!TextUtils.isEmpty(cfg.noticeMessage)) {
                Toast.makeText(MainActivity.this, cfg.noticeMessage, Toast.LENGTH_LONG).show();
            }
            if (cfg.maintenanceMode) {
                progress.setVisibility(View.GONE);
                statusLabel.setText("Maintenance in progress: " + cfg.noticeMessage);
                return;
            }
            if (AppConfigManager.isUpdateAvailable(MainActivity.this, cfg)) {
                AppConfigManager.showUpdateDialog(MainActivity.this, cfg);
                if (AppConfigManager.isUpdateMandatory(MainActivity.this, cfg)) {
                    progress.setVisibility(View.GONE);
                    statusLabel.setText("Update required to continue");
                    return;
                }
            }
            startCatalogBootstrap();
        }));
    }

    private void startCatalogBootstrap() {
        CloudSyncManager.get().pullAndMergeAsync(this, updated -> {
            if (updated) {
                runOnUiThread(() -> {
                    if (currentChannelId == homeChannelId) {
                        renderHomeWithHistory(lastLoadedRows);
                    }
                });
            }
        });
        bg.execute(() -> {
            Throwable lastErr = null;
            for (int attempt = 0; attempt < 4; attempt++) {
                try {
                    FilmApi.ensureSessionReady();
                    final List<FilmApi.ChannelTab> tabs = FilmApi.getChannels();
                    runOnUiThread(() -> {
                        populateTabs(tabs);
                        if (!tabs.isEmpty()) {
                            homeChannelId = tabs.get(0).id;
                            loadChannel(homeChannelId);
                        } else {
                            homeChannelId = 520;
                            loadChannel(520);
                        }
                    });
                    return;
                } catch (BackendApiClient.AuthExpiredException authErr) {
                    runOnUiThread(() -> {
                        startActivity(new Intent(MainActivity.this, AuthActivity.class));
                        finish();
                    });
                    return;
                } catch (final Throwable t) {
                    lastErr = t;
                    final int nextTry = attempt + 2;
                    if (attempt < 3) {
                        runOnUiThread(() -> statusLabel.setText("Waiting for network (try " + nextTry + "/4)..."));
                        try {
                            Thread.sleep(2000);
                        } catch (InterruptedException ignored) {
                            break;
                        }
                    }
                }
            }
            final String msg = lastErr != null ? lastErr.getMessage() : "Network unavailable";
            runOnUiThread(() -> {
                hideSplashOverlay();
                progress.setVisibility(View.GONE);
                statusLabel.setText("Offline / Error: " + msg);
                Toast.makeText(this, "Init error: " + msg, Toast.LENGTH_LONG).show();
            });
        });
    }

    private void populateTabs(List<FilmApi.ChannelTab> tabs) {
        tabBar.removeAllViews();
        tabViews.clear();
        boolean isLandRail = !UiHelper.isCompactPortrait(this);
        boolean hasSportsChannel = false;
        for (int i = 0; i < tabs.size(); i++) {
            final FilmApi.ChannelTab tab = tabs.get(i);
            String lower = tab.name != null ? tab.name.toLowerCase(java.util.Locale.US) : "";
            if (lower.contains("sport")) hasSportsChannel = true;
            if (isLandRail) {
                String icon = PlayerIcons.TV;
                String shortLabel = tab.name;
                if (lower.contains("recommend") || lower.contains("home")) { icon = PlayerIcons.PLAY; shortLabel = "Home"; }
                else if (lower.contains("movie")) { icon = PlayerIcons.FILM; shortLabel = "Movies"; }
                else if (lower.contains("tv") || lower.contains("show") || lower.contains("series")) { icon = PlayerIcons.TV; shortLabel = "Shows"; }
                else if (lower.contains("anime")) { icon = PlayerIcons.STAR; shortLabel = "Anime"; }
                else if (lower.contains("sport")) { icon = PlayerIcons.BOLT; shortLabel = "Sports"; }
                TextView tv = createLeftRailItem(icon, shortLabel, tab.id == currentChannelId, v -> {
                    if (pendingNavAutoLoad != null) heroDebounceHandler.removeCallbacks(pendingNavAutoLoad);
                    if (leftNavScroll != null) leftNavScroll.setVisibility(View.GONE);
                    if (currentChannelId != tab.id) {
                        loadChannel(tab.id);
                    }
                    sectionsContainer.post(this::focusFirstTile);
                });
                final String navLabel = shortLabel;
                tv.setOnFocusChangeListener((v, hasFocus) -> {
                    if (hasFocus && currentChannelId != tab.id) {
                        if (pendingNavAutoLoad != null) heroDebounceHandler.removeCallbacks(pendingNavAutoLoad);
                        showInstantNavSkeleton(navLabel);
                        pendingNavAutoLoad = () -> {
                            if (!isFinishing() && currentChannelId != tab.id && v.isFocused()) {
                                loadChannel(tab.id);
                            }
                        };
                        heroDebounceHandler.postDelayed(pendingNavAutoLoad, 600L);
                    }
                });
                tv.setTag(Integer.valueOf(tab.id));
                tabBar.addView(tv);
                tabViews.add(tv);
            } else {
                TextView tv = UiHelper.createPillButton(this, tab.name);
                tv.setTag(Integer.valueOf(tab.id));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                lp.setMargins(0, 0, UiHelper.dp(this, 8), 0);
                tv.setLayoutParams(lp);
                tv.setOnClickListener(v -> loadChannel(tab.id));
                tabBar.addView(tv);
                tabViews.add(tv);
            }
        }
        if (!hasSportsChannel) {
            if (isLandRail) {
                TextView spTab = createLeftRailItem(PlayerIcons.BOLT, "Sports", currentChannelId == SPORTS_TAB_ID, v -> {
                    if (pendingNavAutoLoad != null) heroDebounceHandler.removeCallbacks(pendingNavAutoLoad);
                    if (leftNavScroll != null) leftNavScroll.setVisibility(View.GONE);
                    if (currentChannelId != SPORTS_TAB_ID) {
                        loadSportsTab();
                    }
                    sectionsContainer.post(this::focusFirstTile);
                });
                spTab.setOnFocusChangeListener((v, hasFocus) -> {
                    if (hasFocus && currentChannelId != SPORTS_TAB_ID) {
                        if (pendingNavAutoLoad != null) heroDebounceHandler.removeCallbacks(pendingNavAutoLoad);
                        showInstantNavSkeleton("Sports");
                        pendingNavAutoLoad = () -> {
                            if (!isFinishing() && currentChannelId != SPORTS_TAB_ID && v.isFocused()) {
                                loadSportsTab();
                            }
                        };
                        heroDebounceHandler.postDelayed(pendingNavAutoLoad, 600L);
                    }
                });
                spTab.setTag(Integer.valueOf(SPORTS_TAB_ID));
                tabBar.addView(spTab);
                tabViews.add(spTab);
            } else {
                TextView spTab = UiHelper.createPillButton(this, "Sports");
                spTab.setTag(Integer.valueOf(SPORTS_TAB_ID));
                LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                slp.setMargins(0, 0, UiHelper.dp(this, 8), 0);
                spTab.setLayoutParams(slp);
                spTab.setOnClickListener(v -> loadSportsTab());
                tabBar.addView(spTab);
                tabViews.add(spTab);
            }
        }
        TextView tmvTab = UiHelper.createPillButton(this, "P2P Releases");
        tmvTab.setTag(Integer.valueOf(TAMILMV_TAB_ID));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tlp.setMargins(0, 0, UiHelper.dp(this, 8), 0);
        tmvTab.setLayoutParams(tlp);
        tmvTab.setOnClickListener(v -> loadTamilMvTab(false));
        tmvTab.setVisibility(View.GONE);
        tabBar.addView(tmvTab);
        tabViews.add(tmvTab);
    }

    private TextView createLeftRailItem(String iconType, String label, boolean selected, View.OnClickListener onClick) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f);
        tv.setTextColor(selected ? Color.WHITE : Color.parseColor("#B0FFFFFF"));
        tv.setTypeface(selected ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        tv.setPadding(UiHelper.dp(this, 3), UiHelper.dp(this, 3), UiHelper.dp(this, 3), UiHelper.dp(this, 3));
        tv.setFocusable(true);
        tv.setFocusableInTouchMode(false);
        tv.setClickable(true);
        android.graphics.drawable.Drawable d = PlayerIcons.create(this, iconType, 17, selected ? Color.parseColor("#E50914") : Color.WHITE);
        tv.setCompoundDrawablesWithIntrinsicBounds(null, d, null, null);
        tv.setCompoundDrawablePadding(UiHelper.dp(this, 1));
        tv.setBackgroundResource(R.drawable.focus_btn);
        tv.setSelected(selected);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, UiHelper.dp(this, 1), 0, UiHelper.dp(this, 1));
        tv.setLayoutParams(lp);
        tv.setOnClickListener(onClick);
        tv.setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus) {
                if (pendingNavAutoLoad != null) {
                    heroDebounceHandler.removeCallbacks(pendingNavAutoLoad);
                    pendingNavAutoLoad = null;
                }
                if (progress != null) progress.setVisibility(View.GONE);
                if (navSkeletonView != null) navSkeletonView.setVisibility(View.GONE);
                if (verticalScroll != null) verticalScroll.setVisibility(View.VISIBLE);
            }
        });
        return tv;
    }

    private void showInstantNavSkeleton(String label) {
        if (pendingHeroTask != null) {
            heroDebounceHandler.removeCallbacks(pendingHeroTask);
            pendingHeroTask = null;
        }
        // Hide YouTube WebView immediately so its white spinner NEVER overlaps our red loader
        heroTrailerPlaying = false;
        if (homeHeroTrailer != null) {
            homeHeroTrailer.setAlpha(0f);
            homeHeroTrailer.setVisibility(View.INVISIBLE);
            sendHeroTrailerCommand("pauseVideo");
        }
        if (homeHeroBackdrop != null) {
            homeHeroBackdrop.animate().cancel();
            homeHeroBackdrop.setAlpha(1f);
            homeHeroBackdrop.setVisibility(View.VISIBLE);
        }
        if (homeHeroControls != null) homeHeroControls.setVisibility(View.GONE);
        if (navSkeletonTitle != null) navSkeletonTitle.setText(label);
        if (verticalScroll != null) verticalScroll.setVisibility(View.INVISIBLE);
        if (navSkeletonView != null) navSkeletonView.setVisibility(View.VISIBLE);
        if (progress != null) {
            progress.setVisibility(View.VISIBLE);
            progress.bringToFront();
        }
    }

    private void hideNavSkeleton() {
        if (navSkeletonView != null) navSkeletonView.setVisibility(View.GONE);
        if (verticalScroll != null) verticalScroll.setVisibility(View.VISIBLE);
    }

    private void clearHero() {
        if (pendingHeroTask != null) heroDebounceHandler.removeCallbacks(pendingHeroTask);
        activeHeroTitleKey = "";
        activeTrailerKey = "";
        activeTrailerTitle = "";
        stopHomeHeroTrailer();
        if (homeHeroBackdrop != null) homeHeroBackdrop.setImageDrawable(null);
    }

    private void loadSportsTab() {
        currentChannelId = SPORTS_TAB_ID;
        for (TextView tv : tabViews) {
            Integer id = (Integer) tv.getTag();
            tv.setSelected(id != null && id.intValue() == SPORTS_TAB_ID);
        }
        progress.setVisibility(View.VISIBLE);
        clearHero();
        showInstantNavSkeleton("Sports");
        final int seq = ++loadSeq;
        bg.execute(() -> {
            try {
                final List<FilmApi.VodItem> cricket = FilmApi.search("Cricket", 1);
                final List<FilmApi.VodItem> football = FilmApi.search("Football", 1);
                final List<FilmApi.VodItem> wwe = FilmApi.search("WWE", 1);
                runOnUiThread(() -> {
                    if (seq != loadSeq || isFinishing()) return;
                    progress.setVisibility(View.GONE);
                    hideNavSkeleton();
                    sectionsContainer.removeAllViews();
                    if (!cricket.isEmpty()) addVodSectionRow("Cricket & IPL", cricket);
                    if (!football.isEmpty()) addVodSectionRow("Football & Leagues", football);
                    if (!wwe.isEmpty()) addVodSectionRow("Wrestling & Combat", wwe);
                    if (cricket.isEmpty() && football.isEmpty() && wwe.isEmpty()) {
                        Toast.makeText(MainActivity.this, "No sports titles found", Toast.LENGTH_SHORT).show();
                    }
                });
            } catch (Throwable t) {
                runOnUiThread(() -> {
                    if (seq != loadSeq || isFinishing()) return;
                    progress.setVisibility(View.GONE);
                    hideNavSkeleton();
                    Toast.makeText(MainActivity.this, "Sports load error: " + t.getMessage(), Toast.LENGTH_SHORT).show();
                });
            }
        });
    }

    private void loadChannel(final int channelId) {
        currentChannelId = channelId;
        final int seq = ++loadSeq;
        String tabLabel = "Loading";
        for (TextView tv : tabViews) {
            Integer id = (Integer) tv.getTag();
            boolean match = id != null && id.intValue() == channelId;
            tv.setSelected(match);
            if (match && tv.getText() != null) tabLabel = tv.getText().toString();
        }
        statusLabel.setText("Loading channel...");
        clearHero();
        List<FilmApi.SectionRow> cachedRows = channelCache.get(channelId);
        if (cachedRows != null && !cachedRows.isEmpty()) {
            progress.setVisibility(View.GONE);
            hideNavSkeleton();
            if (channelId == homeChannelId) {
                lastLoadedRows = cachedRows;
                renderHomeWithHistory(cachedRows);
            } else {
                renderSections(cachedRows);
            }
            return;
        }
        showInstantNavSkeleton(tabLabel);
        if (verticalScroll != null) verticalScroll.scrollTo(0, 0);
        lastFocusedContentView = null;
        bg.execute(() -> {
            try {
                final List<FilmApi.SectionRow> rows = FilmApi.getChannelSections(channelId, 1);
                if (rows != null && !rows.isEmpty()) channelCache.put(channelId, rows);
                final int port = FilmApp.get().getProxyPort();
                runOnUiThread(() -> {
                    if (seq != loadSeq) return;
                    progress.setVisibility(View.GONE);
                    hideNavSkeleton();
                    statusLabel.setText("Ready (Proxy :" + port + ") \u2022 Use D-Pad to browse, OK to open");
                    if (channelId == homeChannelId) {
                        lastLoadedRows = rows;
                        renderHomeWithHistory(rows);
                    } else {
                        renderSections(rows);
                    }
                });
                if (channelId == homeChannelId && tmdbTamilMovies == null && tmdbTamilSeries == null) {
                    trailerBg.execute(() -> {
                        loadTmdbTamilTrendingSync();
                        if (tmdbTamilMovies != null || tmdbTamilSeries != null) {
                            runOnUiThread(() -> {
                                if (seq == loadSeq && !isFinishing() && currentChannelId == homeChannelId) {
                                    renderHomeWithHistory(lastLoadedRows);
                                }
                            });
                        }
                    });
                }
            } catch (final Throwable t) {
                Log.e("NaveenFlix", "Channel load failed: " + channelId, t);
                runOnUiThread(() -> {
                    if (seq != loadSeq) return;
                    progress.setVisibility(View.GONE);
                    hideNavSkeleton();
                    statusLabel.setText("Failed: " + (t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName()));
                });
            }
        });
    }

    private void loadTmdbTamilTrendingSync() {
        try {
            org.json.JSONObject res = BackendApiClient.get().getTamilTrending(MainActivity.this);
            activeTrendingLangName = res.optString("languageName", "Tamil");
            tmdbTamilMovies = parseTmdbList(res.optJSONArray("movies"));
            tmdbTamilSeries = parseTmdbList(res.optJSONArray("series"));
            tmdbTvShows = parseTmdbList(res.optJSONArray("tvShows"));
        } catch (Throwable t) {
            Log.w("NaveenFlix", "TMDB Tamil trending skipped: " + t.getMessage());
        }
    }

    private static List<TmdbTrendingItem> parseTmdbList(org.json.JSONArray arr) {
        List<TmdbTrendingItem> list = new ArrayList<TmdbTrendingItem>();
        if (arr == null) return list;
        for (int i = 0; i < arr.length(); i++) {
            org.json.JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            TmdbTrendingItem it = new TmdbTrendingItem();
            it.tmdbId = o.optInt("tmdbId", 0);
            it.imdbId = o.optString("imdbId", "");
            it.isSeries = o.optBoolean("isSeries", false);
            it.title = o.optString("title", "");
            it.year = o.optString("year", "");
            it.pic = o.optString("pic", "");
            it.backdrop = o.optString("backdrop", "");
            it.score = o.optString("score", "");
            it.overview = o.optString("overview", "");
            if (!TextUtils.isEmpty(it.title)) list.add(it);
        }
        return list;
    }

    private void hideSplashOverlay() {
        if (splashOverlay == null || splashOverlay.getVisibility() != View.VISIBLE) return;
        final View s = splashOverlay;
        splashOverlay = null;
        s.animate().alpha(0f).setDuration(240).withEndAction(() -> s.setVisibility(View.GONE)).start();
    }

    private void renderHomeWithHistory(List<FilmApi.SectionRow> remoteRows) {
        lastHistorySig = computeHistorySig();
        ImageLoader.clearPending(sectionsContainer);
        if (remoteRows != null && !remoteRows.isEmpty()) {
            hideSplashOverlay();
        }
        sectionsContainer.removeAllViews();
        verticalScroll.scrollTo(0, 0);

        List<FilmApi.VodItem> history = WatchHistoryDb.get(this).getRecentHistoryAsVodItems(20);
        if (!history.isEmpty()) {
            addVodSectionRow("Continue Watching", history, true);
        }
        boolean isLandMode = !UiHelper.isCompactPortrait(this);
        if (isLandMode && tmdbTamilMovies != null && !tmdbTamilMovies.isEmpty()) {
            int topN = Math.min(10, tmdbTamilMovies.size());
            addTmdbSectionRow("Top 10 in " + activeTrendingLangName + " Today",
                    new ArrayList<TmdbTrendingItem>(tmdbTamilMovies.subList(0, topN)), true);
        }
        if (tmdbTamilMovies != null && !tmdbTamilMovies.isEmpty()) {
            addTmdbSectionRow(activeTrendingLangName + " Trending Movies", tmdbTamilMovies, false);
        }
        if (tmdbTamilSeries != null && !tmdbTamilSeries.isEmpty()) {
            addTmdbSectionRow(activeTrendingLangName + " Trending Web Series", tmdbTamilSeries, false);
        }
        if (tmdbTvShows != null && !tmdbTvShows.isEmpty()) {
            addTmdbSectionRow(activeTrendingLangName + " TV Serials & Shows", tmdbTvShows, false);
        }
        if (remoteRows != null) {
            for (FilmApi.SectionRow sec : remoteRows) {
                addVodSectionRow(sec.title, sec.items);
            }
        }
        if (!userInteracted) {
            focusFirstTileIfNeeded();
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && !userInteracted) {
            focusFirstTileIfNeeded();
        }
    }

    private HorizontalScrollView findFirstRowHsv() {
        if (sectionsContainer == null) return null;
        for (int i = 0; i < sectionsContainer.getChildCount(); i++) {
            View c = sectionsContainer.getChildAt(i);
            if (c instanceof HorizontalScrollView) return (HorizontalScrollView) c;
        }
        return null;
    }

    private void focusFirstTileNow() {
        hideNavSkeleton();
        HorizontalScrollView hsv = findFirstRowHsv();
        if (hsv == null) return;
        hsv.scrollTo(0, 0);
        if (hsv.getChildCount() > 0 && hsv.getChildAt(0) instanceof ViewGroup) {
            ViewGroup row = (ViewGroup) hsv.getChildAt(0);
            if (row.getChildCount() > 0) {
                final View firstCard = row.getChildAt(0);
                if (!firstCard.requestFocus()) {
                    firstCard.post(() -> {
                        if (!isFinishing()) firstCard.requestFocus();
                    });
                }
            }
        }
    }

    private void focusFirstTile() {
        focusFirstTileNow();
    }

    private void focusFirstTileIfNeeded() {
        HorizontalScrollView hsv = findFirstRowHsv();
        if (hsv == null) return;
        hsv.scrollTo(0, 0);
        if (hsv.getChildCount() > 0 && hsv.getChildAt(0) instanceof ViewGroup) {
            ViewGroup row = (ViewGroup) hsv.getChildAt(0);
            if (row.getChildCount() > 0) {
                final View firstCard = row.getChildAt(0);
                firstCard.post(() -> {
                    if (!isFinishing() && !userInteracted) {
                        boolean ok = firstCard.requestFocus();
                        android.util.Log.i("NaveenFlix", "FOCUS_FIRST_0 ok=" + ok + " hasFocus=" + firstCard.hasFocus());
                    }
                });
                firstCard.postDelayed(() -> {
                    if (!isFinishing() && !userInteracted && !firstCard.hasFocus()) {
                        boolean ok = firstCard.requestFocus();
                        android.util.Log.i("NaveenFlix", "FOCUS_FIRST_220 ok=" + ok + " hasFocus=" + firstCard.hasFocus());
                    }
                }, 220L);
                firstCard.postDelayed(() -> {
                    if (!isFinishing() && !userInteracted && !firstCard.hasFocus()) {
                        boolean ok = firstCard.requestFocus();
                        android.util.Log.i("NaveenFlix", "FOCUS_FIRST_500 ok=" + ok + " hasFocus=" + firstCard.hasFocus());
                    }
                }, 500L);
            }
        }
    }

    private LinearLayout addSectionHeaderWithViewAll(String title, int count, View.OnClickListener onViewAll) {
        LinearLayout hdr = new LinearLayout(this);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        hdr.setPadding(0, UiHelper.dp(this, 4), 0, UiHelper.dp(this, 6));

        TextView header = new TextView(this);
        header.setText(title);
        header.setTextColor(Color.parseColor("#FFFFFF"));
        header.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        header.setTypeface(Typeface.DEFAULT_BOLD);
        hdr.addView(header, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        sectionsContainer.addView(hdr);
        return hdr;
    }

    private View createViewAllTile(int cardW, int posterH, int count, View.OnClickListener onViewAll) {
        TextView tile = new TextView(this);
        tile.setTag("btn_view_all");
        tile.setText("View All\n(" + count + ") \u203a");
        tile.setTextColor(Color.WHITE);
        tile.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tile.setTypeface(Typeface.DEFAULT_BOLD);
        tile.setGravity(Gravity.CENTER);
        tile.setFocusable(true);
        tile.setFocusableInTouchMode(false);
        final int wPx = UiHelper.dp(this, cardW);
        final int hPx = UiHelper.dp(this, posterH);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(wPx, hPx);
        lp.setMargins(0, 0, UiHelper.dp(this, 10), 0);
        tile.setLayoutParams(lp);
        final GradientDrawable normalBg = new GradientDrawable();
        normalBg.setColor(Color.parseColor("#141822"));
        normalBg.setCornerRadius(UiHelper.dp(this, 10));
        normalBg.setStroke(UiHelper.dp(this, 1), Color.parseColor("#33FFFFFF"));
        final GradientDrawable focusBg = new GradientDrawable();
        focusBg.setColor(Color.parseColor("#242938"));
        focusBg.setCornerRadius(UiHelper.dp(this, 10));
        focusBg.setStroke(UiHelper.dp(this, 2), Color.parseColor("#E50914"));
        tile.setBackground(normalBg);
        tile.setOnFocusChangeListener((v, hasFocus) -> {
            tile.setBackground(hasFocus ? focusBg : normalBg);
            if (hasFocus && v.getParent() instanceof ViewGroup) {
                ViewGroup row = (ViewGroup) v.getParent();
                for (int i = 0; i < row.getChildCount(); i++) {
                    View ch = row.getChildAt(i);
                    if (ch != v) {
                        ch.setSelected(false);
                        if (ch instanceof ViewGroup) {
                            for (int j = 0; j < ((ViewGroup) ch).getChildCount(); j++) {
                                ((ViewGroup) ch).getChildAt(j).setSelected(false);
                            }
                        }
                    }
                }
            }
        });
        tile.setOnClickListener(onViewAll);
        tile.setOnKeyListener((v, keyCode, event) ->
                event.getAction() == android.view.KeyEvent.ACTION_DOWN && keyCode == android.view.KeyEvent.KEYCODE_DPAD_RIGHT);
        return tile;
    }

    private void addVodSectionRow(final String title, final List<FilmApi.VodItem> items) {
        addVodSectionRow(title, items, false);
    }

    private void addVodSectionRow(final String title, final List<FilmApi.VodItem> items, final boolean isHistory) {
        if (items == null || items.isEmpty()) return;
        final LinearLayout hdr = addSectionHeaderWithViewAll(title, items.size(), v -> showAllItemsDialog(title, items, null, isHistory));

        final HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        hsv.setClipToPadding(false);
        final LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        final int cardW = UiHelper.isTv(this) ? 134 : 114;
        final int posterH = UiHelper.isTv(this) ? 190 : 162;
        final int cardWpx = UiHelper.dp(this, cardW);
        final int posterHpx = UiHelper.dp(this, posterH);
        final boolean isPortrait = !UiHelper.isTv(this) && getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT;
        final int landWpx = isPortrait ? Math.round(posterHpx * 1.65f * 0.48f) : Math.round(posterHpx * 1.95f);
        int endPad = UiHelper.isTv(this) ? UiHelper.dp(this, 16) : Math.max(UiHelper.dp(this, 16), getResources().getDisplayMetrics().widthPixels - landWpx - UiHelper.dp(this, 36));
        row.setPadding(UiHelper.dp(this, 4), UiHelper.dp(this, 4), endPad, UiHelper.dp(this, 6));

        final LinearLayout focusInfo = new LinearLayout(this);
        focusInfo.setOrientation(LinearLayout.VERTICAL);
        focusInfo.setPadding(UiHelper.dp(this, 6), UiHelper.dp(this, isPortrait ? 4 : 8), UiHelper.dp(this, 16), UiHelper.dp(this, isPortrait ? 4 : 6));
        int infoW = isPortrait ? ViewGroup.LayoutParams.MATCH_PARENT : Math.max(UiHelper.dp(this, 320), Math.round(getResources().getDisplayMetrics().widthPixels * 0.56f));
        focusInfo.setLayoutParams(new LinearLayout.LayoutParams(infoW, ViewGroup.LayoutParams.WRAP_CONTENT));
        final TextView tvFocusMeta = new TextView(this);
        tvFocusMeta.setTextColor(Color.WHITE);
        tvFocusMeta.setShadowLayer(4f, 0f, 1f, Color.parseColor("#CC000000"));
        tvFocusMeta.setTextSize(TypedValue.COMPLEX_UNIT_SP, isPortrait ? 13 : 16);
        tvFocusMeta.setTypeface(Typeface.DEFAULT_BOLD);
        tvFocusMeta.setSingleLine(true);
        tvFocusMeta.setEllipsize(TextUtils.TruncateAt.END);
        focusInfo.addView(tvFocusMeta);

        final TextView tvFocusDesc = new TextView(this);
        tvFocusDesc.setTextColor(Color.parseColor("#C8D0DC"));
        tvFocusDesc.setShadowLayer(4f, 0f, 1f, Color.parseColor("#CC000000"));
        tvFocusDesc.setTextSize(TypedValue.COMPLEX_UNIT_SP, isPortrait ? 12 : 12.5f);
        tvFocusDesc.setMaxLines(2);
        tvFocusDesc.setEllipsize(TextUtils.TruncateAt.END);
        tvFocusDesc.setPadding(0, UiHelper.dp(this, 2), 0, 0);
        focusInfo.addView(tvFocusDesc);
        int hdrIdx = sectionsContainer.indexOfChild(hdr);
        if (hdrIdx >= 0) {
            sectionsContainer.addView(focusInfo, hdrIdx);
        } else {
            sectionsContainer.addView(focusInfo);
        }

        final View[] activeCard = new View[1];
        final FilmApi.VodItem[] activeItem = new FilmApi.VodItem[1];
        final int rowCount = Math.min(10, items.size());
        final Runnable[] selectVodCard = new Runnable[rowCount];
        final boolean[] allowHeroUpdate = new boolean[]{false};
        for (int i = 0; i < rowCount; i++) {
            final int pos = i;
            final FilmApi.VodItem item = items.get(i);
            final View card;
            if (isHistory) {
                final View[] holder = new View[1];
                holder[0] = createHistoryCardWithDelete(item, cardW, posterH, false, () -> {
                    int idx = row.indexOfChild(holder[0]);
                    row.removeView(holder[0]);
                    items.remove(item);
                    if (items.isEmpty()) {
                        sectionsContainer.removeView(hdr);
                        sectionsContainer.removeView(hsv);
                        sectionsContainer.removeView(focusInfo);
                    } else {
                        View btnAll = hdr.findViewWithTag("btn_view_all");
                        if (btnAll instanceof TextView) {
                            ((TextView) btnAll).setText("View All (" + items.size() + ") \u203a");
                        }
                        int nextIdx = Math.min(idx, row.getChildCount() - 1);
                        if (nextIdx >= 0) row.getChildAt(nextIdx).requestFocus();
                    }
                });
                card = holder[0];
            } else {
                card = UiHelper.createVodCard(this, item, cardW, posterH, false);
            }
            selectVodCard[pos] = () -> {
                if (activeCard[0] == card) {
                    if (!isPortrait && (allowHeroUpdate[0] || TextUtils.isEmpty(activeHeroTitleKey))) {
                        String bKey = (item.title != null ? item.title.trim() : "") + ":" + (item.year != null ? item.year.trim() : "");
                        String mt = ((item.title != null && item.title.toLowerCase(java.util.Locale.US).contains("season"))
                                || (item.watchSubLabel != null && item.watchSubLabel.startsWith("Ep "))) ? "tv" : "";
                        updateLandscapeHero(item.title, item.year, vodBackdropCache.get(bKey), item.pic, mt, 0);
                    }
                    return;
                }
                boolean playTic = (activeCard[0] != null);
                if (activeCard[0] != null) {
                    activeCard[0].setSelected(false);
                    ViewGroup.LayoutParams oldLp = activeCard[0].getLayoutParams();
                    oldLp.width = cardWpx;
                    activeCard[0].setLayoutParams(oldLp);
                    View oldIv = activeCard[0].findViewById(android.R.id.icon);
                    if (oldIv instanceof ImageView && activeItem[0] != null && !TextUtils.isEmpty(activeItem[0].pic)) {
                        ImageLoader.load((ImageView) oldIv, activeItem[0].pic, cardWpx);
                    }
                }
                activeCard[0] = card;
                activeItem[0] = item;
                card.setSelected(true);
                if (playTic) playScrollTic();
                ViewGroup.LayoutParams lp = card.getLayoutParams();
                lp.width = landWpx;
                card.setLayoutParams(lp);
                loadLandscapeBackdropForVod(item, card, landWpx);
                if (!isPortrait && (allowHeroUpdate[0] || TextUtils.isEmpty(activeHeroTitleKey))) {
                    String bKey = (item.title != null ? item.title.trim() : "") + ":" + (item.year != null ? item.year.trim() : "");
                    String mt = ((item.title != null && item.title.toLowerCase(java.util.Locale.US).contains("season"))
                            || (item.watchSubLabel != null && item.watchSubLabel.startsWith("Ep "))) ? "tv" : "";
                    updateLandscapeHero(item.title, item.year, vodBackdropCache.get(bKey), item.pic, mt, 0);
                }
                StringBuilder mb = new StringBuilder(item.title);
                if (!TextUtils.isEmpty(item.year)) mb.append("  \u2022  ").append(item.year);
                if (!TextUtils.isEmpty(item.score)) mb.append("  \u2022  \u2605 ").append(item.score);
                if (!TextUtils.isEmpty(item.lang)) mb.append("  \u2022  ").append(item.lang);
                tvFocusMeta.setText(mb.toString());
                String desc = !TextUtils.isEmpty(item.watchSubLabel) ? item.watchSubLabel : "";
                if (!TextUtils.isEmpty(desc)) {
                    tvFocusDesc.setText(desc);
                    tvFocusDesc.setVisibility(View.VISIBLE);
                } else {
                    tvFocusDesc.setVisibility(View.GONE);
                }
            };
            final View.OnFocusChangeListener prevL = card.getOnFocusChangeListener();
            card.setOnFocusChangeListener((v, hasFocus) -> {
                if (prevL != null) prevL.onFocusChange(v, hasFocus);
                if (hasFocus) {
                    selectVodCard[pos].run();
                    if (verticalScroll != null) {
                        verticalScroll.post(() -> {
                            View firstRow = findFirstRowHsv();
                            int y = (firstRow == hsv) ? 0 : Math.max(0, focusInfo.getTop() - UiHelper.dp(MainActivity.this, 4));
                            verticalScroll.smoothScrollTo(0, y);
                        });
                    }
                }
            });
            row.addView(card);
            if (pos == 0) selectVodCard[0].run();
            allowHeroUpdate[0] = true;
        }
        if (!items.isEmpty()) {
            row.addView(createViewAllTile(cardW, posterH, items.size(), v -> showAllItemsDialog(title, items, null, isHistory)));
        }
        hsv.addView(row);
        if (!UiHelper.isTv(this)) {
            final int[] lastScrollIdx = new int[]{0};
            final int stepPx = Math.max(1, cardWpx + UiHelper.dp(this, 10));
            final int threshPx = UiHelper.dp(this, 20);
            hsv.getViewTreeObserver().addOnScrollChangedListener(() -> {
                int sx = hsv.getScrollX();
                int targetIdx = (sx <= threshPx) ? 0 : Math.min(selectVodCard.length - 1, 1 + (sx - threshPx) / stepPx);
                if (targetIdx != lastScrollIdx[0] && targetIdx >= 0 && targetIdx < selectVodCard.length) {
                    lastScrollIdx[0] = targetIdx;
                    selectVodCard[targetIdx].run();
                }
            });
        }
        sectionsContainer.addView(hsv);
    }

    private void loadLandscapeBackdropForVod(final FilmApi.VodItem item, final View card, final int landWpx) {
        if (item == null || card == null || TextUtils.isEmpty(item.title)) return;
        final View ivView = card.findViewById(android.R.id.icon);
        if (!(ivView instanceof ImageView)) return;
        String mt = ((item.title != null && item.title.toLowerCase(java.util.Locale.US).contains("season"))
                || (item.watchSubLabel != null && item.watchSubLabel.startsWith("Ep "))) ? "tv" : "";
        loadLandscapeBackdrop(item.title, item.year, mt, card, (ImageView) ivView, landWpx);
    }

    private void loadLandscapeBackdrop(final String title, final String year, final View card, final ImageView iv, final int landWpx) {
        loadLandscapeBackdrop(title, year, "", card, iv, landWpx);
    }

    private void loadLandscapeBackdrop(final String title, final String year, final String mediaType, final View card, final ImageView iv, final int landWpx) {
        if (TextUtils.isEmpty(title) || card == null || iv == null) return;
        View progView = card.findViewById(android.R.id.progress);
        final ProgressBar prog = (progView instanceof ProgressBar) ? (ProgressBar) progView : null;
        final String cacheKey = title.trim() + ":" + (year != null ? year.trim() : "");
        String cached = vodBackdropCache.get(cacheKey);
        if (cached != null) {
            if (!TextUtils.isEmpty(cached) && card.isSelected()) {
                ImageLoader.load(iv, cached, landWpx, prog);
            } else if (prog != null && iv.getDrawable() != null) {
                prog.setVisibility(View.GONE);
            }
            return;
        }
        bg.execute(() -> {
            String found = "";
            try {
                org.json.JSONObject res = BackendApiClient.get().getTitleImages(MainActivity.this, title, year, mediaType, 0);
                org.json.JSONArray arr = res.optJSONArray("images");
                if (arr != null && arr.length() > 0) {
                    found = arr.optString(0, "");
                }
            } catch (Throwable ignored) {}
            vodBackdropCache.put(cacheKey, found);
            final String backdropUrl = found;
            if (!TextUtils.isEmpty(backdropUrl)) {
                runOnUiThread(() -> {
                    if (!isFinishing() && card.isSelected()) {
                        ImageLoader.load(iv, backdropUrl, landWpx, prog);
                    }
                });
            }
        });
    }

    private View createHistoryCardWithDelete(final FilmApi.VodItem item, int cardW, int posterH, boolean showTitleBelow, final Runnable onRemoved) {
        View card = UiHelper.createVodCard(this, item, cardW, posterH, showTitleBelow);
        final boolean[] suppressNextClick = new boolean[]{false};
        card.setOnClickListener(v -> {
            if (suppressNextClick[0]) {
                suppressNextClick[0] = false;
                return;
            }
            android.util.Log.i("NaveenFlix", "History card clicked vodId=" + item.vodId + " isOpeningTitle=" + isOpeningTitle);
            if (isOpeningTitle) return;
            progress.setVisibility(View.VISIBLE);
            Toast.makeText(MainActivity.this, "Syncing latest watch position...", Toast.LENGTH_SHORT).show();
            final WatchHistoryDb.WatchEntry localSaved = WatchHistoryDb.get(MainActivity.this).getLatestForVod(item.vodId);
            CloudSyncManager.get().pullAndMergeAsync(MainActivity.this, updated -> runOnUiThread(() -> {
                if (isFinishing()) return;
                progress.setVisibility(View.GONE);
                WatchHistoryDb.WatchEntry fresh = WatchHistoryDb.get(MainActivity.this).getLatestForVod(item.vodId);
                playDirectFastFromHistory(item.vodId, fresh != null ? fresh : localSaved);
            }));
        });
        card.setLongClickable(true);
        card.setOnLongClickListener(v -> {
            suppressNextClick[0] = true;
            showHistoryItemMenu(item, onRemoved);
            return true;
        });
        final boolean[] longPressFired = new boolean[]{false};
        card.setOnKeyListener((v, keyCode, event) -> {
            if (keyCode == android.view.KeyEvent.KEYCODE_MENU && event.getAction() == android.view.KeyEvent.ACTION_DOWN) {
                showHistoryItemMenu(item, onRemoved);
                return true;
            }
            if (keyCode == android.view.KeyEvent.KEYCODE_DPAD_CENTER || keyCode == android.view.KeyEvent.KEYCODE_ENTER) {
                if (event.getAction() == android.view.KeyEvent.ACTION_DOWN) {
                    if (event.getRepeatCount() == 0) {
                        longPressFired[0] = false;
                    } else if (!longPressFired[0] && (event.getRepeatCount() >= 1 || event.isLongPress())) {
                        longPressFired[0] = true;
                        suppressNextClick[0] = true;
                        showHistoryItemMenu(item, onRemoved);
                        return true;
                    }
                } else if (event.getAction() == android.view.KeyEvent.ACTION_UP && longPressFired[0]) {
                    longPressFired[0] = false;
                    suppressNextClick[0] = false;
                    return true;
                }
            }
            return false;
        });
        return card;
    }

    private void showHistoryItemMenu(final FilmApi.VodItem item, final Runnable onRemoved) {
        final Dialog dlg = new Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        Window w = dlg.getWindow();
        if (w != null) w.setBackgroundDrawableResource(android.R.color.transparent);

        FrameLayout fl = new FrameLayout(this);
        fl.setBackgroundColor(Color.parseColor("#CC06090F"));
        fl.setOnClickListener(v -> dlg.dismiss());

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#0B0C0E"));
        bg.setCornerRadius(UiHelper.dp(this, 14));
        bg.setStroke(UiHelper.dp(this, 1), Color.parseColor("#2E323B"));
        box.setBackground(bg);
        int pad = UiHelper.dp(this, 18);
        box.setPadding(pad, pad, pad, pad);
        box.setOnClickListener(v -> {});

        TextView tvTitle = new TextView(this);
        tvTitle.setText(item.title);
        tvTitle.setTextColor(Color.WHITE);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvTitle.setPadding(0, 0, 0, UiHelper.dp(this, 12));
        box.addView(tvTitle);

        TextView btnResume = UiHelper.createPrimaryPlayButton(this, "Resume Fast");
        PlayerIcons.setStartIcon(btnResume, PlayerIcons.PLAY, 15, Color.WHITE);
        btnResume.setPadding(UiHelper.dp(this, 14), UiHelper.dp(this, 12), UiHelper.dp(this, 14), UiHelper.dp(this, 12));
        LinearLayout.LayoutParams rslp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rslp.setMargins(0, 0, 0, UiHelper.dp(this, 8));
        btnResume.setLayoutParams(rslp);
        btnResume.setOnClickListener(v -> {
            dlg.dismiss();
            WatchHistoryDb.WatchEntry saved = WatchHistoryDb.get(MainActivity.this).getLatestForVod(item.vodId);
            playDirectFastFromHistory(item.vodId, saved);
        });
        box.addView(btnResume);

        TextView btnOpen = UiHelper.createPopupButton(this, "Details & Episodes");
        PlayerIcons.setStartIcon(btnOpen, PlayerIcons.INFO, 15, PlayerIcons.ICON_LIGHT_RED);
        btnOpen.setPadding(UiHelper.dp(this, 14), UiHelper.dp(this, 12), UiHelper.dp(this, 14), UiHelper.dp(this, 12));
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        olp.setMargins(0, 0, 0, UiHelper.dp(this, 8));
        btnOpen.setLayoutParams(olp);
        btnOpen.setOnClickListener(v -> {
            dlg.dismiss();
            Intent i = new Intent(MainActivity.this, DetailActivity.class);
            i.putExtra("vod_id", item.vodId);
            i.putExtra("title", item.title);
            i.putExtra("pic", item.pic);
            i.putExtra("year", item.year);
            i.putExtra("score", item.score);
            i.putExtra("lang", item.lang);
            startActivity(i);
        });
        box.addView(btnOpen);

        TextView btnRemove = UiHelper.createPopupButton(this, "Clear from Watch History");
        PlayerIcons.setStartIcon(btnRemove, PlayerIcons.TRASH, 15, PlayerIcons.ICON_LIGHT_RED);
        btnRemove.setTextColor(Color.parseColor("#FF8A8A"));
        btnRemove.setPadding(UiHelper.dp(this, 14), UiHelper.dp(this, 12), UiHelper.dp(this, 14), UiHelper.dp(this, 12));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.setMargins(0, 0, 0, UiHelper.dp(this, 8));
        btnRemove.setLayoutParams(rlp);
        btnRemove.setOnClickListener(v -> {
            dlg.dismiss();
            WatchHistoryDb.get(MainActivity.this).deleteVodHistory(item.vodId);
            CloudSyncManager.get().markVodDeleted(MainActivity.this, item.vodId);
            Toast.makeText(MainActivity.this, "Removed from Watch History", Toast.LENGTH_SHORT).show();
            if (onRemoved != null) onRemoved.run();
        });
        box.addView(btnRemove);

        TextView btnCancel = UiHelper.createPopupButton(this, "Cancel");
        btnCancel.setPadding(UiHelper.dp(this, 14), UiHelper.dp(this, 10), UiHelper.dp(this, 14), UiHelper.dp(this, 10));
        btnCancel.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        btnCancel.setOnClickListener(v -> dlg.dismiss());
        box.addView(btnCancel);

        int maxW = getResources().getDisplayMetrics().widthPixels - UiHelper.dp(this, 48);
        int dlgW = Math.min(maxW, UiHelper.dp(this, 360));
        fl.addView(box, new FrameLayout.LayoutParams(dlgW, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        dlg.setContentView(fl);
        dlg.show();
        UiHelper.wireTvDialog(dlg, fl, box);
        btnResume.requestFocus();
    }

    private void playDirectFastFromHistory(final int vodId, final WatchHistoryDb.WatchEntry saved) {
        playDirectFastFromHistoryInternal(vodId, saved, false);
    }

    private void playDirectFastFromHistoryInternal(final int vodId, final WatchHistoryDb.WatchEntry saved, boolean alreadyClaimed) {
        if (vodId <= 0) {
            if (alreadyClaimed) isOpeningTitle = false;
            return;
        }
        if (!alreadyClaimed) {
            if (isOpeningTitle) return;
            isOpeningTitle = true;
            openGeneration++;
            heroDebounceHandler.postDelayed(() -> isOpeningTitle = false, 1500L);
        }
        final int gen = openGeneration;
        if (saved == null) {
            Intent i = new Intent(MainActivity.this, DetailActivity.class);
            i.putExtra("vod_id", vodId);
            startActivity(i);
            return;
        }
        Intent i = new Intent(MainActivity.this, PlayerActivity.class);
        i.putExtra("vod_id", vodId);
        i.putExtra("title", saved.title != null ? saved.title : "");
        i.putExtra("pic", saved.pic != null ? saved.pic : "");
        i.putExtra("year", saved.year != null ? saved.year : "");
        i.putExtra("score", saved.score != null ? saved.score : "");
        i.putExtra("lang", saved.lang != null ? saved.lang : "");
        i.putExtra("audio_type", saved.audioType);
        i.putExtra("index", Math.max(0, saved.epIndex));
        if (saved.positionMs > 0) i.putExtra("resume_ms", saved.positionMs);
        startActivity(i);
    }

    private void addTmdbSectionRow(final String title, final List<TmdbTrendingItem> items, final boolean numberedTop10) {
        final LinearLayout hdr = addSectionHeaderWithViewAll(title, items.size(), v -> showAllItemsDialog(title, null, items, false));

        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        hsv.setClipToPadding(false);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        final int cardW = UiHelper.isTv(this) ? 134 : 114;
        final int posterH = UiHelper.isTv(this) ? 190 : 162;
        final int wPx = UiHelper.dp(this, cardW);
        final boolean isPortrait = !UiHelper.isTv(this) && getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT;
        final int landWPx = isPortrait ? Math.round(UiHelper.dp(this, posterH) * 1.65f * 0.48f) : Math.round(UiHelper.dp(this, posterH) * 1.95f);
        int endPad = UiHelper.isTv(this) ? UiHelper.dp(this, 16) : Math.max(UiHelper.dp(this, 16), getResources().getDisplayMetrics().widthPixels - landWPx - UiHelper.dp(this, 36));
        row.setPadding(UiHelper.dp(this, 4), UiHelper.dp(this, 4), endPad, UiHelper.dp(this, 6));

        final LinearLayout focusInfo = new LinearLayout(this);
        focusInfo.setOrientation(LinearLayout.VERTICAL);
        focusInfo.setPadding(UiHelper.dp(this, 6), UiHelper.dp(this, isPortrait ? 4 : 8), UiHelper.dp(this, 16), UiHelper.dp(this, isPortrait ? 4 : 6));
        int infoW = isPortrait ? ViewGroup.LayoutParams.MATCH_PARENT : Math.max(UiHelper.dp(this, 320), Math.round(getResources().getDisplayMetrics().widthPixels * 0.56f));
        focusInfo.setLayoutParams(new LinearLayout.LayoutParams(infoW, ViewGroup.LayoutParams.WRAP_CONTENT));
        final TextView tvFocusMeta = new TextView(this);
        tvFocusMeta.setTextColor(Color.WHITE);
        tvFocusMeta.setShadowLayer(4f, 0f, 1f, Color.parseColor("#CC000000"));
        tvFocusMeta.setTextSize(TypedValue.COMPLEX_UNIT_SP, isPortrait ? 13 : 16);
        tvFocusMeta.setTypeface(Typeface.DEFAULT_BOLD);
        tvFocusMeta.setSingleLine(true);
        tvFocusMeta.setEllipsize(TextUtils.TruncateAt.END);
        focusInfo.addView(tvFocusMeta);

        final TextView tvFocusDesc = new TextView(this);
        tvFocusDesc.setTextColor(Color.parseColor("#C8D0DC"));
        tvFocusDesc.setShadowLayer(4f, 0f, 1f, Color.parseColor("#CC000000"));
        tvFocusDesc.setTextSize(TypedValue.COMPLEX_UNIT_SP, isPortrait ? 12 : 12.5f);
        tvFocusDesc.setMaxLines(2);
        tvFocusDesc.setEllipsize(TextUtils.TruncateAt.END);
        tvFocusDesc.setPadding(0, UiHelper.dp(this, 2), 0, 0);
        focusInfo.addView(tvFocusDesc);
        int hdrIdx = sectionsContainer.indexOfChild(hdr);
        if (hdrIdx >= 0) {
            sectionsContainer.addView(focusInfo, hdrIdx);
        } else {
            sectionsContainer.addView(focusInfo);
        }

        final int rowCount = Math.min(10, items.size());
        final View[] activeCard = new View[1];
        final View[] focusCards = new View[rowCount];
        final View.OnFocusChangeListener[] cardListeners = new View.OnFocusChangeListener[rowCount];
        final boolean[] allowHeroUpdate = new boolean[]{false};
        for (int i = 0; i < rowCount; i++) {
            final int pos = i;
            final TmdbTrendingItem it = items.get(i);
            final int rankNum = i + 1;
            final View card = createTmdbCard(it, cardW, posterH, true, () -> {
                if (!isPortrait && (allowHeroUpdate[0] || TextUtils.isEmpty(activeHeroTitleKey))) {
                    updateLandscapeHero(it.title, it.year, !TextUtils.isEmpty(it.backdrop) ? it.backdrop : it.pic, it.isSeries ? "tv" : "movie", it.tmdbId);
                }
                StringBuilder mb = new StringBuilder();
                mb.append(it.title);
                if (!TextUtils.isEmpty(it.year)) mb.append("  \u2022  ").append(it.year);
                if (!TextUtils.isEmpty(it.score)) mb.append("  \u2022  \u2605 ").append(it.score);
                if (!TextUtils.isEmpty(activeTrendingLangName)) mb.append("  \u2022  ").append(activeTrendingLangName);
                tvFocusMeta.setText(mb.toString());
                if (!TextUtils.isEmpty(it.overview)) {
                    tvFocusDesc.setText(it.overview);
                    tvFocusDesc.setVisibility(View.VISIBLE);
                } else {
                    tvFocusDesc.setVisibility(View.GONE);
                }
            });
            focusCards[i] = card;
            final View.OnFocusChangeListener prevL = card.getOnFocusChangeListener();
            cardListeners[pos] = prevL;
            card.setOnFocusChangeListener((v, hasFocus) -> {
                if (hasFocus) {
                    if (activeCard[0] != v) {
                        if (activeCard[0] != null) {
                            activeCard[0].setSelected(false);
                            int oldPos = row.indexOfChild(activeCard[0]);
                            if (oldPos >= 0 && oldPos < cardListeners.length && cardListeners[oldPos] != null) {
                                cardListeners[oldPos].onFocusChange(activeCard[0], false);
                            }
                            ViewGroup.LayoutParams oldLp = activeCard[0].getLayoutParams();
                            oldLp.width = wPx;
                            activeCard[0].setLayoutParams(oldLp);
                        }
                        activeCard[0] = v;
                        v.setSelected(true);
                        playScrollTic();
                        v.playSoundEffect(android.view.SoundEffectConstants.CLICK);
                        if (prevL != null) prevL.onFocusChange(v, true);
                    } else if (!isPortrait) {
                        updateLandscapeHero(it.title, it.year, !TextUtils.isEmpty(it.backdrop) ? it.backdrop : it.pic, it.isSeries ? "tv" : "movie", it.tmdbId);
                    }
                    if (verticalScroll != null) {
                        verticalScroll.post(() -> {
                            View firstRow = findFirstRowHsv();
                            int y = (firstRow == hsv) ? 0 : Math.max(0, focusInfo.getTop() - UiHelper.dp(MainActivity.this, 4));
                            verticalScroll.smoothScrollTo(0, y);
                        });
                    }
                }
            });
            if (i == 0) {
                activeCard[0] = card;
                card.setSelected(true);
                if (prevL != null) prevL.onFocusChange(card, true);
                ViewGroup.LayoutParams lp = card.getLayoutParams();
                lp.width = landWPx;
                card.setLayoutParams(lp);
            }
            allowHeroUpdate[0] = true;
            if (numberedTop10) {
                LinearLayout rankWrap = new LinearLayout(this);
                rankWrap.setOrientation(LinearLayout.HORIZONTAL);
                rankWrap.setGravity(Gravity.BOTTOM);
                TextView tvNum = new TextView(this);
                tvNum.setText(String.valueOf(rankNum));
                tvNum.setTextColor(Color.parseColor("#99FFFFFF"));
                tvNum.setTextSize(TypedValue.COMPLEX_UNIT_SP, UiHelper.isTv(this) ? 64 : 52);
                tvNum.setTypeface(Typeface.DEFAULT_BOLD);
                tvNum.setPadding(UiHelper.dp(this, 2), 0, 0, UiHelper.dp(this, 2));
                LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                nlp.setMargins(0, 0, UiHelper.dp(this, -6), 0);
                rankWrap.addView(tvNum, nlp);
                rankWrap.addView(card);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rlp.setMargins(0, 0, UiHelper.dp(this, 10), 0);
                rankWrap.setLayoutParams(rlp);
                row.addView(rankWrap);
            } else {
                row.addView(card);
            }
        }
        if (!items.isEmpty()) {
            row.addView(createViewAllTile(cardW, posterH, items.size(), v -> showAllItemsDialog(title, null, items, false)));
        }
        hsv.addView(row);
        if (!UiHelper.isTv(this)) {
            final int[] lastScrollIdx = new int[]{0};
            final int stepPx = Math.max(1, wPx + UiHelper.dp(this, numberedTop10 ? 34 : 6));
            final int threshPx = UiHelper.dp(this, 20);
            hsv.getViewTreeObserver().addOnScrollChangedListener(() -> {
                int sx = hsv.getScrollX();
                int targetIdx = (sx <= threshPx) ? 0 : Math.min(focusCards.length - 1, 1 + (sx - threshPx) / stepPx);
                if (targetIdx != lastScrollIdx[0] && targetIdx >= 0 && targetIdx < focusCards.length) {
                    lastScrollIdx[0] = targetIdx;
                    View target = focusCards[targetIdx];
                    if (target != null && target.getOnFocusChangeListener() != null) {
                        target.getOnFocusChangeListener().onFocusChange(target, true);
                    }
                }
            });
        }
        sectionsContainer.addView(hsv);
    }

    private void showAllItemsDialog(final String title, final List<FilmApi.VodItem> vodItems, final List<TmdbTrendingItem> tmdbItems, final boolean isHistory) {
        final Dialog dlg = new Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        Window w = dlg.getWindow();
        if (w != null) w.setBackgroundDrawableResource(android.R.color.transparent);

        FrameLayout fl = new FrameLayout(this);
        fl.setBackgroundColor(Color.parseColor("#E606090F"));
        fl.setOnClickListener(v -> dlg.dismiss());

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = UiHelper.dp(this, UiHelper.isTv(this) ? 24 : 14);
        box.setPadding(pad, pad, pad, pad);
        box.setOnClickListener(v -> {});

        LinearLayout hdr = new LinearLayout(this);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        hdr.setPadding(0, 0, 0, UiHelper.dp(this, 14));

        TextView tvH = new TextView(this);
        tvH.setText(title);
        tvH.setTextColor(Color.WHITE);
        tvH.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        tvH.setTypeface(Typeface.DEFAULT_BOLD);
        hdr.addView(tvH, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView btnClose = UiHelper.createPillButton(this, "Close");
        PlayerIcons.setStartIcon(btnClose, PlayerIcons.CLOSE, 14, Color.WHITE);
        btnClose.setOnClickListener(v -> dlg.dismiss());
        hdr.addView(btnClose);
        box.addView(hdr);

        ScrollView sv = new ScrollView(this);
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);

        int screenDp = UiHelper.screenWidthDp(this);
        boolean tv = UiHelper.isTv(this);
        int cols = tv ? Math.max(4, screenDp / 165) : Math.max(2, screenDp / 130);
        int cardW = tv ? 136 : 110;
        int posterH = tv ? 192 : 156;
        int total = vodItems != null ? vodItems.size() : (tmdbItems != null ? tmdbItems.size() : 0);

        for (int i = 0; i < total; i += cols) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(0, 0, 0, UiHelper.dp(this, 10));
            for (int c = 0; c < cols && (i + c) < total; c++) {
                View card;
                if (vodItems != null) {
                    final FilmApi.VodItem vi = vodItems.get(i + c);
                    if (isHistory) {
                        card = createHistoryCardWithDelete(vi, cardW, posterH, true, () -> {
                            vodItems.remove(vi);
                            dlg.dismiss();
                            if (lastLoadedRows != null) renderHomeWithHistory(lastLoadedRows);
                            if (!vodItems.isEmpty()) showAllItemsDialog(title, vodItems, null, true);
                        });
                    } else {
                        card = UiHelper.createVodCard(this, vi, cardW, posterH);
                    }
                } else {
                    card = createTmdbCard(tmdbItems.get(i + c), cardW, posterH, false, null);
                }
                row.addView(card);
            }
            grid.addView(row);
        }

        sv.addView(grid);
        box.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        fl.addView(box, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        dlg.setContentView(fl);
        dlg.show();
        UiHelper.wireTvDialog(dlg, fl, box);
    }

    private View createTmdbCard(final TmdbTrendingItem item, int wDp, int hDp, final boolean expandOnFocus, final Runnable onFocusCallback) {
        final int w = UiHelper.dp(this, wDp);
        final int h = UiHelper.dp(this, hDp);
        final boolean isPortrait = !UiHelper.isTv(this) && getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT;
        final int landW = isPortrait ? Math.round(h * 1.65f * 0.48f) : Math.round(h * 1.95f);

        final LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setFocusable(true);
        card.setFocusableInTouchMode(false);
        card.setClickable(true);
        card.setLongClickable(true);
        card.setPadding(UiHelper.dp(this, 5), UiHelper.dp(this, 5), UiHelper.dp(this, 5), UiHelper.dp(this, 6));
        card.setBackgroundResource(R.drawable.focus_card);
        final LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.setMargins(0, 0, UiHelper.dp(this, isPortrait ? 10 : 6), UiHelper.dp(this, 4));
        card.setLayoutParams(clp);

        FrameLayout frame = new FrameLayout(this);
        frame.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, h));
        frame.setBackgroundColor(Color.parseColor("#181014"));

        final ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        iv.setBackgroundColor(Color.parseColor("#1B1418"));
        frame.addView(iv, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        if (!TextUtils.isEmpty(item.pic)) {
            ImageLoader.load(iv, item.pic, w);
        }

        if (!TextUtils.isEmpty(item.score)) {
            TextView badge = UiHelper.createImdbBadge(this, item.score);
            FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
            blp.gravity = Gravity.TOP | Gravity.END;
            blp.setMargins(0, UiHelper.dp(this, 4), UiHelper.dp(this, 4), 0);
            frame.addView(badge, blp);
        }
        final TextView tvLandTitle = new TextView(this);
        tvLandTitle.setText(item.title);
        tvLandTitle.setTextColor(Color.WHITE);
        tvLandTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        tvLandTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvLandTitle.setShadowLayer(8f, 0f, 2f, Color.parseColor("#EE000000"));
        tvLandTitle.setPadding(UiHelper.dp(this, 10), UiHelper.dp(this, 6), UiHelper.dp(this, 10), UiHelper.dp(this, 8));
        tvLandTitle.setSingleLine(true);
        tvLandTitle.setEllipsize(TextUtils.TruncateAt.END);
        tvLandTitle.setVisibility(View.GONE);
        FrameLayout.LayoutParams ltlp = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        ltlp.gravity = Gravity.BOTTOM | Gravity.START;
        frame.addView(tvLandTitle, ltlp);
        card.addView(frame);

        if (!expandOnFocus) {
            final TextView tvTitle = new TextView(this);
            tvTitle.setText(!TextUtils.isEmpty(item.year) ? (item.title + " (" + item.year + ")") : item.title);
            tvTitle.setTextColor(Color.parseColor("#EEF4FF"));
            tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
            tvTitle.setMaxLines(1);
            tvTitle.setEllipsize(TextUtils.TruncateAt.END);
            tvTitle.setPadding(UiHelper.dp(this, 2), UiHelper.dp(this, 4), UiHelper.dp(this, 2), 0);
            card.addView(tvTitle);
        }

        card.setOnFocusChangeListener((v, hasFocus) -> {
            if (expandOnFocus) {
                ViewGroup.LayoutParams lp = card.getLayoutParams();
                lp.width = hasFocus ? landW : w;
                card.setLayoutParams(lp);
                tvLandTitle.setVisibility(hasFocus ? View.VISIBLE : View.GONE);
                String imgUrl = (hasFocus && !TextUtils.isEmpty(item.backdrop)) ? item.backdrop : item.pic;
                if (!TextUtils.isEmpty(imgUrl)) {
                    ImageLoader.load(iv, imgUrl, hasFocus ? landW : w);
                }
                if (hasFocus && TextUtils.isEmpty(item.backdrop)) {
                    loadLandscapeBackdrop(item.title, item.year, item.isSeries ? "tv" : "movie", card, iv, landW);
                }
                if (hasFocus && onFocusCallback != null) onFocusCallback.run();
            } else {
                v.animate().scaleX(hasFocus ? 1.04f : 1.0f).scaleY(hasFocus ? 1.04f : 1.0f).setDuration(110).start();
            }
        });
        card.setOnClickListener(v -> openTmdbTrendingItem(item, false));
        card.setOnLongClickListener(v -> {
            openTmdbTrendingItem(item, true);
            return true;
        });
        return card;
    }

    private void openTmdbTrendingItem(final TmdbTrendingItem item, final boolean forceDetailsPage) {
        if (isOpeningTitle) return;
        isOpeningTitle = true;
        openGeneration++;
        heroDebounceHandler.postDelayed(() -> isOpeningTitle = false, 1500L);
        if (!forceDetailsPage && !TextUtils.isEmpty(item.title)) {
            String target = item.title.replaceAll("[^A-Za-z0-9]", "").toLowerCase(java.util.Locale.US);
            for (WatchHistoryDb.WatchEntry we : WatchHistoryDb.get(this).getRecentHistory(50)) {
                if (we != null && we.vodId > 0 && !TextUtils.isEmpty(we.title)) {
                    String cand = we.title.replaceAll("(?i)\\s*[-:]?\\s*season\\s+\\d+.*$", "")
                            .replaceAll("[^A-Za-z0-9]", "").toLowerCase(java.util.Locale.US);
                    if (cand.equals(target)) {
                        playDirectFastFromHistoryInternal(we.vodId, we, true);
                        return;
                    }
                }
            }
        }
        Intent i = new Intent(MainActivity.this, DetailActivity.class);
        i.putExtra("vod_id", 0);
        i.putExtra("title", item.title);
        i.putExtra("pic", item.pic);
        i.putExtra("backdrop", item.backdrop);
        i.putExtra("year", item.year);
        i.putExtra("score", item.score);
        i.putExtra("overview", item.overview);
        i.putExtra("tmdb_id", item.tmdbId);
        i.putExtra("imdb_id", item.imdbId);
        i.putExtra("is_series", item.isSeries);
        i.putExtra("lang", activeTrendingLangName);
        i.putExtra("auto_play_if_history", !forceDetailsPage);
        if (!TextUtils.isEmpty(activeTrailerKey) && item.title.equalsIgnoreCase(activeTrailerTitle)) {
            i.putExtra("trailer_key", activeTrailerKey);
        }
        startActivity(i);
    }

    private void updateLandscapeHero(final String title, final String year, final String backdropUrl, final String mediaType, final int tmdbId) {
        updateLandscapeHero(title, year, backdropUrl, "", mediaType, tmdbId);
    }

    private void updateLandscapeHero(final String title, final String year, final String backdropUrl, final String fallbackUrl, final String mediaType, final int tmdbId) {
        if (homeHeroWrap == null || TextUtils.isEmpty(title)) return;
        final String key = (title + "|" + (year != null ? year : "")).toLowerCase(java.util.Locale.US);
        if (key.equals(activeHeroTitleKey)) return;
        activeHeroTitleKey = key;
        if (pendingHeroTask != null) heroDebounceHandler.removeCallbacks(pendingHeroTask);
        stopHomeHeroTrailer();
        if (homeHeroBackdrop != null) {
            homeHeroBackdrop.animate().cancel();
            homeHeroBackdrop.setAlpha(1f);
            homeHeroBackdrop.setVisibility(View.VISIBLE);
            String immediateUrl = !TextUtils.isEmpty(backdropUrl) ? backdropUrl : fallbackUrl;
            if (!TextUtils.isEmpty(immediateUrl)) {
                ImageLoader.load(homeHeroBackdrop, immediateUrl, getResources().getDisplayMetrics().widthPixels);
            }
        }
        pendingHeroTask = () -> trailerBg.execute(() -> {
            if (!key.equals(activeHeroTitleKey) || isFinishing()) return;
            try {
                org.json.JSONObject res = BackendApiClient.get().getTitleImages(MainActivity.this, title, year, mediaType, tmdbId);
                if (!key.equals(activeHeroTitleKey) || isFinishing()) return;
                String tKey = res.optString("trailerKey", "");
                if (TextUtils.isEmpty(tKey)) {
                    tKey = BackendApiClient.get().resolveYouTubeTrailerFallback(MainActivity.this, title, year, mediaType, tmdbId);
                }
                if (!key.equals(activeHeroTitleKey) || isFinishing()) return;
                final String finalTKey = tKey;
                android.util.Log.i("NaveenFlix", "HERO title=" + title + " year=" + year + " tKey=" + finalTKey);
                org.json.JSONArray arr = res.optJSONArray("images");
                String firstImg = (arr != null && arr.length() > 0) ? arr.optString(0, "") : "";
                runOnUiThread(() -> {
                    if (!key.equals(activeHeroTitleKey) || isFinishing()) return;
                    if (!TextUtils.isEmpty(firstImg) && homeHeroBackdrop != null && !heroTrailerPlaying) {
                        homeHeroBackdrop.setVisibility(View.VISIBLE);
                        homeHeroBackdrop.setAlpha(1f);
                        ImageLoader.load(homeHeroBackdrop, firstImg, getResources().getDisplayMetrics().widthPixels);
                    }
                    if (!TextUtils.isEmpty(finalTKey)) {
                        activeTrailerKey = finalTKey;
                        activeTrailerTitle = title;
                        if (leftNavScroll == null || leftNavScroll.getVisibility() != View.VISIBLE) {
                            startHomeHeroTrailer(finalTKey);
                        }
                    }
                });
            } catch (Throwable ignored) {}
        });
        heroDebounceHandler.postDelayed(pendingHeroTask, 550L);
    }

    public final class HeroJsBridge {
        @android.webkit.JavascriptInterface
        public void onTrailerPlaying(final String key) {
            markHeroTrailerPlaying(key);
        }

        @android.webkit.JavascriptInterface
        public void onDebug(final String msg) {
            android.util.Log.i("NaveenFlix", "HERO_JS " + msg);
        }
    }

    private void markHeroTrailerPlaying(final String key) {
        runOnUiThread(() -> {
            if (isFinishing() || homeHeroTrailer == null) return;
            if (!TextUtils.isEmpty(key) && !key.equals(activeTrailerKey)) return;
            if (leftNavScroll != null && leftNavScroll.getVisibility() == View.VISIBLE) return;
            if (heroTrailerPlaying) return;
            android.util.Log.i("NaveenFlix", "HERO_YT_PLAYING key=" + key);
            heroTrailerPlaying = true;
            homeHeroTrailer.setVisibility(View.VISIBLE);
            homeHeroTrailer.animate().alpha(1f).setDuration(220L).start();
            if (homeHeroBackdrop != null) {
                homeHeroBackdrop.animate().alpha(0f).setDuration(220L).withEndAction(() -> {
                    if (heroTrailerPlaying && homeHeroBackdrop != null) {
                        homeHeroBackdrop.setVisibility(View.GONE);
                    }
                }).start();
            }
        });
    }

    private void startHomeHeroTrailer(String youtubeKey) {
        if (homeHeroWrap == null || TextUtils.isEmpty(youtubeKey) || isFinishing()) return;
        try {
            heroTrailerPlaying = false;
            if (homeHeroTrailer == null) {
                homeHeroTrailer = new android.webkit.WebView(this);
                homeHeroTrailer.setBackgroundColor(Color.BLACK);
                homeHeroTrailer.setFocusable(false);
                homeHeroTrailer.setFocusableInTouchMode(false);
                homeHeroTrailer.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
                homeHeroTrailer.setOnTouchListener((v, e) -> true);
                android.webkit.WebSettings ws = homeHeroTrailer.getSettings();
                ws.setJavaScriptEnabled(true);
                ws.setDomStorageEnabled(true);
                ws.setMediaPlaybackRequiresUserGesture(false);
                ws.setLoadWithOverviewMode(true);
                ws.setUseWideViewPort(true);
                ws.setSupportZoom(false);
                ws.setBuiltInZoomControls(false);
                ws.setCacheMode(android.webkit.WebSettings.LOAD_DEFAULT);
                homeHeroTrailer.addJavascriptInterface(new HeroJsBridge(), "AndroidHero");
                homeHeroTrailer.setWebChromeClient(new android.webkit.WebChromeClient() {
                    @Override
                    public boolean onConsoleMessage(android.webkit.ConsoleMessage cm) {
                        String msg = cm.message() != null ? cm.message() : "";
                        if (msg.startsWith("HJS_PLAYING:")) {
                            markHeroTrailerPlaying(msg.substring("HJS_PLAYING:".length()).trim());
                        } else if (msg.startsWith("HJS_ERR_")) {
                            android.util.Log.w("NaveenFlix", "HERO_CONSOLE " + msg);
                        }
                        return true;
                    }
                });
                homeHeroTrailer.setWebViewClient(new android.webkit.WebViewClient() {
                    @Override
                    public void onReceivedError(android.webkit.WebView view, int errorCode, String description, String failingUrl) {
                        android.util.Log.w("NaveenFlix", "HERO_WEBERR code=" + errorCode + " desc=" + description);
                        stopHomeHeroTrailer();
                    }
                });
                homeHeroWrap.addView(homeHeroTrailer, 0, new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            }
            // Keep backdrop fully visible above the WebView until YouTube reports PLAYING (no black flash, no white YT spinner)
            if (homeHeroBackdrop != null) {
                homeHeroBackdrop.animate().cancel();
                homeHeroBackdrop.setAlpha(1f);
                homeHeroBackdrop.setVisibility(View.VISIBLE);
            }
            homeHeroTrailer.animate().cancel();
            homeHeroTrailer.setAlpha(0.01f);
            homeHeroTrailer.setVisibility(View.VISIBLE);
            homeHeroTrailer.onResume();
            String safeKey = youtubeKey.replaceAll("[^A-Za-z0-9_-]", "");
            String html = "<!DOCTYPE html><html><body style='margin:0;padding:0;background:#000;overflow:hidden;'>"
                    + "<div id='player' style='position:fixed;top:50%;left:50%;width:100vw;height:56.25vw;"
                    + "min-width:177.78vh;min-height:100vh;transform:translate(-50%,-50%);border:0;pointer-events:none;'></div>"
                    + "<script src='https://www.youtube.com/iframe_api'></script>"
                    + "<script>"
                    + "var sent=false;var p=null;"
                    + "function notify(){if(!sent){sent=true;console.log('HJS_PLAYING:" + safeKey + "');try{AndroidHero.onTrailerPlaying('" + safeKey + "');}catch(e){}}}"
                    + "function onYouTubeIframeAPIReady(){"
                    + "console.log('HJS_API_READY');"
                    + "p=new YT.Player('player',{"
                    + "host:'https://www.youtube-nocookie.com',"
                    + "videoId:'" + safeKey + "',"
                    + "playerVars:{autoplay:1,mute:" + (homeHeroMuted ? 1 : 0) + ",controls:0,loop:1,playlist:'" + safeKey + "',playsinline:1,rel:0,modestbranding:1,origin:'https://www.youtube-nocookie.com'},"
                    + "events:{"
                    + "onReady:function(e){console.log('HJS_READY');try{e.target.playVideo();}catch(err){}},"
                    + "onStateChange:function(e){console.log('HJS_STATE_'+e.data);if(e.data===1){setTimeout(notify,80);}},"
                    + "onError:function(e){console.log('HJS_ERR_'+e.data);}"
                    + "}"
                    + "});"
                    + "window._ytPlayer=p;"
                    + "setInterval(function(){try{if(!sent&&p&&p.getPlayerState&&p.getPlayerState()===1){notify();}}catch(e){}},300);"
                    + "}"
                    + "</script>"
                    + "</body></html>";
            homeHeroTrailer.loadDataWithBaseURL("https://www.youtube-nocookie.com", html, "text/html", "utf-8", null);
            homeHeroPaused = false;
            if (btnHomeHeroPlayPause != null) {
                PlayerIcons.setIconOnly(btnHomeHeroPlayPause, PlayerIcons.PAUSE, 20, Color.WHITE);
            }
            if (btnHomeHeroMute != null) {
                PlayerIcons.setIconOnly(btnHomeHeroMute, homeHeroMuted ? PlayerIcons.MUTE : PlayerIcons.AUDIO, 20, Color.WHITE);
            }
            if (homeHeroControls != null) {
                homeHeroControls.setVisibility(View.VISIBLE);
                homeHeroControls.bringToFront();
            }
        } catch (Throwable ignored) {}
    }

    private void toggleHomeHeroPlayPause() {
        if (homeHeroTrailer == null) return;
        homeHeroPaused = !homeHeroPaused;
        try {
            String cmd = homeHeroPaused ? "pauseVideo" : "playVideo";
            String js = "(function(){var f=document.querySelector('iframe');"
                    + "if(f&&f.contentWindow){f.contentWindow.postMessage(JSON.stringify({event:'command',func:'" + cmd + "',args:[]}),'*');}})();";
            homeHeroTrailer.evaluateJavascript(js, null);
        } catch (Throwable ignored) {}
        if (btnHomeHeroPlayPause != null) {
            PlayerIcons.setIconOnly(btnHomeHeroPlayPause, homeHeroPaused ? PlayerIcons.PLAY : PlayerIcons.PAUSE, 20, Color.WHITE);
        }
    }

    private void setHomeHeroTrailerMuted(boolean muted) {
        homeHeroMuted = muted;
        if (btnHomeHeroMute != null) {
            PlayerIcons.setIconOnly(btnHomeHeroMute, muted ? PlayerIcons.MUTE : PlayerIcons.AUDIO, 20, Color.WHITE);
        }
        if (homeHeroTrailer == null) return;
        try {
            String cmd = muted ? "mute" : "unMute";
            String volCmd = muted ? "setVolume\",\"args\":[0]" : "setVolume\",\"args\":[100]";
            String js = "(function(){var f=document.querySelector('iframe');"
                    + "if(f&&f.contentWindow){"
                    + "f.contentWindow.postMessage(JSON.stringify({event:'command',func:'" + cmd + "',args:[]}),'*');"
                    + "f.contentWindow.postMessage('{\"event\":\"command\",\"func\":\"" + volCmd + "}', '*');"
                    + "}})();";
            homeHeroTrailer.evaluateJavascript(js, null);
        } catch (Throwable ignored) {}
    }

    private void stopHomeHeroTrailer() {
        heroTrailerPlaying = false;
        if (homeHeroTrailer != null) {
            try {
                homeHeroTrailer.animate().cancel();
                homeHeroTrailer.setAlpha(0f);
                homeHeroTrailer.onPause();
                homeHeroTrailer.setVisibility(View.INVISIBLE);
                homeHeroTrailer.loadUrl("about:blank");
            } catch (Throwable ignored) {}
        }
        if (homeHeroBackdrop != null) {
            homeHeroBackdrop.animate().cancel();
            homeHeroBackdrop.setAlpha(1f);
            homeHeroBackdrop.setVisibility(View.VISIBLE);
        }
        if (homeHeroControls != null) {
            homeHeroControls.setVisibility(View.GONE);
        }
        homeHeroPaused = false;
    }

    private static String normalizeTitle(String s) {
        return s == null ? "" : s.toLowerCase(java.util.Locale.US).replaceAll("[^a-z0-9]", "");
    }

    private void openTmdbTorrentFallback(final TmdbTrendingItem item) {
        int epNum = item.isSeries ? 1 : 0;
        int seasonNum = item.isSeries ? 1 : 0;
        TorrentPickerDialog dlg = new TorrentPickerDialog(
                this,
                item.title,
                item.year,
                item.isSeries,
                seasonNum,
                epNum,
                0,
                (torr, streamUrl) -> {
                    Intent i = new Intent(MainActivity.this, PlayerActivity.class);
                    ArrayList<String> urls = new ArrayList<String>();
                    urls.add(streamUrl);
                    ArrayList<String> titles = new ArrayList<String>();
                    titles.add(item.title);
                    i.putStringArrayListExtra("urls", urls);
                    i.putStringArrayListExtra("titles", titles);
                    i.putExtra("index", 0);
                    i.putExtra("vod_id", Math.abs(("tmdb_" + item.tmdbId).hashCode()));
                    i.putExtra("vod_title", item.title);
                    i.putExtra("vod_pic", item.pic);
                    i.putExtra("vod_year", item.year);
                    i.putExtra("vod_lang", "Tamil");
                    i.putExtra("is_torrent", true);
                    i.putExtra("torrent_item", torr);
                    startActivity(i);
                }
        );
        if (!TextUtils.isEmpty(item.imdbId)) {
            dlg.setImdbId(item.imdbId);
        }
        dlg.show();
    }

    private void loadTamilMvTab(final boolean forceRefresh) {
        currentChannelId = TAMILMV_TAB_ID;
        final int seq = ++loadSeq;
        for (TextView tv : tabViews) {
            Integer id = (Integer) tv.getTag();
            tv.setSelected(id != null && id.intValue() == TAMILMV_TAB_ID);
        }
        progress.setVisibility(View.VISIBLE);
        statusLabel.setText("Loading configured release index...");
        clearHero();
        sectionsContainer.removeAllViews();
        bg.execute(() -> {
            try {
                final List<TamilMvApi.ReleaseItem> items = TamilMvApi.fetchLatestReleases(MainActivity.this, forceRefresh);
                runOnUiThread(() -> {
                    if (seq != loadSeq) return;
                    progress.setVisibility(View.GONE);
                    if (items.isEmpty()) {
                        statusLabel.setText("No releases found on " + TamilMvApi.getBaseUrl(MainActivity.this));
                    } else {
                        statusLabel.setText("P2P Releases (" + items.size() + " indexed) \u2022 Click to stream 4K* / HD torrents");
                    }
                    renderTamilMvReleases(items);
                });
            } catch (final Throwable t) {
                Log.e("NaveenFlix", "Release index load failed", t);
                runOnUiThread(() -> {
                    if (seq != loadSeq) return;
                    progress.setVisibility(View.GONE);
                    statusLabel.setText("Indexer error: " + (t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName()));
                });
            }
        });
    }

    private void renderTamilMvReleases(List<TamilMvApi.ReleaseItem> items) {
        ImageLoader.clearPending(sectionsContainer);
        sectionsContainer.removeAllViews();
        verticalScroll.scrollTo(0, 0);

        List<TamilMvApi.ReleaseItem> movies = new ArrayList<TamilMvApi.ReleaseItem>();
        List<TamilMvApi.ReleaseItem> series = new ArrayList<TamilMvApi.ReleaseItem>();
        for (TamilMvApi.ReleaseItem it : items) {
            if (it.isSeries) series.add(it);
            else movies.add(it);
        }

        if (!movies.isEmpty()) {
            addTamilMvSectionRow("Latest Movies & 4K* Releases", movies);
        }
        if (!series.isEmpty()) {
            addTamilMvSectionRow("Web Series & Episodes", series);
        }
    }

    private void addTamilMvSectionRow(String heading, List<TamilMvApi.ReleaseItem> items) {
        final boolean isPortrait = !UiHelper.isTv(this) && getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT;
        int chunkSize = 10;
        for (int start = 0; start < items.size(); start += chunkSize) {
            int end = Math.min(items.size(), start + chunkSize);
            final LinearLayout focusInfo = new LinearLayout(this);
            focusInfo.setOrientation(LinearLayout.VERTICAL);
            focusInfo.setPadding(UiHelper.dp(this, 6), UiHelper.dp(this, isPortrait ? 4 : 8), UiHelper.dp(this, 16), UiHelper.dp(this, isPortrait ? 4 : 6));
            final TextView tvFocusMeta = new TextView(this);
            tvFocusMeta.setTextColor(Color.WHITE);
            tvFocusMeta.setShadowLayer(4f, 0f, 1f, Color.parseColor("#CC000000"));
            tvFocusMeta.setTextSize(TypedValue.COMPLEX_UNIT_SP, isPortrait ? 13 : 16);
            tvFocusMeta.setTypeface(Typeface.DEFAULT_BOLD);
            tvFocusMeta.setSingleLine(true);
            tvFocusMeta.setEllipsize(TextUtils.TruncateAt.END);
            focusInfo.addView(tvFocusMeta);
            sectionsContainer.addView(focusInfo);

            TextView header = new TextView(this);
            header.setText(start == 0 ? heading : (heading + " (More)"));
            header.setTextColor(Color.parseColor("#FFFFFF"));
            header.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
            header.setTypeface(Typeface.DEFAULT_BOLD);
            header.setPadding(0, UiHelper.dp(this, 4), 0, UiHelper.dp(this, 6));
            sectionsContainer.addView(header);

            final HorizontalScrollView hsv = new HorizontalScrollView(this);
            hsv.setHorizontalScrollBarEnabled(false);
            hsv.setClipToPadding(false);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(UiHelper.dp(this, 4), UiHelper.dp(this, 4), UiHelper.dp(this, 16), UiHelper.dp(this, 6));
            int cardW = UiHelper.isTv(this) ? 148 : 124;
            int posterH = UiHelper.isTv(this) ? 200 : 170;
            for (int i = start; i < end; i++) {
                final TamilMvApi.ReleaseItem rel = items.get(i);
                View card = createTamilMvCard(rel, cardW, posterH);
                final View.OnFocusChangeListener prev = card.getOnFocusChangeListener();
                card.setOnFocusChangeListener((v, hasFocus) -> {
                    if (prev != null) prev.onFocusChange(v, hasFocus);
                    if (hasFocus) {
                        String label = rel.title != null ? rel.title : "";
                        if (!TextUtils.isEmpty(rel.qualityBadge)) label += "  \u2022  " + rel.qualityBadge;
                        tvFocusMeta.setText(label);
                        if (verticalScroll != null) {
                            verticalScroll.post(() -> {
                                View firstRow = findFirstRowHsv();
                                int y = (firstRow == hsv) ? 0 : Math.max(0, focusInfo.getTop() - UiHelper.dp(MainActivity.this, 4));
                                verticalScroll.smoothScrollTo(0, y);
                            });
                        }
                    }
                });
                if (i == start) {
                    String label = rel.title != null ? rel.title : "";
                    if (!TextUtils.isEmpty(rel.qualityBadge)) label += "  \u2022  " + rel.qualityBadge;
                    tvFocusMeta.setText(label);
                }
                row.addView(card);
            }
            hsv.addView(row);
            sectionsContainer.addView(hsv);
        }
    }

    private View createTamilMvCard(final TamilMvApi.ReleaseItem item, int wDp, int hDp) {
        int w = UiHelper.dp(this, wDp);
        int h = UiHelper.dp(this, hDp);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setFocusable(true);
        card.setFocusableInTouchMode(false);
        card.setClickable(true);
        card.setPadding(UiHelper.dp(this, 5), UiHelper.dp(this, 5), UiHelper.dp(this, 5), UiHelper.dp(this, 6));
        card.setBackgroundResource(R.drawable.focus_card);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.setMargins(0, 0, UiHelper.dp(this, 10), UiHelper.dp(this, 4));
        card.setLayoutParams(clp);

        FrameLayout frame = new FrameLayout(this);
        frame.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, h));
        frame.setBackgroundColor(Color.parseColor("#181014"));

        final ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        iv.setBackgroundColor(Color.parseColor("#1B1418"));
        frame.addView(iv, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        if (!TextUtils.isEmpty(item.posterUrl)) {
            ImageLoader.load(iv, item.posterUrl, w);
        } else {
            bg.execute(() -> {
                final String pUrl = TamilMvApi.lookupCinemetaPoster(item);
                if (!TextUtils.isEmpty(pUrl)) {
                    item.posterUrl = pUrl;
                    runOnUiThread(() -> ImageLoader.load(iv, pUrl, w));
                }
            });
        }

        if (!TextUtils.isEmpty(item.qualityBadge)) {
            TextView badge = new TextView(this);
            badge.setText(item.qualityBadge);
            badge.setTextColor(Color.WHITE);
            badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
            badge.setTypeface(Typeface.DEFAULT_BOLD);
            GradientDrawable bgd = new GradientDrawable();
            bgd.setColor(Color.parseColor(item.has4k ? "#CC991B1B" : "#CC1E293B"));
            bgd.setCornerRadius(UiHelper.dp(this, 5));
            badge.setBackground(bgd);
            badge.setPadding(UiHelper.dp(this, 5), UiHelper.dp(this, 2), UiHelper.dp(this, 5), UiHelper.dp(this, 2));
            FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
            blp.gravity = Gravity.TOP | Gravity.END;
            blp.setMargins(0, UiHelper.dp(this, 5), UiHelper.dp(this, 5), 0);
            frame.addView(badge, blp);
        }

        card.addView(frame);

        TextView tvTitle = new TextView(this);
        tvTitle.setText(item.title);
        tvTitle.setTextColor(Color.parseColor("#EEF4FF"));
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvTitle.setMaxLines(2);
        tvTitle.setMinLines(2);
        tvTitle.setEllipsize(TextUtils.TruncateAt.END);
        tvTitle.setPadding(UiHelper.dp(this, 2), UiHelper.dp(this, 5), UiHelper.dp(this, 2), 0);
        card.addView(tvTitle);

        card.setOnFocusChangeListener((v, hasFocus) ->
                v.animate().scaleX(hasFocus ? 1.04f : 1.0f).scaleY(hasFocus ? 1.04f : 1.0f).setDuration(110).start());
        card.setOnClickListener(v -> showTamilMvStreamsDialog(item));
        return card;
    }

    private void showTamilMvStreamsDialog(final TamilMvApi.ReleaseItem item) {
        final Dialog dlg = new Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        Window w = dlg.getWindow();
        if (w != null) w.setBackgroundDrawableResource(android.R.color.transparent);

        final FrameLayout fl = new FrameLayout(this);
        fl.setBackgroundColor(Color.parseColor("#CC06090F"));
        fl.setOnClickListener(v -> dlg.dismiss());

        final LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(UiHelper.dp(this, 22), UiHelper.dp(this, 18), UiHelper.dp(this, 22), UiHelper.dp(this, 18));
        GradientDrawable bgd = new GradientDrawable();
        bgd.setColor(Color.parseColor("#0B0C0E"));
        bgd.setCornerRadius(UiHelper.dp(this, 14));
        bgd.setStroke(UiHelper.dp(this, 1), Color.parseColor("#2E323B"));
        box.setBackground(bgd);
        box.setOnClickListener(v -> {});

        LinearLayout hdr = new LinearLayout(this);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        hdr.setPadding(0, 0, 0, UiHelper.dp(this, 12));

        TextView tvH = new TextView(this);
        tvH.setText(item.title);
        PlayerIcons.setStartIcon(tvH, PlayerIcons.FILM, 18, PlayerIcons.ICON_LIGHT_RED);
        tvH.setTextColor(Color.WHITE);
        tvH.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        tvH.setTypeface(Typeface.DEFAULT_BOLD);
        hdr.addView(tvH, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView btnClose = UiHelper.createPillButton(this, "");
        PlayerIcons.setIconOnly(btnClose, PlayerIcons.CLOSE, 16, Color.WHITE);
        btnClose.setOnClickListener(v -> dlg.dismiss());
        hdr.addView(btnClose);
        box.addView(hdr);

        final TextView tvSub = new TextView(this);
        tvSub.setText("Fetching magnet links via Google DNS...");
        tvSub.setTextColor(Color.parseColor("#94A3B8"));
        tvSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tvSub.setPadding(0, 0, 0, UiHelper.dp(this, 12));
        box.addView(tvSub);

        ScrollView sv = new ScrollView(this);
        final LinearLayout listCol = new LinearLayout(this);
        listCol.setOrientation(LinearLayout.VERTICAL);
        sv.addView(listCol);
        box.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        int maxW = getResources().getDisplayMetrics().widthPixels - UiHelper.dp(this, 32);
        int dlgW = Math.min(maxW, UiHelper.dp(this, 560));
        int maxH = (int) (getResources().getDisplayMetrics().heightPixels * 0.78f);
        fl.addView(box, new FrameLayout.LayoutParams(dlgW, maxH, Gravity.CENTER));
        dlg.setContentView(fl);
        dlg.show();
        UiHelper.wireTvDialog(dlg, fl, box);

        bg.execute(() -> {
            try {
                final TamilMvApi.ThreadResult res = TamilMvApi.fetchThreadTorrents(item.threadUrl);
                if (!TextUtils.isEmpty(res.posterUrl) && TextUtils.isEmpty(item.posterUrl)) {
                    item.posterUrl = res.posterUrl;
                }
                runOnUiThread(() -> {
                    if (!dlg.isShowing()) return;
                    listCol.removeAllViews();
                    if (res.torrents.isEmpty()) {
                        tvSub.setText("No magnet links found in this thread.");
                        return;
                    }
                    tvSub.setText("Found " + res.torrents.size() + " torrent(s) \u2022 Click to stream via TorrServer (4K* / HD)");
                    for (final TorrentStreamItem torr : res.torrents) {
                        String qLabel = "4K".equalsIgnoreCase(torr.quality) ? "4K*" : torr.quality;
                        String meta = qLabel
                                + (!TextUtils.isEmpty(torr.sizeFormatted) ? (" \u2022 " + torr.sizeFormatted) : "")
                                + (!TextUtils.isEmpty(torr.codec) ? (" \u2022 " + torr.codec) : "")
                                + (!TextUtils.isEmpty(torr.audioLanguages) ? (" \u2022 " + torr.audioLanguages) : "");
                        addMenuItem(listCol, PlayerIcons.MAGNET, meta, torr.releaseName, v -> {
                            dlg.dismiss();
                            launchTamilMvTorrent(item, torr);
                        });
                    }
                    UiHelper.wireTvDialog(dlg, fl, box);
                });
            } catch (final Throwable t) {
                runOnUiThread(() -> {
                    if (dlg.isShowing()) {
                        tvSub.setText("Failed to load thread: " + t.getMessage());
                    }
                });
            }
        });
    }

    private void launchTamilMvTorrent(final TamilMvApi.ReleaseItem item, final TorrentStreamItem torr) {
        Toast.makeText(this, "Starting TorrServer: " + item.title, Toast.LENGTH_SHORT).show();
        TorrServerManager.get().ensureEngineReady(this, new TorrServerManager.EngineCallback() {
            @Override
            public void onProgress(String status, int percent) {}

            @Override
            public void onReady(String baseUrl) {
                TorrServerManager.get().resolveTorrentFile(torr, 0, 0, "", new TorrServerManager.FileResolveListener() {
                    @Override
                    public void onResolved(int fileId, String filename, final String streamUrl) {
                        openTamilMvPlayer(item, torr, streamUrl);
                    }

                    @Override
                    public void onTimeoutOrError(String fallbackStreamUrl) {
                        if (!TextUtils.isEmpty(fallbackStreamUrl)) {
                            openTamilMvPlayer(item, torr, fallbackStreamUrl);
                        } else {
                            runOnUiThread(() -> Toast.makeText(MainActivity.this, "Could not resolve torrent stream", Toast.LENGTH_LONG).show());
                        }
                    }
                });
            }

            @Override
            public void onError(String message) {
                runOnUiThread(() -> Toast.makeText(MainActivity.this, "TorrServer error: " + message, Toast.LENGTH_LONG).show());
            }
        });
    }

    private void openTamilMvPlayer(final TamilMvApi.ReleaseItem item, final TorrentStreamItem torr, final String streamUrl) {
        runOnUiThread(() -> {
            Intent i = new Intent(MainActivity.this, PlayerActivity.class);
            ArrayList<String> urls = new ArrayList<String>();
            urls.add(streamUrl);
            ArrayList<String> titles = new ArrayList<String>();
            titles.add(item.title);
            i.putStringArrayListExtra("urls", urls);
            i.putStringArrayListExtra("titles", titles);
            i.putExtra("index", 0);
            i.putExtra("vod_id", Math.abs(("tmv_" + item.topicId).hashCode()));
            i.putExtra("vod_title", item.title);
            i.putExtra("vod_pic", item.posterUrl);
            i.putExtra("vod_year", item.year);
            i.putExtra("vod_lang", torr.audioLanguages);
            i.putExtra("is_torrent", true);
            i.putExtra("torrent_item", torr);
            startActivity(i);
        });
    }

    private void renderSections(List<FilmApi.SectionRow> rows) {
        ImageLoader.clearPending(sectionsContainer);
        sectionsContainer.removeAllViews();
        verticalScroll.scrollTo(0, 0);
        for (FilmApi.SectionRow sec : rows) {
            addVodSectionRow(sec.title, sec.items);
        }
        if (leftNavScroll == null || leftNavScroll.getVisibility() != View.VISIBLE) {
            focusFirstTile();
        }
    }

    private void showProfileMenu() {
        final Dialog dlg = new Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        Window w = dlg.getWindow();
        if (w != null) w.setBackgroundDrawableResource(android.R.color.transparent);

        FrameLayout fl = new FrameLayout(this);
        fl.setBackgroundColor(Color.parseColor("#CC06090F"));
        fl.setOnClickListener(v -> dlg.dismiss());
        fl.setFocusable(false);
        fl.setFocusableInTouchMode(false);
        fl.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);

        int maxW = getResources().getDisplayMetrics().widthPixels - UiHelper.dp(this, 32);
        int dlgW = Math.min(maxW, UiHelper.dp(this, 460));

        ScrollView sv = new ScrollView(this);
        sv.setFocusable(false);
        sv.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(UiHelper.dp(this, 24), UiHelper.dp(this, 22), UiHelper.dp(this, 24), UiHelper.dp(this, 22));

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#0B0C0E"));
        bg.setCornerRadius(UiHelper.dp(this, 16));
        bg.setStroke(UiHelper.dp(this, 1), Color.parseColor("#2E323B"));
        box.setBackground(bg);
        box.setOnClickListener(v -> {}); // prevent dismiss on card click
        box.setFocusable(false);
        box.setFocusableInTouchMode(false);
        box.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);

        // Header with Avatar
        LinearLayout hRow = new LinearLayout(this);
        hRow.setOrientation(LinearLayout.HORIZONTAL);
        hRow.setGravity(Gravity.CENTER_VERTICAL);
        hRow.setPadding(0, 0, 0, UiHelper.dp(this, 16));

        ImageView avatar = new ImageView(this);
        avatar.setImageDrawable(PlayerIcons.create(this, PlayerIcons.PROFILE, 44, Color.WHITE));
        int avSize = UiHelper.dp(this, 44);
        LinearLayout.LayoutParams avlp = new LinearLayout.LayoutParams(avSize, avSize);
        avlp.setMargins(0, 0, UiHelper.dp(this, 14), 0);
        hRow.addView(avatar, avlp);

        LinearLayout hText = new LinearLayout(this);
        hText.setOrientation(LinearLayout.VERTICAL);
        BackendApiClient.AuthUser curUser = BackendApiClient.get().getCurrentUser(this);
        TextView tvTitle = new TextView(this);
        tvTitle.setText(!TextUtils.isEmpty(curUser.name) ? curUser.name : "NaveenFlix Account");
        tvTitle.setTextColor(Color.WHITE);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        hText.addView(tvTitle);

        TextView tvSub = new TextView(this);
        String ver = AppConfigManager.getCurrentVersionName(this);
        tvSub.setText((!TextUtils.isEmpty(curUser.email) ? (curUser.email + " \u2022 ") : "") + "v" + ver);
        tvSub.setTextColor(Color.parseColor("#8E9EB5"));
        tvSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        hText.addView(tvSub);

        hRow.addView(hText, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView btnClose = new TextView(this);
        btnClose.setText("");
        PlayerIcons.setIconOnly(btnClose, PlayerIcons.CLOSE, 16, Color.WHITE);
        btnClose.setTextColor(Color.parseColor("#94A3B8"));
        btnClose.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        btnClose.setPadding(UiHelper.dp(this, 8), UiHelper.dp(this, 8), UiHelper.dp(this, 8), UiHelper.dp(this, 8));
        btnClose.setOnClickListener(v -> dlg.dismiss());
        hRow.addView(btnClose);

        box.addView(hRow);

        // Separator
        View sep = new View(this);
        sep.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0x00FFFFFF, 0x44FFFFFF, 0x00FFFFFF}));
        LinearLayout.LayoutParams seplp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, UiHelper.dp(this, 1));
        seplp.setMargins(0, 0, 0, UiHelper.dp(this, 12));
        box.addView(sep, seplp);

        // Menu items
        final View firstMenuItem = addMenuItem(box, PlayerIcons.DOWNLOAD, "Downloads & Offline Media", "Watch saved movies/episodes, view download speeds & ETA", v -> {
            dlg.dismiss();
            startActivity(new Intent(this, DownloadsActivity.class));
        });

        String curLangCode = BackendApiClient.get().getPreferredLanguage(this);
        addMenuItem(box, PlayerIcons.GLOBE, "Preferred Content Language", "Current: " + langDisplayName(curLangCode), v -> {
            dlg.dismiss();
            showPreferredLanguageDialog();
        });

        File currentDir = DownloadConfig.getDownloadDir(this);
        addMenuItem(box, PlayerIcons.FOLDER, "Download Storage Location", currentDir.getAbsolutePath(), v -> {
            dlg.dismiss();
            Intent intent = new Intent(this, DownloadsActivity.class);
            intent.putExtra("open_folder_picker", true);
            startActivity(intent);
        });

        addMenuItem(box, PlayerIcons.SEARCH, "Search & Discovery", "Find any movie, series, anime, or 4K* torrent", v -> {
            dlg.dismiss();
            startActivity(new Intent(this, SearchActivity.class));
        });

        addMenuItem(box, PlayerIcons.MIC, "Voice Search", "Speak title for hands-free discovery", v -> {
            dlg.dismiss();
            Intent intent = new Intent(this, SearchActivity.class);
            intent.putExtra("auto_voice", true);
            startActivity(intent);
        });

        addMenuItem(box, PlayerIcons.MAGNET, "Torrent Engine & Cache", "TorrServer chunk cache status & cleanup", v -> {
            dlg.dismiss();
            showTorrentEngineStatusDialog();
        });

        boolean isTv = UiHelper.isTv(this);
        boolean defaultBg = !isTv;
        final boolean bgPlay = getSharedPreferences("naveenflix_prefs", MODE_PRIVATE).getBoolean("bg_playback_enabled",
                getSharedPreferences("naveenflix_prefs", MODE_PRIVATE).getBoolean("bg_play_enabled", defaultBg));
        addMenuItem(box, PlayerIcons.AUDIO, "Background Audio Playback", bgPlay ? "Enabled (audio plays when minimized/locked)" : "Disabled", v -> {
            boolean next = !bgPlay;
            getSharedPreferences("naveenflix_prefs", MODE_PRIVATE).edit()
                    .putBoolean("bg_playback_enabled", next)
                    .putBoolean("bg_play_enabled", next)
                    .apply();
            CloudSyncManager.get().markSettingsDirty(this);
            CloudSyncManager.get().pushIfDirtyAsync(this, true);
            Toast.makeText(this, "Background Audio: " + (next ? "Enabled" : "Disabled"), Toast.LENGTH_SHORT).show();
            dlg.dismiss();
            showProfileMenu();
        });

        addMenuItem(box, PlayerIcons.REFRESH, "Refresh Catalog & Channels", "Clear cached playlists and reload all channels", v -> {
            dlg.dismiss();
            channelCache.clear();
            if (tabViews.isEmpty()) {
                bootstrap();
            } else if (currentChannelId == TAMILMV_TAB_ID) {
                loadTamilMvTab(true);
            } else if (currentChannelId == SPORTS_TAB_ID) {
                loadSportsTab();
            } else {
                loadChannel(currentChannelId);
            }
            Toast.makeText(this, "Refreshing catalog...", Toast.LENGTH_SHORT).show();
        });

        addMenuItem(box, PlayerIcons.INFO, "App Controls & Info", "TV Remote shortcuts, mobile gestures & tips", v -> {
            dlg.dismiss();
            showAppInfoDialog();
        });

        addMenuItem(box, PlayerIcons.REFRESH, "Sync Watch History Now", "Push & pull Continue Watching across devices", v -> {
            dlg.dismiss();
            Toast.makeText(this, "Syncing with cloud...", Toast.LENGTH_SHORT).show();
            CloudSyncManager.get().pullAndMergeAsync(this, updated -> runOnUiThread(() -> {
                if (currentChannelId == homeChannelId) {
                    renderHomeWithHistory(lastLoadedRows);
                }
                Toast.makeText(MainActivity.this, "Cloud sync complete", Toast.LENGTH_SHORT).show();
            }));
        });

        addMenuItem(box, PlayerIcons.UPDATE, "Check for App Updates", "Current version: v" + AppConfigManager.getCurrentVersionName(this), v -> {
            dlg.dismiss();
            Toast.makeText(this, "Checking for updates...", Toast.LENGTH_SHORT).show();
            AppConfigManager.get().refreshAsync(this, true, (cfg, fromNet) -> runOnUiThread(() -> {
                if (AppConfigManager.isUpdateAvailable(MainActivity.this, cfg)) {
                    AppConfigManager.showUpdateDialog(MainActivity.this, cfg);
                } else {
                    Toast.makeText(MainActivity.this, "You are on the latest version (v" + AppConfigManager.getCurrentVersionName(MainActivity.this) + ")", Toast.LENGTH_SHORT).show();
                }
            }));
        });

        addMenuItem(box, PlayerIcons.SIGNOUT, "Sign Out (This Device)", "Sign out of Google account on this device", v -> {
            dlg.dismiss();
            MainActivity.this.bg.execute(() -> {
                BackendApiClient.get().logout(MainActivity.this, false);
                runOnUiThread(() -> {
                    startActivity(new Intent(MainActivity.this, AuthActivity.class));
                    finish();
                });
            });
        });

        addMenuItem(box, PlayerIcons.LOCK, "Sign Out All Devices", "Revoke sessions on all signed-in TVs & Phones", v -> {
            dlg.dismiss();
            MainActivity.this.bg.execute(() -> {
                BackendApiClient.get().logout(MainActivity.this, true);
                runOnUiThread(() -> {
                    startActivity(new Intent(MainActivity.this, AuthActivity.class));
                    finish();
                });
            });
        });

        FrameLayout.LayoutParams boxLp = new FrameLayout.LayoutParams(dlgW, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        boxLp.setMargins(UiHelper.dp(this, 16), UiHelper.dp(this, 24), UiHelper.dp(this, 16), UiHelper.dp(this, 24));
        sv.addView(box);
        fl.addView(sv, boxLp);
        dlg.setContentView(fl);
        dlg.show();
        if (firstMenuItem != null) {
            firstMenuItem.post(() -> firstMenuItem.requestFocus());
        }
    }

    private View addMenuItem(LinearLayout parent, String icon, String title, String subtitle, View.OnClickListener onClick) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setFocusable(true);
        row.setFocusableInTouchMode(false);
        row.setClickable(true);
        row.setPadding(UiHelper.dp(this, 12), UiHelper.dp(this, 10), UiHelper.dp(this, 12), UiHelper.dp(this, 10));

        GradientDrawable normalBg = new GradientDrawable();
        normalBg.setColor(Color.parseColor("#0A0B0D"));
        normalBg.setCornerRadius(UiHelper.dp(this, 10));

        GradientDrawable focusedBg = new GradientDrawable();
        focusedBg.setColor(Color.parseColor("#1AFFFFFF"));
        focusedBg.setCornerRadius(UiHelper.dp(this, 10));
        focusedBg.setStroke(UiHelper.dp(this, 1), Color.WHITE);

        StateListDrawable sld = new StateListDrawable();
        sld.addState(new int[]{android.R.attr.state_focused}, focusedBg);
        sld.addState(new int[]{android.R.attr.state_pressed}, focusedBg);
        sld.addState(new int[]{}, normalBg);
        row.setBackground(sld);

        ImageView ivIcon = PlayerIcons.createIconView(this, icon, 20, PlayerIcons.ICON_LIGHT_RED);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(UiHelper.dp(this, 34), UiHelper.dp(this, 34));
        ilp.setMargins(0, 0, UiHelper.dp(this, 12), 0);
        row.addView(ivIcon, ilp);

        LinearLayout textCol = new LinearLayout(this);
        textCol.setOrientation(LinearLayout.VERTICAL);

        TextView tvTitle = new TextView(this);
        tvTitle.setText(title);
        tvTitle.setTextColor(Color.WHITE);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        textCol.addView(tvTitle);

        TextView tvSub = new TextView(this);
        tvSub.setText(subtitle);
        tvSub.setTextColor(Color.parseColor("#8E9EB5"));
        tvSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tvSub.setSingleLine(true);
        tvSub.setEllipsize(TextUtils.TruncateAt.END);
        textCol.addView(tvSub);

        row.addView(textCol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView tvArrow = new TextView(this);
        tvArrow.setText("\u203A");
        tvArrow.setTextColor(Color.parseColor("#64748B"));
        tvArrow.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        row.addView(tvArrow);

        row.setOnClickListener(onClick);

        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.setMargins(0, 0, 0, UiHelper.dp(this, 2));
        parent.addView(row, rlp);

        View divider = new View(this);
        GradientDrawable divGd = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0x00FFFFFF, 0x44FFFFFF, 0x00FFFFFF});
        divider.setBackground(divGd);
        LinearLayout.LayoutParams dvp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, UiHelper.dp(this, 1));
        dvp.setMargins(UiHelper.dp(this, 8), 0, UiHelper.dp(this, 8), UiHelper.dp(this, 4));
        parent.addView(divider, dvp);
        return row;
    }

    private android.media.AudioTrack ticTrack;
    private void initScrollTic() {
        try {
            int sr = 22050;
            int n = (int) (sr * 0.008); // 8ms crisp wooden tic
            short[] buf = new short[n];
            for (int i = 0; i < n; i++) {
                double env = Math.exp(-i / (n * 0.25));
                buf[i] = (short) (Math.sin(2.0 * Math.PI * 1950.0 * i / sr) * env * 6500);
            }
            ticTrack = new android.media.AudioTrack(
                    android.media.AudioManager.STREAM_MUSIC, sr,
                    android.media.AudioFormat.CHANNEL_OUT_MONO,
                    android.media.AudioFormat.ENCODING_PCM_16BIT,
                    buf.length * 2, android.media.AudioTrack.MODE_STATIC);
            ticTrack.write(buf, 0, buf.length);
        } catch (Throwable ignored) {}
    }

    private void playScrollTic() {
        try {
            if (ticTrack == null) initScrollTic();
            if (ticTrack != null && ticTrack.getState() == android.media.AudioTrack.STATE_INITIALIZED) {
                ticTrack.stop();
                ticTrack.reloadStaticData();
                ticTrack.play();
            }
        } catch (Throwable ignored) {}
    }

    private void showTorrentEngineStatusDialog() {
        final Dialog dlg = new Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        Window w = dlg.getWindow();
        if (w != null) w.setBackgroundDrawableResource(android.R.color.transparent);

        FrameLayout fl = new FrameLayout(this);
        fl.setBackgroundColor(Color.parseColor("#CC06090F"));
        fl.setOnClickListener(v -> dlg.dismiss());

        int maxW = getResources().getDisplayMetrics().widthPixels - UiHelper.dp(this, 32);
        int dlgW = Math.min(maxW, UiHelper.dp(this, 440));

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(UiHelper.dp(this, 24), UiHelper.dp(this, 20), UiHelper.dp(this, 24), UiHelper.dp(this, 20));

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#0B0C0E"));
        bg.setCornerRadius(UiHelper.dp(this, 14));
        bg.setStroke(UiHelper.dp(this, 1), Color.parseColor("#2E323B"));
        box.setBackground(bg);
        box.setOnClickListener(v -> {});

        TextView tvH = new TextView(this);
        tvH.setText("Torrent Engine Status");
        PlayerIcons.setStartIcon(tvH, PlayerIcons.MAGNET, 18, PlayerIcons.ICON_LIGHT_RED);
        tvH.setTextColor(Color.WHITE);
        tvH.setTextSize(17f);
        tvH.setTypeface(Typeface.DEFAULT_BOLD);
        tvH.setPadding(0, 0, 0, UiHelper.dp(this, 12));
        box.addView(tvH);

        final int currentLimitGb = getSharedPreferences("naveenflix_prefs", MODE_PRIVATE).getInt("torr_cache_limit_gb", 2);
        File cDir = new File(getExternalFilesDir(null), "torr_cache");

        TextView tvInfo = new TextView(this);
        tvInfo.setTextColor(Color.parseColor("#CBD5E1"));
        tvInfo.setTextSize(13f);
        tvInfo.setLineSpacing(UiHelper.dp(this, 4), 1f);
        tvInfo.setText(
                "• Engine: Embedded TorrServer MatriX\n" +
                "• Endpoint: http://127.0.0.1:8090\n" +
                "• Cache Mode: Chunked Disk Cache (Fast Sequential)\n" +
                "• Cache Path: " + cDir.getAbsolutePath() + "\n" +
                "• Disk Cache Limit: " + currentLimitGb + " GB (Rotates oldest chunks)"
        );
        box.addView(tvInfo);

        TextView tvLimitHead = new TextView(this);
        tvLimitHead.setText("Set Disk Cache Limit:");
        tvLimitHead.setTextColor(Color.WHITE);
        tvLimitHead.setTextSize(13f);
        tvLimitHead.setTypeface(Typeface.DEFAULT_BOLD);
        tvLimitHead.setPadding(0, UiHelper.dp(this, 12), 0, UiHelper.dp(this, 6));
        box.addView(tvLimitHead);

        LinearLayout limitRow = new LinearLayout(this);
        limitRow.setOrientation(LinearLayout.HORIZONTAL);
        int[] limits = new int[]{1, 2, 5, 10};
        for (final int lim : limits) {
            final boolean selected = (lim == currentLimitGb);
            TextView bLim = UiHelper.createPillButton(this, lim + " GB");
            if (selected) {
                GradientDrawable sbg = new GradientDrawable();
                sbg.setColor(Color.parseColor("#E50914"));
                sbg.setCornerRadius(UiHelper.dp(this, 14));
                bLim.setBackground(sbg);
                bLim.setTextColor(Color.WHITE);
            }
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            llp.setMargins(UiHelper.dp(this, 2), 0, UiHelper.dp(this, 2), 0);
            bLim.setLayoutParams(llp);
            bLim.setOnClickListener(v -> {
                getSharedPreferences("naveenflix_prefs", MODE_PRIVATE).edit().putInt("torr_cache_limit_gb", lim).apply();
                TorrServerManager.get().configureOptimalTorrSettings(this);
                CloudSyncManager.get().markSettingsDirty(this);
                CloudSyncManager.get().pushIfDirtyAsync(this, true);
                Toast.makeText(this, "Torrent Cache Limit set to " + lim + " GB", Toast.LENGTH_SHORT).show();
                dlg.dismiss();
                showTorrentEngineStatusDialog();
            });
            limitRow.addView(bLim);
        }
        box.addView(limitRow);

        LinearLayout bRow = new LinearLayout(this);
        bRow.setOrientation(LinearLayout.HORIZONTAL);
        bRow.setPadding(0, UiHelper.dp(this, 16), 0, 0);

        TextView btnClear = UiHelper.createPillButton(this, "Clear Cache");
        PlayerIcons.setStartIcon(btnClear, PlayerIcons.TRASH, 15, PlayerIcons.ICON_LIGHT_RED);
        btnClear.setOnClickListener(v -> {
            TorrServerManager.get().clearDiskCache(this);
            Toast.makeText(this, "Torrent disk cache cleared", Toast.LENGTH_SHORT).show();
            dlg.dismiss();
        });
        bRow.addView(btnClear);

        View spacer = new View(this);
        bRow.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        TextView btnOk = UiHelper.createPillButton(this, "Close");
        btnOk.setFocusable(true);
        btnOk.setOnClickListener(v -> dlg.dismiss());
        bRow.addView(btnOk);

        box.addView(bRow);

        FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(dlgW, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        fl.addView(box, flp);
        dlg.setContentView(fl);
        dlg.show();
        UiHelper.wireTvDialog(dlg, fl, box);
        btnOk.requestFocus();
    }

    private static String langDisplayName(String code) {
        if ("en".equalsIgnoreCase(code)) return "English";
        if ("hi".equalsIgnoreCase(code)) return "Hindi";
        if ("te".equalsIgnoreCase(code)) return "Telugu";
        if ("ml".equalsIgnoreCase(code)) return "Malayalam";
        if ("kn".equalsIgnoreCase(code)) return "Kannada";
        return "Tamil";
    }

    private void showPreferredLanguageDialog() {
        final String[][] langs = {
                {"ta", "Tamil (Default)"},
                {"en", "English"},
                {"hi", "Hindi"},
                {"te", "Telugu"},
                {"ml", "Malayalam"},
                {"kn", "Kannada"}
        };
        final String current = BackendApiClient.get().getPreferredLanguage(this);

        final Dialog dlg = new Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        Window w = dlg.getWindow();
        if (w != null) w.setBackgroundDrawableResource(android.R.color.transparent);

        FrameLayout fl = new FrameLayout(this);
        fl.setBackgroundColor(Color.parseColor("#CC06090F"));
        fl.setOnClickListener(v -> dlg.dismiss());

        int maxW = getResources().getDisplayMetrics().widthPixels - UiHelper.dp(this, 32);
        int dlgW = Math.min(maxW, UiHelper.dp(this, 380));

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(UiHelper.dp(this, 22), UiHelper.dp(this, 20), UiHelper.dp(this, 22), UiHelper.dp(this, 20));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#0B0C0E"));
        bg.setCornerRadius(UiHelper.dp(this, 14));
        bg.setStroke(UiHelper.dp(this, 1), Color.parseColor("#2E323B"));
        box.setBackground(bg);
        box.setOnClickListener(v -> {});

        TextView tvH = new TextView(this);
        tvH.setText("Preferred Content Language");
        PlayerIcons.setStartIcon(tvH, PlayerIcons.GLOBE, 18, PlayerIcons.ICON_LIGHT_RED);
        tvH.setTextColor(Color.WHITE);
        tvH.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        tvH.setTypeface(Typeface.DEFAULT_BOLD);
        tvH.setPadding(0, 0, 0, UiHelper.dp(this, 12));
        box.addView(tvH);

        for (final String[] entry : langs) {
            final String code = entry[0];
            final String label = entry[1];
            boolean sel = code.equalsIgnoreCase(current);
            TextView row = UiHelper.createPillButton(this, (sel ? "✓  " : "    ") + label);
            row.setBackground(UiHelper.createSelectableRowBg(this, sel));
            row.setPadding(UiHelper.dp(this, 14), UiHelper.dp(this, 12), UiHelper.dp(this, 14), UiHelper.dp(this, 12));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, 0, 0, UiHelper.dp(this, 8));
            row.setLayoutParams(lp);
            row.setOnClickListener(v -> {
                dlg.dismiss();
                Toast.makeText(MainActivity.this, "Updating language to " + langDisplayName(code) + "...", Toast.LENGTH_SHORT).show();
                MainActivity.this.bg.execute(() -> {
                    try {
                        BackendApiClient.get().setPreferredLanguage(MainActivity.this, code);
                        tmdbTamilMovies = null;
                        tmdbTamilSeries = null;
                        tmdbTvShows = null;
                        runOnUiThread(() -> {
                            Toast.makeText(MainActivity.this, "Language set to " + langDisplayName(code), Toast.LENGTH_SHORT).show();
                            loadChannel(homeChannelId);
                        });
                    } catch (final Throwable t) {
                        runOnUiThread(() -> Toast.makeText(MainActivity.this, "Failed: " + t.getMessage(), Toast.LENGTH_LONG).show());
                    }
                });
            });
            box.addView(row);
        }

        fl.addView(box, new FrameLayout.LayoutParams(dlgW, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        dlg.setContentView(fl);
        dlg.show();
        UiHelper.wireTvDialog(dlg, fl, box);
    }

    private void showAppInfoDialog() {
        final Dialog dlg = new Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        Window w = dlg.getWindow();
        if (w != null) w.setBackgroundDrawableResource(android.R.color.transparent);

        FrameLayout fl = new FrameLayout(this);
        fl.setBackgroundColor(Color.parseColor("#CC06090F"));
        fl.setOnClickListener(v -> dlg.dismiss());

        int maxW = getResources().getDisplayMetrics().widthPixels - UiHelper.dp(this, 32);
        int dlgW = Math.min(maxW, UiHelper.dp(this, 440));

        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(UiHelper.dp(this, 24), UiHelper.dp(this, 20), UiHelper.dp(this, 24), UiHelper.dp(this, 20));

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#0B0C0E"));
        bg.setCornerRadius(UiHelper.dp(this, 14));
        bg.setStroke(UiHelper.dp(this, 1), Color.parseColor("#2E323B"));
        box.setBackground(bg);
        box.setOnClickListener(v -> {});

        TextView tvH = new TextView(this);
        tvH.setText("NaveenFlix Quick Guide");
        PlayerIcons.setStartIcon(tvH, PlayerIcons.INFO, 18, PlayerIcons.ICON_LIGHT_RED);
        tvH.setTextColor(Color.WHITE);
        tvH.setTextSize(17f);
        tvH.setTypeface(Typeface.DEFAULT_BOLD);
        tvH.setPadding(0, 0, 0, UiHelper.dp(this, 12));
        box.addView(tvH);

        TextView tvInfo = new TextView(this);
        tvInfo.setTextColor(Color.parseColor("#CBD5E1"));
        tvInfo.setTextSize(13f);
        tvInfo.setLineSpacing(UiHelper.dp(this, 4), 1f);
        tvInfo.setText(
                "TV Remote Controls:\n" +
                "\u2022 OK / Center: Play / Pause & Show Controls\n" +
                "\u2022 Left / Right: Jump \u00B110 Seconds\n" +
                "\u2022 Up / Down: Toggle Episodes & Quality list\n" +
                "\u2022 Long-Press OK: Open Torrent / 4K* Stream Picker\n\n" +
                "Mobile Touch Gestures:\n" +
                "\u2022 Single Tap: Show player UI & controls\n" +
                "\u2022 Double-Tap Left/Right: Seek 10s backward/forward\n" +
                "\u2022 Zoom Button: Toggle Fit Screen / Stretch"
        );
        box.addView(tvInfo);

        TextView btnOk = UiHelper.createPillButton(this, "Got it");
        btnOk.setFocusable(true);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.gravity = Gravity.END;
        blp.setMargins(0, UiHelper.dp(this, 16), 0, 0);
        btnOk.setLayoutParams(blp);
        btnOk.setOnClickListener(v -> dlg.dismiss());
        box.addView(btnOk);

        FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(dlgW, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        flp.setMargins(UiHelper.dp(this, 16), UiHelper.dp(this, 20), UiHelper.dp(this, 16), UiHelper.dp(this, 20));
        sv.addView(box);
        fl.addView(sv, flp);
        dlg.setContentView(fl);
        dlg.show();
        UiHelper.wireTvDialog(dlg, fl, box);
        btnOk.requestFocus();
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_SEARCH) {
            startActivity(new Intent(this, SearchActivity.class));
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }
}
