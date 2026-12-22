package com.custom.naveenflix;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Collection/Topic grid browser with pagination for TV D-pad.
 */
public class TopicActivity extends Activity {
    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private LinearLayout gridContainer;
    private TextView status;
    private View progress;
    private TextView btnPrev, btnNext;
    private int topicId;
    private String topicTitle;
    private int page = 1;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        UiHelper.applyBrowserOrientation(this);
        final boolean phone = !UiHelper.isTv(this);
        final int pad = UiHelper.dp(this, phone ? 14 : 24);
        topicId = getIntent().getIntExtra("topic_id", 0);
        topicTitle = getIntent().getStringExtra("title");
        if (topicTitle == null) topicTitle = "Collection";

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#0A0E17"));
        root.setPadding(pad, UiHelper.dp(this, 14), pad, UiHelper.dp(this, 14));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView btnBack = UiHelper.createPillButton(this, "");
        PlayerIcons.setIconOnly(btnBack, PlayerIcons.BACK, 22, Color.WHITE);
        btnBack.setOnClickListener(v -> {
            finish();
            overridePendingTransition(0, 0);
        });
        top.addView(btnBack);

        TextView tvTitle = new TextView(this);
        tvTitle.setText(topicTitle);
        tvTitle.setTextColor(Color.WHITE);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, phone ? 17 : 20);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvTitle.setSingleLine(true);
        tvTitle.setEllipsize(TextUtils.TruncateAt.END);
        tvTitle.setPadding(UiHelper.dp(this, 12), 0, UiHelper.dp(this, 12), 0);
        top.addView(tvTitle, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        btnPrev = UiHelper.createPillButton(this, "\u25C0 Prev");
        btnPrev.setOnClickListener(v -> {
            if (page > 1) loadPage(page - 1);
        });
        top.addView(btnPrev);

        btnNext = UiHelper.createPillButton(this, "Next \u25B6");
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        nlp.setMargins(UiHelper.dp(this, 8), 0, 0, 0);
        btnNext.setLayoutParams(nlp);
        btnNext.setOnClickListener(v -> loadPage(page + 1));
        top.addView(btnNext);
        root.addView(top);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(0, UiHelper.dp(this, 8), 0, UiHelper.dp(this, 6));
        status = new TextView(this);
        status.setTextColor(Color.parseColor("#8CA2C0"));
        bar.addView(status);
        root.addView(bar);

        android.widget.FrameLayout contentFrame = new android.widget.FrameLayout(this);
        ScrollView sv = new ScrollView(this);
        gridContainer = new LinearLayout(this);
        gridContainer.setOrientation(LinearLayout.VERTICAL);
        sv.addView(gridContainer);
        contentFrame.addView(sv, new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT, android.widget.FrameLayout.LayoutParams.MATCH_PARENT));

        progress = UiHelper.createRedSpinner(this, 44);
        android.widget.FrameLayout.LayoutParams prLp = new android.widget.FrameLayout.LayoutParams(
                UiHelper.dp(this, 44), UiHelper.dp(this, 44), Gravity.CENTER);
        contentFrame.addView(progress, prLp);
        root.addView(contentFrame, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        loadPage(1);
    }

    private void loadPage(final int p) {
        page = p;
        progress.setVisibility(View.VISIBLE);
        status.setText("Loading page " + p + "...");
        bg.execute(() -> {
            try {
                final List<FilmApi.VodItem> items = FilmApi.getTopicVideos(topicId, p);
                runOnUiThread(() -> {
                    progress.setVisibility(View.GONE);
                    status.setText("Page " + p + " (" + items.size() + " titles)");
                    btnPrev.setVisibility(p > 1 ? View.VISIBLE : View.GONE);
                    btnNext.setVisibility(items.size() >= 10 ? View.VISIBLE : View.GONE);
                    ImageLoader.clearPending(gridContainer);
                    gridContainer.removeAllViews();
                    final int hPadDp = UiHelper.isTv(this) ? 48 : 28;
                    final int cols = UiHelper.gridColumns(this, hPadDp, 168);
                    final int cardW = UiHelper.gridCardWidthDp(this, hPadDp, cols, 156);
                    final int posterH = Math.round(cardW * (214f / 156f));
                    LinearLayout row = null;
                    for (int i = 0; i < items.size(); i++) {
                        if (i % cols == 0) {
                            row = new LinearLayout(this);
                            row.setOrientation(LinearLayout.HORIZONTAL);
                            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                            rlp.setMargins(0, 0, 0, UiHelper.dp(this, 12));
                            gridContainer.addView(row, rlp);
                        }
                        View card = UiHelper.createVodCard(this, items.get(i), cardW, posterH);
                        row.addView(card);
                        if (i == 0) card.requestFocus();
                    }
                });
            } catch (final Throwable t) {
                runOnUiThread(() -> {
                    progress.setVisibility(View.GONE);
                    status.setText("Error: " + t.getMessage());
                });
            }
        });
    }

    @Override
    public void onBackPressed() {
        finish();
        overridePendingTransition(0, 0);
    }

    @Override
    protected void onDestroy() {
        ImageLoader.clearPending(gridContainer);
        bg.shutdownNow();
        super.onDestroy();
    }
}
