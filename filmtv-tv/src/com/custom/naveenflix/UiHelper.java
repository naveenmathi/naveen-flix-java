package com.custom.naveenflix;

import android.app.Activity;
import android.app.Dialog;
import android.app.UiModeManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * Shared TV and mobile UI builders for D-pad focusable cards and pill buttons.
 */
public final class UiHelper {
    private UiHelper() {}

    public static boolean isTv(Context ctx) {
        UiModeManager um = (UiModeManager) ctx.getSystemService(Context.UI_MODE_SERVICE);
        if (um != null && um.getCurrentModeType() == Configuration.UI_MODE_TYPE_TELEVISION) {
            return true;
        }
        PackageManager pm = ctx.getPackageManager();
        if (pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
                || pm.hasSystemFeature(PackageManager.FEATURE_TELEVISION)) {
            return true;
        }
        if (!pm.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)) {
            return true;
        }
        // Generic AOSP TV boxes lack accelerometers and telephony; phones have accelerometers
        return !pm.hasSystemFeature(PackageManager.FEATURE_SENSOR_ACCELEROMETER);
    }

    public static void applyBrowserOrientation(Activity activity) {
        if (isTv(activity)) {
            activity.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
        } else {
            // Let the system Auto-rotate setting control phone orientation live
            activity.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        }
    }

    public static int screenWidthDp(Context ctx) {
        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        float density = dm.density > 0 ? dm.density : 1f;
        return Math.round(dm.widthPixels / density);
    }

    public static boolean isCompactPortrait(Context ctx) {
        return !isTv(ctx) && screenWidthDp(ctx) < 600;
    }

    public static int dp(Context ctx, int dp) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp, ctx.getResources().getDisplayMetrics()));
    }

    public static int gridColumns(Context ctx, int horizontalPaddingDp, int cardStepDp) {
        int sw = screenWidthDp(ctx);
        if (sw < 600) {
            return Math.max(2, Math.min(3, (sw - horizontalPaddingDp) / 112));
        }
        return Math.max(4, Math.min(7, (sw - horizontalPaddingDp) / cardStepDp));
    }

    public static int gridCardWidthDp(Context ctx, int horizontalPaddingDp, int cols, int defaultWdp) {
        int sw = screenWidthDp(ctx);
        if (sw < 600 && cols > 0) {
            int gapTotal = Math.max(0, (cols - 1) * 12);
            return Math.max(96, (sw - horizontalPaddingDp - gapTotal) / cols);
        }
        return defaultWdp;
    }

    public static TextView createPillButton(Context ctx, String text) {
        TextView btn = new TextView(ctx);
        btn.setText(text);
        btn.setTextColor(Color.WHITE);
        btn.setShadowLayer(4f, 0f, 1f, Color.parseColor("#CC000000"));
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setGravity(Gravity.CENTER);
        btn.setPadding(dp(ctx, 11), dp(ctx, 6), dp(ctx, 11), dp(ctx, 6));
        btn.setBackgroundResource(R.drawable.focus_btn);
        btn.setFocusable(true);
        btn.setFocusableInTouchMode(false);
        btn.setClickable(true);
        btn.setOnFocusChangeListener((v, hasFocus) -> {
            v.animate().scaleX(hasFocus ? 1.05f : 1.0f).scaleY(hasFocus ? 1.05f : 1.0f).setDuration(120).start();
        });
        return btn;
    }

    public static TextView createPopupButton(Context ctx, String text) {
        TextView btn = createPillButton(ctx, text);
        android.graphics.drawable.GradientDrawable normal = new android.graphics.drawable.GradientDrawable();
        normal.setColor(Color.parseColor("#111216"));
        normal.setStroke(dp(ctx, 1), Color.parseColor("#353945"));
        normal.setCornerRadius(dp(ctx, 12));

        android.graphics.drawable.GradientDrawable focused = new android.graphics.drawable.GradientDrawable();
        focused.setColor(Color.parseColor("#38E50914"));
        focused.setStroke(dp(ctx, 2), Color.WHITE);
        focused.setCornerRadius(dp(ctx, 12));

        android.graphics.drawable.StateListDrawable sld = new android.graphics.drawable.StateListDrawable();
        sld.addState(new int[]{android.R.attr.state_focused}, focused);
        sld.addState(new int[]{android.R.attr.state_pressed}, focused);
        sld.addState(new int[]{android.R.attr.state_selected}, focused);
        sld.addState(new int[]{}, normal);
        btn.setBackground(sld);
        return btn;
    }

    public static TextView createPrimaryPlayButton(Context ctx, String text) {
        TextView btn = new TextView(ctx);
        btn.setText(text);
        btn.setTextColor(Color.WHITE);
        btn.setShadowLayer(4f, 0f, 1f, Color.parseColor("#CC000000"));
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setGravity(Gravity.CENTER);
        btn.setPadding(dp(ctx, 16), dp(ctx, 8), dp(ctx, 16), dp(ctx, 8));

        android.graphics.drawable.GradientDrawable normalGd = new android.graphics.drawable.GradientDrawable();
        normalGd.setColor(Color.parseColor("#E50914"));
        normalGd.setCornerRadius(dp(ctx, 14));

        android.graphics.drawable.GradientDrawable focusedGd = new android.graphics.drawable.GradientDrawable();
        focusedGd.setColor(Color.parseColor("#FF222A"));
        focusedGd.setStroke(dp(ctx, 2), Color.WHITE);
        focusedGd.setCornerRadius(dp(ctx, 14));

        android.graphics.drawable.StateListDrawable sld = new android.graphics.drawable.StateListDrawable();
        sld.addState(new int[]{android.R.attr.state_focused}, focusedGd);
        sld.addState(new int[]{android.R.attr.state_pressed}, focusedGd);
        sld.addState(new int[]{}, normalGd);

        btn.setBackground(sld);
        btn.setFocusable(true);
        btn.setFocusableInTouchMode(false);
        btn.setClickable(true);
        btn.setOnFocusChangeListener((v, hasFocus) -> {
            v.animate().scaleX(hasFocus ? 1.06f : 1.0f).scaleY(hasFocus ? 1.06f : 1.0f).setDuration(120).start();
        });
        return btn;
    }

    public static StateListDrawable createSelectableRowBg(Context ctx, boolean selected) {
        GradientDrawable normalBg = new GradientDrawable();
        normalBg.setColor(Color.parseColor(selected ? "#33E50914" : "#111216"));
        normalBg.setCornerRadius(dp(ctx, 8));
        normalBg.setStroke(dp(ctx, 1), Color.parseColor(selected ? "#E50914" : "#2E323C"));

        GradientDrawable focusedBg = new GradientDrawable();
        focusedBg.setColor(Color.parseColor(selected ? "#4DE50914" : "#26FFFFFF"));
        focusedBg.setCornerRadius(dp(ctx, 8));
        focusedBg.setStroke(dp(ctx, 2), Color.parseColor(selected ? "#FF483E" : "#FFFFFF"));

        StateListDrawable sld = new StateListDrawable();
        sld.addState(new int[]{android.R.attr.state_focused}, focusedBg);
        sld.addState(new int[]{android.R.attr.state_pressed}, focusedBg);
        sld.addState(new int[]{}, normalBg);
        return sld;
    }

    /**
     * Prevents dialog backdrops/cards/scrollviews from stealing D-pad focus and focuses the first action item.
     */
    public static void wireTvDialog(Dialog dlg, ViewGroup backdrop, ViewGroup card) {
        if (backdrop != null) {
            backdrop.setFocusable(false);
            backdrop.setFocusableInTouchMode(false);
            backdrop.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        }
        if (card == null) return;
        prepareDialogContainer(card);
        View[] found = new View[2]; // [0] = preferred non-close item, [1] = any focusable fallback
        findFirstFocusable(card, found);
        View target = found[0] != null ? found[0] : found[1];
        if (target != null) {
            target.post(target::requestFocus);
        }
    }

    private static void prepareDialogContainer(ViewGroup vg) {
        vg.setFocusable(false);
        vg.setFocusableInTouchMode(false);
        vg.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        for (int i = 0; i < vg.getChildCount(); i++) {
            View child = vg.getChildAt(i);
            if (child instanceof ScrollView || child instanceof HorizontalScrollView) {
                prepareDialogContainer((ViewGroup) child);
            } else if (child instanceof ViewGroup && !(child.isFocusable() && child.isClickable())) {
                prepareDialogContainer((ViewGroup) child);
            } else if (child.isFocusable()) {
                child.setFocusableInTouchMode(false);
            }
        }
    }

    private static void findFirstFocusable(ViewGroup vg, View[] found) {
        for (int i = 0; i < vg.getChildCount(); i++) {
            View child = vg.getChildAt(i);
            if (child.getVisibility() != View.VISIBLE) continue;
            if (child.isFocusable() && child.isClickable()) {
                String txt = child instanceof TextView ? String.valueOf(((TextView) child).getText()).trim() : "";
                if ("✕".equals(txt) || "✕  Cancel".equals(txt)) {
                    if (found[1] == null) found[1] = child;
                } else {
                    if (found[0] == null) found[0] = child;
                    return;
                }
            } else if (child instanceof ViewGroup) {
                findFirstFocusable((ViewGroup) child, found);
                if (found[0] != null) return;
            }
        }
    }

    public static View createRedSpinner(Context ctx, int sizeDp) {
        SpinningRingView v = new SpinningRingView(ctx, Color.parseColor("#E50914"), dp(ctx, Math.max(3, sizeDp / 11)));
        v.setFocusable(false);
        v.setClickable(false);
        return v;
    }

    public static final class SpinningRingView extends View {
        private final android.graphics.Paint trackPaint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Paint arcPaint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF oval = new android.graphics.RectF();
        private float angleDeg = 0f;
        private long lastFrameNs = 0L;
        private boolean animating = false;
        private final Runnable tick = new Runnable() {
            @Override
            public void run() {
                if (!animating || getVisibility() != VISIBLE || !isAttachedToWindow()) {
                    animating = false;
                    return;
                }
                long now = System.nanoTime();
                float dt = lastFrameNs > 0L ? Math.min(0.05f, (now - lastFrameNs) / 1_000_000_000f) : 0.016f;
                lastFrameNs = now;
                angleDeg = (angleDeg + dt * 360f * 1.15f) % 360f;
                invalidate();
                postDelayed(this, 16L);
            }
        };

        public SpinningRingView(Context ctx, int color, float strokePx) {
            super(ctx);
            trackPaint.setStyle(android.graphics.Paint.Style.STROKE);
            trackPaint.setStrokeWidth(strokePx);
            trackPaint.setColor(Color.parseColor("#33FFFFFF"));
            arcPaint.setStyle(android.graphics.Paint.Style.STROKE);
            arcPaint.setStrokeWidth(strokePx);
            arcPaint.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            arcPaint.setColor(color);
        }

        private void startSpin() {
            if (!animating && getVisibility() == VISIBLE && isAttachedToWindow()) {
                animating = true;
                lastFrameNs = System.nanoTime();
                post(tick);
            }
        }

        private void stopSpin() {
            animating = false;
            removeCallbacks(tick);
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            startSpin();
        }

        @Override
        protected void onDetachedFromWindow() {
            stopSpin();
            super.onDetachedFromWindow();
        }

        @Override
        protected void onVisibilityChanged(View changedView, int visibility) {
            super.onVisibilityChanged(changedView, visibility);
            if (visibility == VISIBLE) startSpin();
            else stopSpin();
        }

        @Override
        protected void onDraw(android.graphics.Canvas canvas) {
            float pad = arcPaint.getStrokeWidth() * 0.6f + 1f;
            oval.set(pad, pad, getWidth() - pad, getHeight() - pad);
            canvas.drawArc(oval, 0f, 360f, false, trackPaint);
            canvas.drawArc(oval, angleDeg, 240f, false, arcPaint);
        }
    }

    public static TextView createImdbBadge(Context ctx, String score) {
        TextView tv = new TextView(ctx);
        tv.setText(score + " IMDb");
        tv.setTextColor(Color.BLACK);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tv.setPadding(dp(ctx, 6), dp(ctx, 2), dp(ctx, 6), dp(ctx, 2));
        android.graphics.drawable.GradientDrawable gd = new android.graphics.drawable.GradientDrawable();
        gd.setColor(Color.parseColor("#F5C518"));
        gd.setCornerRadius(dp(ctx, 4));
        tv.setBackground(gd);
        return tv;
    }

    public static View createVodCard(Activity activity, FilmApi.VodItem item, int cardWdp, int posterHdp) {
        return createVodCard(activity, item, cardWdp, posterHdp, true);
    }

    public static View createVodCard(Activity activity, FilmApi.VodItem item, int cardWdp, int posterHdp, boolean showTitleBelow) {
        int w = dp(activity, cardWdp);
        int h = dp(activity, posterHdp);

        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.focus_card);
        card.setPadding(dp(activity, 5), dp(activity, 5), dp(activity, 5), dp(activity, 6));
        card.setFocusable(true);
        card.setFocusableInTouchMode(false);
        card.setClickable(true);

        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(w, LinearLayout.LayoutParams.WRAP_CONTENT);
        cardLp.setMargins(0, dp(activity, 4), dp(activity, 12), dp(activity, 4));
        card.setLayoutParams(cardLp);

        FrameLayout frame = new FrameLayout(activity);
        frame.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, h));

        ImageView iv = new ImageView(activity);
        iv.setId(android.R.id.icon);
        iv.setScaleType(item.isTopic ? ImageView.ScaleType.FIT_CENTER : ImageView.ScaleType.CENTER_CROP);
        iv.setBackgroundColor(Color.parseColor("#1D283A"));
        iv.setLayoutParams(new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        frame.addView(iv);

        ProgressBar loader = new ProgressBar(activity, null, android.R.attr.progressBarStyleSmall);
        loader.setId(android.R.id.progress);
        FrameLayout.LayoutParams llp = new FrameLayout.LayoutParams(dp(activity, 24), dp(activity, 24), Gravity.CENTER);
        frame.addView(loader, llp);

        ImageLoader.load(iv, item.pic, w, loader);

        String badge = !TextUtils.isEmpty(item.score) ? ("\u2605 " + item.score) : item.lang;
        if (!TextUtils.isEmpty(badge)) {
            TextView tvBadge = new TextView(activity);
            tvBadge.setText(badge);
            tvBadge.setTextColor(Color.parseColor("#FFD54F"));
            tvBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            tvBadge.setTypeface(Typeface.DEFAULT_BOLD);
            tvBadge.setBackgroundColor(Color.parseColor("#B00B111C"));
            tvBadge.setPadding(dp(activity, 6), dp(activity, 2), dp(activity, 6), dp(activity, 2));
            FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
            blp.gravity = Gravity.TOP | Gravity.END;
            frame.addView(tvBadge, blp);
        }

        String sub = !TextUtils.isEmpty(item.watchSubLabel)
                ? item.watchSubLabel
                : (TextUtils.isEmpty(item.year) ? item.lang : (TextUtils.isEmpty(item.lang) ? item.year : item.year + " \u00b7 " + item.lang));
        if (!TextUtils.isEmpty(sub)) {
            TextView tvSub = new TextView(activity);
            tvSub.setText(sub);
            tvSub.setTextColor(Color.parseColor(!TextUtils.isEmpty(item.watchSubLabel) ? "#FF483E" : "#B0D8FF"));
            tvSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
            tvSub.setTypeface(!TextUtils.isEmpty(item.watchSubLabel) ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            tvSub.setSingleLine(true);
            tvSub.setEllipsize(TextUtils.TruncateAt.END);
            tvSub.setBackgroundColor(Color.parseColor("#C80B111C"));
            int padBottom = item.watchDurMs > 0 ? dp(activity, 5) : dp(activity, 2);
            tvSub.setPadding(dp(activity, 5), dp(activity, 2), dp(activity, 5), padBottom);
            FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT);
            slp.gravity = Gravity.BOTTOM;
            frame.addView(tvSub, slp);
        }

        if (item.watchDurMs > 0 && item.watchPosMs > 0) {
            int barH = dp(activity, 3);
            View track = new View(activity);
            track.setBackgroundColor(Color.parseColor("#66000000"));
            FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, barH);
            tlp.gravity = Gravity.BOTTOM;
            frame.addView(track, tlp);

            float ratio = Math.max(0.04f, Math.min(1.0f, (float) item.watchPosMs / (float) item.watchDurMs));
            int innerW = Math.max(dp(activity, 8), Math.round((w - dp(activity, 10)) * ratio));
            View fill = new View(activity);
            fill.setBackgroundColor(Color.parseColor("#E50914"));
            FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(innerW, barH);
            flp.gravity = Gravity.BOTTOM | Gravity.START;
            frame.addView(fill, flp);
        }

        card.addView(frame);

        if (showTitleBelow) {
            TextView tvTitle = new TextView(activity);
            tvTitle.setText(item.title);
            tvTitle.setTextColor(Color.parseColor("#EEF4FF"));
            tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
            tvTitle.setMaxLines(2);
            tvTitle.setMinLines(2);
            tvTitle.setEllipsize(TextUtils.TruncateAt.END);
            tvTitle.setPadding(dp(activity, 2), dp(activity, 5), dp(activity, 2), 0);
            card.addView(tvTitle);
        }

        card.setOnFocusChangeListener((v, hasFocus) -> {
            v.animate().scaleX(hasFocus ? 1.04f : 1.0f).scaleY(hasFocus ? 1.04f : 1.0f).setDuration(110).start();
        });

        card.setOnClickListener(v -> {
            if (item.isTopic) {
                Intent i = new Intent(activity, TopicActivity.class);
                i.putExtra("topic_id", item.topicId);
                i.putExtra("title", item.title);
                activity.startActivity(i);
            } else {
                WatchHistoryDb.WatchEntry saved = item.vodId > 0 ? WatchHistoryDb.get(activity).getLatestForVod(item.vodId) : null;
                if (saved != null) {
                    Intent i = new Intent(activity, PlayerActivity.class);
                    i.putExtra("vod_id", item.vodId);
                    i.putExtra("title", !TextUtils.isEmpty(saved.title) ? saved.title : item.title);
                    i.putExtra("pic", !TextUtils.isEmpty(saved.pic) ? saved.pic : item.pic);
                    i.putExtra("year", !TextUtils.isEmpty(saved.year) ? saved.year : item.year);
                    i.putExtra("score", !TextUtils.isEmpty(saved.score) ? saved.score : item.score);
                    i.putExtra("lang", !TextUtils.isEmpty(saved.lang) ? saved.lang : item.lang);
                    i.putExtra("audio_type", saved.audioType);
                    i.putExtra("index", Math.max(0, saved.epIndex));
                    if (saved.positionMs > 0) i.putExtra("resume_ms", saved.positionMs);
                    activity.startActivity(i);
                    return;
                }
                Intent i = new Intent(activity, DetailActivity.class);
                i.putExtra("vod_id", item.vodId);
                i.putExtra("title", item.title);
                i.putExtra("pic", item.pic);
                i.putExtra("year", item.year);
                i.putExtra("score", item.score);
                i.putExtra("lang", item.lang);
                activity.startActivity(i);
            }
        });

        return card;
    }
}
