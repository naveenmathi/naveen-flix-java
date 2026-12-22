package com.custom.naveenflix;

import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * TV Remote & Touch-optimized Torrent Stream Selector Dialog.
 * Shows stream quality, size, seeds, provider, HDR, audio languages, and real-time buffer feasibility.
 */
public class TorrentPickerDialog extends Dialog {
    private final String contentTitle;
    private final String year;
    private final boolean isSeries;
    private final int season;
    private final int episode;
    private final int durationMinutes;
    private final OnStreamSelectedListener listener;
    private String preResolvedImdbId = "";
    private String epTitle = "";

    private LinearLayout streamsContainer;
    private ProgressBar loadingBar;
    private TextView tvStatus, tvSpeed;
    private List<TorrentStreamItem> allStreams = new ArrayList<>();
    private String activeFilter = "ALL";
    private double currentSpeedMbps = 25.0;
    private boolean streamOrDownloadStarted = false;

    public interface OnStreamSelectedListener {
        void onStreamSelected(TorrentStreamItem item, String streamUrl);
    }

    public TorrentPickerDialog(Context context, String title, String year, boolean isSeries, int season, int episode, int durationMinutes, String epTitle, OnStreamSelectedListener listener) {
        super(context, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        this.contentTitle = title;
        this.year = year;
        this.isSeries = isSeries;
        this.season = season;
        this.episode = episode;
        this.durationMinutes = durationMinutes;
        this.epTitle = epTitle != null ? epTitle : "";
        this.listener = listener;
    }

    public TorrentPickerDialog(Context context, String title, String year, boolean isSeries, int season, int episode, int durationMinutes, OnStreamSelectedListener listener) {
        this(context, title, year, isSeries, season, episode, durationMinutes, "", listener);
    }

    public void setImdbId(String imdbId) {
        this.preResolvedImdbId = imdbId != null ? imdbId.trim() : "";
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Window w = getWindow();
        if (w != null) {
            w.setBackgroundDrawableResource(android.R.color.transparent);
            w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
        }

        boolean isTv = UiHelper.isTv(getContext());

        FrameLayout root = new FrameLayout(getContext());
        root.setBackgroundColor(Color.parseColor("#CC000000"));

        LinearLayout dialogBox = new LinearLayout(getContext());
        dialogBox.setOrientation(LinearLayout.VERTICAL);
        int padH = isTv ? UiHelper.dp(getContext(), 24) : UiHelper.dp(getContext(), 14);
        int padV = isTv ? UiHelper.dp(getContext(), 20) : UiHelper.dp(getContext(), 14);
        dialogBox.setPadding(padH, padV, padH, padV);

        GradientDrawable boxBg = new GradientDrawable();
        boxBg.setColor(Color.parseColor("#0B0C0E"));
        boxBg.setCornerRadius(UiHelper.dp(getContext(), 14));
        boxBg.setStroke(UiHelper.dp(getContext(), 1), Color.parseColor("#2E323B"));
        dialogBox.setBackground(boxBg);

        // Header Row
        LinearLayout headerRow = new LinearLayout(getContext());
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout titleCol = new LinearLayout(getContext());
        titleCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tclp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        titleCol.setLayoutParams(tclp);

        TextView tvHeading = new TextView(getContext());
        String hText;
        if (isSeries && season >= 0 && episode > 0) {
            String titleSuffix = !TextUtils.isEmpty(epTitle) ? (" - " + epTitle) : "";
            String sPrefix = season == 0 ? ("Special E" + episode) : ("S" + season + ":E" + episode);
            hText = contentTitle + " • " + sPrefix + titleSuffix;
        } else {
            hText = contentTitle + (!TextUtils.isEmpty(year) ? (" (" + year + ")") : "");
        }
        tvHeading.setText(hText);
        tvHeading.setTextColor(Color.WHITE);
        tvHeading.setTextSize(isTv ? 19f : 16f);
        tvHeading.setTypeface(Typeface.DEFAULT_BOLD);
        tvHeading.setEllipsize(TextUtils.TruncateAt.END);
        tvHeading.setMaxLines(2);
        titleCol.addView(tvHeading);

        tvSpeed = new TextView(getContext());
        tvSpeed.setText("P2P Streams • Measuring connection speed...");
        PlayerIcons.setStartIcon(tvSpeed, PlayerIcons.MAGNET, 13, PlayerIcons.ICON_LIGHT_RED);
        tvSpeed.setTextColor(Color.parseColor("#8E9EB5"));
        tvSpeed.setTextSize(isTv ? 12f : 11f);
        tvSpeed.setPadding(0, UiHelper.dp(getContext(), 3), 0, 0);
        titleCol.addView(tvSpeed);

        headerRow.addView(titleCol);

        TextView btnClose = UiHelper.createPillButton(getContext(), "Close");
        PlayerIcons.setStartIcon(btnClose, PlayerIcons.CLOSE, 14, Color.WHITE);
        if (!isTv) {
            btnClose.setPadding(UiHelper.dp(getContext(), 12), UiHelper.dp(getContext(), 6), UiHelper.dp(getContext(), 12), UiHelper.dp(getContext(), 6));
            btnClose.setTextSize(13f);
        }
        btnClose.setOnClickListener(v -> dismiss());
        headerRow.addView(btnClose);

        dialogBox.addView(headerRow);

        // Filter Chips Row
        HorizontalScrollView filterScroll = new HorizontalScrollView(getContext());
        filterScroll.setHorizontalScrollBarEnabled(false);
        filterScroll.setPadding(0, UiHelper.dp(getContext(), 10), 0, UiHelper.dp(getContext(), 10));

        LinearLayout filterRow = new LinearLayout(getContext());
        filterRow.setOrientation(LinearLayout.HORIZONTAL);

        String[] filters = {"ALL", "4K UHD", "1080p FHD", "720p HD", "High Seeds"};
        for (String f : filters) {
            TextView chip = createFilterChip(f);
            filterRow.addView(chip);
        }
        filterScroll.addView(filterRow);
        dialogBox.addView(filterScroll);

        // Content Area (Loading + ScrollView)
        FrameLayout contentArea = new FrameLayout(getContext());
        LinearLayout.LayoutParams calp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        contentArea.setLayoutParams(calp);

        loadingBar = new ProgressBar(getContext());
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(UiHelper.dp(getContext(), 48), UiHelper.dp(getContext(), 48), Gravity.CENTER);
        contentArea.addView(loadingBar, lp);

        tvStatus = new TextView(getContext());
        tvStatus.setText("Querying configured stream aggregator...");
        tvStatus.setTextColor(Color.parseColor("#B0C0D4"));
        tvStatus.setTextSize(14f);
        FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        slp.topMargin = UiHelper.dp(getContext(), 50);
        contentArea.addView(tvStatus, slp);

        ScrollView listScroll = new ScrollView(getContext());
        listScroll.setVerticalScrollBarEnabled(true);

        streamsContainer = new LinearLayout(getContext());
        streamsContainer.setOrientation(LinearLayout.VERTICAL);
        streamsContainer.setPadding(0, 0, 0, UiHelper.dp(getContext(), 16));
        listScroll.addView(streamsContainer);

        contentArea.addView(listScroll, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        dialogBox.addView(contentArea);

        FrameLayout.LayoutParams dblp;
        if (isTv) {
            dblp = new FrameLayout.LayoutParams(UiHelper.dp(getContext(), 780), UiHelper.dp(getContext(), 520), Gravity.CENTER);
        } else {
            dblp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            int mH = UiHelper.dp(getContext(), 10);
            int mV = UiHelper.dp(getContext(), 20);
            dblp.setMargins(mH, mV, mH, mV);
        }
        root.addView(dialogBox, dblp);

        setCanceledOnTouchOutside(true);
        root.setOnClickListener(v -> dismiss());
        dialogBox.setOnClickListener(v -> {});

        setContentView(root);
        UiHelper.wireTvDialog(this, root, dialogBox);

        loadBandwidthAndStreams();
    }

    private TextView createFilterChip(final String filterName) {
        final TextView tv = new TextView(getContext());
        tv.setText(filterName);
        tv.setTextSize(13f);
        tv.setPadding(UiHelper.dp(getContext(), 14), UiHelper.dp(getContext(), 6), UiHelper.dp(getContext(), 14), UiHelper.dp(getContext(), 6));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, UiHelper.dp(getContext(), 8), 0);
        tv.setLayoutParams(lp);

        updateChipState(tv, filterName.equals(activeFilter));

        tv.setFocusable(true);
        tv.setClickable(true);
        tv.setOnClickListener(v -> {
            activeFilter = filterName;
            updateFilterChips((ViewGroup) tv.getParent());
            renderStreamsList();
        });

        tv.setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus) {
                GradientDrawable gd = new GradientDrawable();
                gd.setColor(Color.parseColor("#E50914"));
                gd.setCornerRadius(UiHelper.dp(getContext(), 16));
                tv.setBackground(gd);
                tv.setTextColor(Color.WHITE);
            } else {
                updateChipState(tv, filterName.equals(activeFilter));
            }
        });

        return tv;
    }

    private void updateChipState(TextView tv, boolean selected) {
        GradientDrawable gd = new GradientDrawable();
        if (selected) {
            gd.setColor(Color.parseColor("#E50914"));
            tv.setTextColor(Color.WHITE);
        } else {
            gd.setColor(Color.parseColor("#1C2638"));
            gd.setStroke(UiHelper.dp(getContext(), 1), Color.parseColor("#32435C"));
            tv.setTextColor(Color.parseColor("#C2D2E8"));
        }
        gd.setCornerRadius(UiHelper.dp(getContext(), 16));
        tv.setBackground(gd);
    }

    private void updateFilterChips(ViewGroup parent) {
        if (parent == null) return;
        for (int i = 0; i < parent.getChildCount(); i++) {
            View child = parent.getChildAt(i);
            if (child instanceof TextView) {
                TextView tv = (TextView) child;
                updateChipState(tv, tv.getText().toString().equals(activeFilter));
            }
        }
    }

    private void loadBandwidthAndStreams() {
        // 1. Pre-flight bandwidth speed measurement
        TorrentioApi.measureSpeedMbps(new TorrentioApi.Callback<Double>() {
            @Override
            public void onSuccess(Double mbps) {
                currentSpeedMbps = mbps;
                if (tvSpeed != null) {
                    tvSpeed.setText(String.format("Measured Bandwidth: %.1f Mbps  •  Buffering prediction active", currentSpeedMbps));
                    PlayerIcons.setStartIcon(tvSpeed, PlayerIcons.SPEED, 13, PlayerIcons.ICON_LIGHT_RED);
                }
                renderStreamsList(); // refresh health calculations
            }

            @Override
            public void onError(Exception error) {
                if (tvSpeed != null) {
                    tvSpeed.setText("Network Speed: Estimated 25 Mbps");
                    PlayerIcons.setStartIcon(tvSpeed, PlayerIcons.SPEED, 13, PlayerIcons.ICON_LIGHT_RED);
                }
            }
        });

        // 2. Use pre-resolved TMDB IMDb ID if available, otherwise resolve via metadata provider
        if (!TextUtils.isEmpty(preResolvedImdbId)) {
            if (tvStatus != null) tvStatus.setText("Using IMDb ID (" + preResolvedImdbId + "). Fetching streams...");
            fetchP2pStreams(preResolvedImdbId);
        } else {
            TorrentioApi.resolveImdbId(contentTitle, year, isSeries, new TorrentioApi.Callback<String>() {
                @Override
                public void onSuccess(String imdbId) {
                    if (tvStatus != null) tvStatus.setText("Found IMDb ID (" + imdbId + "). Fetching available streams...");
                    fetchP2pStreams(imdbId);
                }

                @Override
                public void onError(Exception error) {
                    showError("IMDb ID Resolution Failed: " + error.getMessage());
                }
            });
        }
    }

    private void fetchP2pStreams(String imdbId) {
        TorrentioApi.fetchStreams(imdbId, season, episode, isSeries, new TorrentioApi.Callback<List<TorrentStreamItem>>() {
            @Override
            public void onSuccess(List<TorrentStreamItem> streams) {
                loadingBar.setVisibility(View.GONE);
                tvStatus.setVisibility(View.GONE);
                allStreams = streams != null ? streams : new ArrayList<>();
                if (allStreams.isEmpty()) {
                    showError("No torrent streams found for this title.");
                } else {
                    renderStreamsList();
                }
            }

            @Override
            public void onError(Exception error) {
                showError("Stream Aggregator Query Failed: " + error.getMessage());
            }
        });
    }

    private void showError(String msg) {
        loadingBar.setVisibility(View.GONE);
        if (tvStatus != null) {
            tvStatus.setVisibility(View.VISIBLE);
            tvStatus.setText(msg);
            PlayerIcons.setStartIcon(tvStatus, PlayerIcons.INFO, 15, PlayerIcons.ICON_LIGHT_RED);
            tvStatus.setTextColor(Color.parseColor("#FF6B6B"));
        }
    }

    private void renderStreamsList() {
        if (streamsContainer == null) return;
        streamsContainer.removeAllViews();

        List<TorrentStreamItem> filtered = new ArrayList<>();
        for (TorrentStreamItem s : allStreams) {
            if ("ALL".equals(activeFilter)) {
                filtered.add(s);
            } else if ("4K UHD".equals(activeFilter) && s.quality.contains("4K")) {
                filtered.add(s);
            } else if ("1080p FHD".equals(activeFilter) && s.quality.contains("1080p")) {
                filtered.add(s);
            } else if ("720p HD".equals(activeFilter) && s.quality.contains("720p")) {
                filtered.add(s);
            } else if ("High Seeds".equals(activeFilter) && s.seeds >= 30) {
                filtered.add(s);
            }
        }

        if (filtered.isEmpty()) {
            TextView empty = new TextView(getContext());
            empty.setText("No streams match filter: " + activeFilter);
            empty.setTextColor(Color.parseColor("#8E9EB5"));
            empty.setTextSize(14f);
            empty.setPadding(UiHelper.dp(getContext(), 16), UiHelper.dp(getContext(), 24), 0, 0);
            streamsContainer.addView(empty);
            return;
        }

        View firstAction = null;
        for (final TorrentStreamItem item : filtered) {
            View card = createStreamCard(item);
            if (firstAction == null) {
                firstAction = card.findViewWithTag("stream_btn");
            }
            streamsContainer.addView(card);
        }
        if (firstAction != null) {
            final View f = firstAction;
            streamsContainer.post(f::requestFocus);
        }
    }

    private View createStreamCard(final TorrentStreamItem item) {
        LinearLayout card = new LinearLayout(getContext());
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(UiHelper.dp(getContext(), 14), UiHelper.dp(getContext(), 10), UiHelper.dp(getContext(), 14), UiHelper.dp(getContext(), 10));

        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.setMargins(0, 0, 0, UiHelper.dp(getContext(), 10));
        card.setLayoutParams(clp);

        final GradientDrawable normalBg = new GradientDrawable();
        normalBg.setColor(Color.parseColor("#161113"));
        normalBg.setCornerRadius(UiHelper.dp(getContext(), 10));
        normalBg.setStroke(UiHelper.dp(getContext(), 1), Color.parseColor("#2E191C"));
        card.setBackground(normalBg);

        // Line 1: Horizontally scrolling Release Title (Marquee)
        TextView tvTitle = new TextView(getContext());
        String displayRelease = !TextUtils.isEmpty(item.releaseName) ? item.releaseName : item.filename;
        tvTitle.setText(displayRelease);
        tvTitle.setTextColor(Color.WHITE);
        tvTitle.setTextSize(14f);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvTitle.setSingleLine(true);
        tvTitle.setEllipsize(TextUtils.TruncateAt.MARQUEE);
        tvTitle.setMarqueeRepeatLimit(-1);
        tvTitle.setSelected(true);
        tvTitle.setFocusable(true);
        tvTitle.setFocusableInTouchMode(true);
        tvTitle.setHorizontallyScrolling(true);
        card.addView(tvTitle);

        // Line 2: Badges (Quality, HDR, Size, Seeds, Provider)
        LinearLayout badgesRow = new LinearLayout(getContext());
        badgesRow.setOrientation(LinearLayout.HORIZONTAL);
        badgesRow.setGravity(Gravity.CENTER_VERTICAL);
        badgesRow.setPadding(0, UiHelper.dp(getContext(), 4), 0, UiHelper.dp(getContext(), 2));

        badgesRow.addView(createTag(item.quality, Color.parseColor("#E50914"), Color.WHITE));
        if (!TextUtils.isEmpty(item.hdr)) {
            badgesRow.addView(createTag(item.hdr, Color.parseColor("#FFA000"), Color.BLACK));
        }
        if (!TextUtils.isEmpty(item.codec)) {
            badgesRow.addView(createTag(item.codec, Color.parseColor("#2E7D32"), Color.WHITE));
        }

        TextView tvMeta = new TextView(getContext());
        tvMeta.setText(item.sizeFormatted + "  •  " + item.seeds + " seeds  •  " + item.provider);
        PlayerIcons.setStartIcon(tvMeta, PlayerIcons.STORAGE, 12, PlayerIcons.ICON_LIGHT_RED);
        tvMeta.setTextColor(Color.parseColor("#B0C2D9"));
        tvMeta.setTextSize(11f);
        tvMeta.setSingleLine(true);
        tvMeta.setEllipsize(TextUtils.TruncateAt.END);
        badgesRow.addView(tvMeta, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        card.addView(badgesRow);

        // Line 3: Languages & Health Feasibility (Compact, strictly single-line)
        LinearLayout infoRow = new LinearLayout(getContext());
        infoRow.setOrientation(LinearLayout.HORIZONTAL);
        infoRow.setGravity(Gravity.CENTER_VERTICAL);
        infoRow.setPadding(0, 0, 0, UiHelper.dp(getContext(), 2));

        if (!TextUtils.isEmpty(item.audioLanguages)) {
            TextView tvLang = new TextView(getContext());
            tvLang.setText(item.audioLanguages + "  •  ");
            PlayerIcons.setStartIcon(tvLang, PlayerIcons.GLOBE, 12, PlayerIcons.ICON_LIGHT_RED);
            tvLang.setTextColor(Color.parseColor("#8E9EB5"));
            tvLang.setTextSize(11f);
            tvLang.setSingleLine(true);
            infoRow.addView(tvLang);
        }

        TextView tvHealth = new TextView(getContext());
        int healthCode = item.getBufferHealthCode(currentSpeedMbps, durationMinutes);
        tvHealth.setText(item.getBufferHealthLabel(currentSpeedMbps, durationMinutes));
        if (healthCode == 0) tvHealth.setTextColor(Color.parseColor("#4CAF50")); // Green
        else if (healthCode == 1) tvHealth.setTextColor(Color.parseColor("#FFC107")); // Yellow
        else tvHealth.setTextColor(Color.parseColor("#F44336")); // Red
        tvHealth.setTextSize(11f);
        tvHealth.setTypeface(Typeface.DEFAULT_BOLD);
        tvHealth.setSingleLine(true);
        tvHealth.setEllipsize(TextUtils.TruncateAt.END);
        infoRow.addView(tvHealth, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        card.addView(infoRow);

        // Line 4: Action Buttons Row
        boolean isTv = UiHelper.isTv(getContext());
        LinearLayout actionsRow = new LinearLayout(getContext());
        actionsRow.setOrientation(LinearLayout.HORIZONTAL);
        actionsRow.setGravity(isTv ? (Gravity.END | Gravity.CENTER_VERTICAL) : Gravity.CENTER_VERTICAL);
        actionsRow.setPadding(0, UiHelper.dp(getContext(), 6), 0, 0);

        final TextView btnStream = UiHelper.createPrimaryPlayButton(getContext(), isTv ? "Stream Now" : "Stream");
        PlayerIcons.setStartIcon(btnStream, PlayerIcons.PLAY, 14, Color.WHITE);
        btnStream.setTag("stream_btn");
        final TextView btnDownload = UiHelper.createPillButton(getContext(), "Download");
        PlayerIcons.setStartIcon(btnDownload, PlayerIcons.DOWNLOAD, 14, PlayerIcons.ICON_LIGHT_RED);
        final TextView btnExt = UiHelper.createPillButton(getContext(), isTv ? "↗  Magnet App" : "↗ Magnet");

        if (isTv) {
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dlp.setMargins(UiHelper.dp(getContext(), 8), 0, 0, 0);
            btnDownload.setLayoutParams(dlp);

            LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            elp.setMargins(UiHelper.dp(getContext(), 8), 0, 0, 0);
            btnExt.setLayoutParams(elp);
        } else {
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            btnStream.setLayoutParams(slp);
            btnStream.setTextSize(12f);
            btnStream.setPadding(UiHelper.dp(getContext(), 6), UiHelper.dp(getContext(), 6), UiHelper.dp(getContext(), 6), UiHelper.dp(getContext(), 6));

            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            dlp.setMargins(UiHelper.dp(getContext(), 6), 0, 0, 0);
            btnDownload.setLayoutParams(dlp);
            btnDownload.setTextSize(12f);
            btnDownload.setPadding(UiHelper.dp(getContext(), 6), UiHelper.dp(getContext(), 6), UiHelper.dp(getContext(), 6), UiHelper.dp(getContext(), 6));

            LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            elp.setMargins(UiHelper.dp(getContext(), 6), 0, 0, 0);
            btnExt.setLayoutParams(elp);
            btnExt.setTextSize(12f);
            btnExt.setPadding(UiHelper.dp(getContext(), 6), UiHelper.dp(getContext(), 6), UiHelper.dp(getContext(), 6), UiHelper.dp(getContext(), 6));
        }

        btnStream.setOnClickListener(v -> playTorrent(item));
        btnDownload.setOnClickListener(v -> downloadTorrent(item));
        btnExt.setOnClickListener(v -> openExternalMagnet(item));

        actionsRow.addView(btnStream);
        actionsRow.addView(btnDownload);
        actionsRow.addView(btnExt);
        card.addView(actionsRow);

        // Focus & Click Handling for TV Remote: Let child action buttons receive focus directly
        card.setFocusable(false);
        card.setClickable(false);
        card.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);

        View.OnFocusChangeListener buttonFocusListener = (v, hasFocus) -> {
            if (hasFocus) {
                // Highlight the specific focused button brightly with Red accent
                GradientDrawable btnGd = new GradientDrawable();
                btnGd.setColor(Color.parseColor("#E50914"));
                btnGd.setCornerRadius(UiHelper.dp(getContext(), 16));
                v.setBackground(btnGd);
                ((TextView) v).setTextColor(Color.WHITE);
                v.setScaleX(1.05f);
                v.setScaleY(1.05f);

                // Subtle card outline
                GradientDrawable gd = new GradientDrawable();
                gd.setColor(Color.parseColor("#251316"));
                gd.setStroke(UiHelper.dp(getContext(), 1), Color.parseColor("#E50914"));
                gd.setCornerRadius(UiHelper.dp(getContext(), 10));
                card.setBackground(gd);
            } else {
                v.setBackgroundResource(R.drawable.focus_btn);
                ((TextView) v).setTextColor(Color.WHITE);
                v.setScaleX(1.0f);
                v.setScaleY(1.0f);

                card.post(() -> {
                    boolean childFocused = btnStream.isFocused() || btnDownload.isFocused() || btnExt.isFocused();
                    if (!childFocused) {
                        GradientDrawable gd = new GradientDrawable();
                        gd.setColor(Color.parseColor("#151D2C"));
                        gd.setStroke(UiHelper.dp(getContext(), 1), Color.parseColor("#26354D"));
                        gd.setCornerRadius(UiHelper.dp(getContext(), 10));
                        card.setBackground(gd);
                    }
                });
            }
        };

        btnStream.setOnFocusChangeListener(buttonFocusListener);
        btnDownload.setOnFocusChangeListener(buttonFocusListener);
        btnExt.setOnFocusChangeListener(buttonFocusListener);

        return card;
    }

    private View createTag(String text, int bgColor, int textColor) {
        TextView tv = new TextView(getContext());
        tv.setText(text);
        tv.setTextSize(10f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextColor(textColor);
        tv.setPadding(UiHelper.dp(getContext(), 6), UiHelper.dp(getContext(), 2), UiHelper.dp(getContext(), 6), UiHelper.dp(getContext(), 2));

        GradientDrawable gd = new GradientDrawable();
        gd.setColor(bgColor);
        gd.setCornerRadius(UiHelper.dp(getContext(), 4));
        tv.setBackground(gd);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, UiHelper.dp(getContext(), 6), 0);
        tv.setLayoutParams(lp);
        return tv;
    }

    private void playTorrent(final TorrentStreamItem item) {
        // Show initializing engine progress
        final Dialog progDialog = new Dialog(getContext(), android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        Window w = progDialog.getWindow();
        if (w != null) w.setBackgroundDrawableResource(android.R.color.transparent);

        FrameLayout fl = new FrameLayout(getContext());
        fl.setBackgroundColor(Color.parseColor("#CC000000"));

        LinearLayout box = new LinearLayout(getContext());
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(UiHelper.dp(getContext(), 24), UiHelper.dp(getContext(), 20), UiHelper.dp(getContext(), 24), UiHelper.dp(getContext(), 20));

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#141C2B"));
        bg.setCornerRadius(UiHelper.dp(getContext(), 12));
        box.setBackground(bg);

        ProgressBar pb = new ProgressBar(getContext());
        box.addView(pb);

        final TextView tv = new TextView(getContext());
        tv.setText("Starting High-Speed Torrent Stream...");
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(14f);
        tv.setPadding(0, UiHelper.dp(getContext(), 12), 0, 0);
        box.addView(tv);

        int maxProgW = getContext().getResources().getDisplayMetrics().widthPixels - UiHelper.dp(getContext(), 32);
        int dlgProgW = Math.min(maxProgW, UiHelper.dp(getContext(), 360));
        fl.addView(box, new FrameLayout.LayoutParams(dlgProgW, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        progDialog.setContentView(fl);
        progDialog.show();

        TorrServerManager.get().ensureEngineReady(getContext(), new TorrServerManager.EngineCallback() {
            @Override
            public void onProgress(String status, int percent) {
                tv.setText(status);
            }

            @Override
            public void onReady(String serverBaseUrl) {
                if (isSeries) {
                    tv.setText("Matching episode file inside torrent...");
                    TorrServerManager.get().resolveTorrentFile(item, season, episode, epTitle, new TorrServerManager.FileResolveListener() {
                        @Override
                        public void onResolved(int fileId, String fileName, String streamUrl) {
                            streamOrDownloadStarted = true;
                            progDialog.dismiss();
                            dismiss();
                            if (listener != null) {
                                listener.onStreamSelected(item, streamUrl);
                            }
                        }

                        @Override
                        public void onTimeoutOrError(String fallbackStreamUrl) {
                            streamOrDownloadStarted = true;
                            progDialog.dismiss();
                            dismiss();
                            if (listener != null) {
                                listener.onStreamSelected(item, fallbackStreamUrl);
                            }
                        }
                    });
                } else {
                    streamOrDownloadStarted = true;
                    progDialog.dismiss();
                    dismiss();
                    String streamUrl = TorrServerManager.get().buildStreamUrl(item);
                    if (listener != null) {
                        listener.onStreamSelected(item, streamUrl);
                    }
                }
            }

            @Override
            public void onError(String message) {
                progDialog.dismiss();
                Toast.makeText(getContext(), "Error starting stream: " + message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void downloadTorrent(TorrentStreamItem item) {
        streamOrDownloadStarted = true;
        Context ctx = getContext();
        TorrentDownloadManager.get().startDownload(ctx, contentTitle, item, season, episode, epTitle);
        dismiss();
        Intent it = new Intent(ctx, DownloadsActivity.class);
        it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        ctx.startActivity(it);
    }

    private void openExternalMagnet(TorrentStreamItem item) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(item.magnetUrl));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(Intent.createChooser(intent, "Open with Torrent App"));
        } catch (Exception e) {
            Toast.makeText(getContext(), "No app found to open magnet links: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (!streamOrDownloadStarted) {
            TorrServerManager.get().stopEngineIfNotDownloading();
        }
    }
}
