package com.custom.naveenflix;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ImageSpan;
import android.widget.ImageView;
import android.widget.TextView;

/**
 * Crisp monochrome vector Drawables for PlayerActivity so icons never fall back
 * to multi-color system emojis and always tint cleanly in light-red / white.
 */
public final class PlayerIcons {
    public static final String BACK = "back";
    public static final String SETTINGS = "settings";
    public static final String PROFILE = "profile";
    public static final String PLAY = "play";
    public static final String PAUSE = "pause";
    public static final String REWIND_10 = "rew10";
    public static final String FORWARD_10 = "fwd10";
    public static final String PREV_EP = "prev";
    public static final String NEXT_EP = "next";
    public static final String EPISODES = "episodes";
    public static final String AUDIO = "audio";
    public static final String MUTE = "mute";
    public static final String SUBTITLES = "subtitles";
    public static final String MAGNET = "magnet";
    public static final String BOLT = "bolt";
    public static final String DOWNLOAD = "download";
    public static final String ZOOM = "zoom";
    public static final String SEARCH = "search";
    public static final String MIC = "mic";
    public static final String GLOBE = "globe";
    public static final String FOLDER = "folder";
    public static final String REFRESH = "refresh";
    public static final String INFO = "info";
    public static final String UPDATE = "update";
    public static final String SIGNOUT = "signout";
    public static final String LOCK = "lock";
    public static final String TRASH = "trash";
    public static final String FILM = "film";
    public static final String TV = "tv";
    public static final String CLOSE = "close";
    public static final String SPEED = "speed";
    public static final String STORAGE = "storage";
    public static final String USERS = "users";
    public static final String STAR = "star";

    public static final int ICON_LIGHT_RED = 0xFFFF6B6B;
    public static final int ICON_WHITE = 0xFFFFFFFF;

    private PlayerIcons() {}

    public static Drawable create(Context ctx, String type, int sizeDp, int color) {
        int px = UiHelper.dp(ctx, sizeDp);
        VectorIcon d = new VectorIcon(type, px, color);
        d.setBounds(0, 0, px, px);
        return d;
    }

    public static void setStartIcon(TextView tv, String type, int sizeDp, int color) {
        if (tv == null) return;
        tv.setCompoundDrawables(null, null, null, null);
        Drawable d = create(tv.getContext(), type, sizeDp, color);
        CharSequence cur = tv.getText();
        String text = cur != null ? cur.toString().trim() : "";
        if (text.isEmpty()) {
            tv.setCompoundDrawables(d, null, null, null);
            tv.setCompoundDrawablePadding(0);
            return;
        }
        SpannableStringBuilder ssb = new SpannableStringBuilder("\uFFFC\u00A0\u00A0" + text);
        int align = Build.VERSION.SDK_INT >= 29 ? ImageSpan.ALIGN_CENTER : ImageSpan.ALIGN_BOTTOM;
        ssb.setSpan(new ImageSpan(d, align), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        tv.setText(ssb);
    }

    public static void setIconOnly(TextView tv, String type, int sizeDp, int color) {
        if (tv == null) return;
        tv.setText("");
        Drawable d = create(tv.getContext(), type, sizeDp, color);
        tv.setCompoundDrawables(d, null, null, null);
        tv.setCompoundDrawablePadding(0);
    }

    public static ImageView createIconView(Context ctx, String type, int sizeDp, int color) {
        ImageView iv = new ImageView(ctx);
        iv.setImageDrawable(create(ctx, type, sizeDp, color));
        iv.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        return iv;
    }

    private static final class VectorIcon extends Drawable {
        private final String type;
        private final int size;
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        VectorIcon(String type, int size, int color) {
            this.type = type;
            this.size = size;
            fillPaint.setStyle(Paint.Style.FILL);
            fillPaint.setColor(color);
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setStrokeCap(Paint.Cap.ROUND);
            strokePaint.setStrokeJoin(Paint.Join.ROUND);
            strokePaint.setColor(color);
        }

        @Override
        public int getIntrinsicWidth() { return size; }

        @Override
        public int getIntrinsicHeight() { return size; }

        @Override
        public void setAlpha(int alpha) {
            fillPaint.setAlpha(alpha);
            strokePaint.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(ColorFilter cf) {
            fillPaint.setColorFilter(cf);
            strokePaint.setColorFilter(cf);
            invalidateSelf();
        }

        @Override
        public void setColorFilter(int color, PorterDuff.Mode mode) {
            fillPaint.setColor(color);
            strokePaint.setColor(color);
            invalidateSelf();
        }

        @Override
        public int getOpacity() { return PixelFormat.TRANSLUCENT; }

        @Override
        public void draw(Canvas c) {
            float w = getBounds().width() > 0 ? getBounds().width() : size;
            float h = getBounds().height() > 0 ? getBounds().height() : size;
            float s = Math.min(w, h);
            float sw = Math.max(1.5f, s * 0.095f);
            strokePaint.setStrokeWidth(sw);

            c.save();
            c.translate(getBounds().left, getBounds().top);

            if (BACK.equals(type)) {
                Path p = new Path();
                p.moveTo(s * 0.62f, s * 0.22f);
                p.lineTo(s * 0.28f, s * 0.50f);
                p.lineTo(s * 0.62f, s * 0.78f);
                c.drawPath(p, strokePaint);
                c.drawLine(s * 0.30f, s * 0.50f, s * 0.78f, s * 0.50f, strokePaint);
            } else if (PLAY.equals(type)) {
                Path p = new Path();
                p.moveTo(s * 0.28f, s * 0.20f);
                p.lineTo(s * 0.80f, s * 0.50f);
                p.lineTo(s * 0.28f, s * 0.80f);
                p.close();
                c.drawPath(p, fillPaint);
            } else if (PAUSE.equals(type)) {
                float bw = s * 0.18f;
                float r = bw * 0.35f;
                c.drawRoundRect(new RectF(s * 0.24f, s * 0.20f, s * 0.24f + bw, s * 0.80f), r, r, fillPaint);
                c.drawRoundRect(new RectF(s * 0.58f, s * 0.20f, s * 0.58f + bw, s * 0.80f), r, r, fillPaint);
            } else if (REWIND_10.equals(type)) {
                RectF arc = new RectF(s * 0.20f, s * 0.20f, s * 0.80f, s * 0.80f);
                c.drawArc(arc, -150f, 290f, false, strokePaint);
                Path tip = new Path();
                tip.moveTo(s * 0.24f, s * 0.34f);
                tip.lineTo(s * 0.16f, s * 0.18f);
                tip.lineTo(s * 0.36f, s * 0.20f);
                c.drawPath(tip, strokePaint);
            } else if (FORWARD_10.equals(type)) {
                RectF arc = new RectF(s * 0.20f, s * 0.20f, s * 0.80f, s * 0.80f);
                c.drawArc(arc, -30f, -290f, false, strokePaint);
                Path tip = new Path();
                tip.moveTo(s * 0.76f, s * 0.34f);
                tip.lineTo(s * 0.84f, s * 0.18f);
                tip.lineTo(s * 0.64f, s * 0.20f);
                c.drawPath(tip, strokePaint);
            } else if (PREV_EP.equals(type)) {
                c.drawRect(s * 0.20f, s * 0.24f, s * 0.30f, s * 0.76f, fillPaint);
                Path p = new Path();
                p.moveTo(s * 0.78f, s * 0.24f);
                p.lineTo(s * 0.36f, s * 0.50f);
                p.lineTo(s * 0.78f, s * 0.76f);
                p.close();
                c.drawPath(p, fillPaint);
            } else if (NEXT_EP.equals(type)) {
                Path p = new Path();
                p.moveTo(s * 0.22f, s * 0.24f);
                p.lineTo(s * 0.64f, s * 0.50f);
                p.lineTo(s * 0.22f, s * 0.76f);
                p.close();
                c.drawPath(p, fillPaint);
                c.drawRect(s * 0.70f, s * 0.24f, s * 0.80f, s * 0.76f, fillPaint);
            } else if (EPISODES.equals(type)) {
                c.drawLine(s * 0.20f, s * 0.28f, s * 0.80f, s * 0.28f, strokePaint);
                c.drawLine(s * 0.20f, s * 0.50f, s * 0.80f, s * 0.50f, strokePaint);
                c.drawLine(s * 0.20f, s * 0.72f, s * 0.80f, s * 0.72f, strokePaint);
            } else if (AUDIO.equals(type)) {
                Path spk = new Path();
                spk.moveTo(s * 0.18f, s * 0.38f);
                spk.lineTo(s * 0.34f, s * 0.38f);
                spk.lineTo(s * 0.54f, s * 0.22f);
                spk.lineTo(s * 0.54f, s * 0.78f);
                spk.lineTo(s * 0.34f, s * 0.62f);
                spk.lineTo(s * 0.18f, s * 0.62f);
                spk.close();
                c.drawPath(spk, fillPaint);
                c.drawArc(new RectF(s * 0.56f, s * 0.34f, s * 0.72f, s * 0.66f), -50f, 100f, false, strokePaint);
                c.drawArc(new RectF(s * 0.62f, s * 0.24f, s * 0.84f, s * 0.76f), -55f, 110f, false, strokePaint);
            } else if (MUTE.equals(type)) {
                Path spk = new Path();
                spk.moveTo(s * 0.16f, s * 0.38f);
                spk.lineTo(s * 0.32f, s * 0.38f);
                spk.lineTo(s * 0.52f, s * 0.22f);
                spk.lineTo(s * 0.52f, s * 0.78f);
                spk.lineTo(s * 0.32f, s * 0.62f);
                spk.lineTo(s * 0.16f, s * 0.62f);
                spk.close();
                c.drawPath(spk, fillPaint);
                c.drawLine(s * 0.62f, s * 0.38f, s * 0.84f, s * 0.62f, strokePaint);
                c.drawLine(s * 0.84f, s * 0.38f, s * 0.62f, s * 0.62f, strokePaint);
            } else if (SUBTITLES.equals(type)) {
                c.drawRoundRect(new RectF(s * 0.14f, s * 0.24f, s * 0.86f, s * 0.76f), s * 0.10f, s * 0.10f, strokePaint);
                c.drawLine(s * 0.28f, s * 0.44f, s * 0.54f, s * 0.44f, strokePaint);
                c.drawLine(s * 0.62f, s * 0.44f, s * 0.72f, s * 0.44f, strokePaint);
                c.drawLine(s * 0.28f, s * 0.60f, s * 0.44f, s * 0.60f, strokePaint);
                c.drawLine(s * 0.52f, s * 0.60f, s * 0.72f, s * 0.60f, strokePaint);
            } else if (MAGNET.equals(type)) {
                Path u = new Path();
                u.moveTo(s * 0.28f, s * 0.24f);
                u.lineTo(s * 0.28f, s * 0.54f);
                u.arcTo(new RectF(s * 0.28f, s * 0.34f, s * 0.72f, s * 0.78f), 180f, -180f, false);
                u.lineTo(s * 0.72f, s * 0.24f);
                c.drawPath(u, strokePaint);
                c.drawLine(s * 0.24f, s * 0.34f, s * 0.34f, s * 0.34f, strokePaint);
                c.drawLine(s * 0.66f, s * 0.34f, s * 0.76f, s * 0.34f, strokePaint);
            } else if (BOLT.equals(type)) {
                Path b = new Path();
                b.moveTo(s * 0.56f, s * 0.14f);
                b.lineTo(s * 0.26f, s * 0.54f);
                b.lineTo(s * 0.48f, s * 0.54f);
                b.lineTo(s * 0.40f, s * 0.86f);
                b.lineTo(s * 0.74f, s * 0.44f);
                b.lineTo(s * 0.52f, s * 0.44f);
                b.close();
                c.drawPath(b, fillPaint);
            } else if (DOWNLOAD.equals(type)) {
                c.drawLine(s * 0.50f, s * 0.18f, s * 0.50f, s * 0.62f, strokePaint);
                Path tip = new Path();
                tip.moveTo(s * 0.34f, s * 0.46f);
                tip.lineTo(s * 0.50f, s * 0.64f);
                tip.lineTo(s * 0.66f, s * 0.46f);
                c.drawPath(tip, strokePaint);
                c.drawLine(s * 0.22f, s * 0.78f, s * 0.78f, s * 0.78f, strokePaint);
            } else if (ZOOM.equals(type)) {
                // 4 corners
                c.drawLine(s * 0.20f, s * 0.36f, s * 0.20f, s * 0.20f, strokePaint);
                c.drawLine(s * 0.20f, s * 0.20f, s * 0.36f, s * 0.20f, strokePaint);
                c.drawLine(s * 0.64f, s * 0.20f, s * 0.80f, s * 0.20f, strokePaint);
                c.drawLine(s * 0.80f, s * 0.20f, s * 0.80f, s * 0.36f, strokePaint);
                c.drawLine(s * 0.20f, s * 0.64f, s * 0.20f, s * 0.80f, strokePaint);
                c.drawLine(s * 0.20f, s * 0.80f, s * 0.36f, s * 0.80f, strokePaint);
                c.drawLine(s * 0.64f, s * 0.80f, s * 0.80f, s * 0.80f, strokePaint);
                c.drawLine(s * 0.80f, s * 0.80f, s * 0.80f, s * 0.64f, strokePaint);
            } else if (PROFILE.equals(type)) {
                Paint avBg = new Paint(Paint.ANTI_ALIAS_FLAG);
                avBg.setStyle(Paint.Style.FILL);
                avBg.setColor(Color.parseColor("#E50914"));
                c.drawCircle(s * 0.50f, s * 0.50f, s * 0.44f, avBg);
                Paint avFg = new Paint(Paint.ANTI_ALIAS_FLAG);
                avFg.setStyle(Paint.Style.FILL);
                avFg.setColor(Color.WHITE);
                c.drawCircle(s * 0.50f, s * 0.38f, s * 0.16f, avFg);
                c.drawArc(new RectF(s * 0.24f, s * 0.56f, s * 0.76f, s * 0.94f), 180f, 180f, true, avFg);
            } else if (SETTINGS.equals(type)) {
                c.drawCircle(s * 0.50f, s * 0.50f, s * 0.16f, strokePaint);
                for (int i = 0; i < 8; i++) {
                    double ang = i * Math.PI / 4.0;
                    float x1 = (float) (s * 0.50f + Math.cos(ang) * s * 0.26f);
                    float y1 = (float) (s * 0.50f + Math.sin(ang) * s * 0.26f);
                    float x2 = (float) (s * 0.50f + Math.cos(ang) * s * 0.36f);
                    float y2 = (float) (s * 0.50f + Math.sin(ang) * s * 0.36f);
                    c.drawLine(x1, y1, x2, y2, strokePaint);
                }
            } else if (SEARCH.equals(type)) {
                c.drawCircle(s * 0.43f, s * 0.43f, s * 0.23f, strokePaint);
                c.drawLine(s * 0.60f, s * 0.60f, s * 0.80f, s * 0.80f, strokePaint);
            } else if (MIC.equals(type)) {
                c.drawRoundRect(new RectF(s * 0.37f, s * 0.16f, s * 0.63f, s * 0.56f), s * 0.13f, s * 0.13f, strokePaint);
                c.drawArc(new RectF(s * 0.26f, s * 0.30f, s * 0.74f, s * 0.68f), 0f, 180f, false, strokePaint);
                c.drawLine(s * 0.50f, s * 0.68f, s * 0.50f, s * 0.84f, strokePaint);
                c.drawLine(s * 0.34f, s * 0.84f, s * 0.66f, s * 0.84f, strokePaint);
            } else if (GLOBE.equals(type)) {
                c.drawCircle(s * 0.50f, s * 0.50f, s * 0.33f, strokePaint);
                c.drawOval(new RectF(s * 0.35f, s * 0.17f, s * 0.65f, s * 0.83f), strokePaint);
                c.drawLine(s * 0.18f, s * 0.50f, s * 0.82f, s * 0.50f, strokePaint);
            } else if (FOLDER.equals(type)) {
                Path p = new Path();
                p.moveTo(s * 0.16f, s * 0.28f);
                p.lineTo(s * 0.40f, s * 0.28f);
                p.lineTo(s * 0.48f, s * 0.36f);
                p.lineTo(s * 0.84f, s * 0.36f);
                p.lineTo(s * 0.84f, s * 0.76f);
                p.lineTo(s * 0.16f, s * 0.76f);
                p.close();
                c.drawPath(p, strokePaint);
            } else if (REFRESH.equals(type)) {
                c.drawArc(new RectF(s * 0.20f, s * 0.20f, s * 0.80f, s * 0.80f), -45f, 290f, false, strokePaint);
                Path tip = new Path();
                tip.moveTo(s * 0.66f, s * 0.22f);
                tip.lineTo(s * 0.82f, s * 0.22f);
                tip.lineTo(s * 0.78f, s * 0.38f);
                c.drawPath(tip, strokePaint);
            } else if (INFO.equals(type)) {
                c.drawCircle(s * 0.50f, s * 0.50f, s * 0.33f, strokePaint);
                c.drawCircle(s * 0.50f, s * 0.34f, s * 0.04f, fillPaint);
                c.drawLine(s * 0.50f, s * 0.46f, s * 0.50f, s * 0.68f, strokePaint);
            } else if (UPDATE.equals(type)) {
                c.drawLine(s * 0.50f, s * 0.76f, s * 0.50f, s * 0.26f, strokePaint);
                Path tip = new Path();
                tip.moveTo(s * 0.30f, s * 0.44f);
                tip.lineTo(s * 0.50f, s * 0.24f);
                tip.lineTo(s * 0.70f, s * 0.44f);
                c.drawPath(tip, strokePaint);
                c.drawLine(s * 0.24f, s * 0.82f, s * 0.76f, s * 0.82f, strokePaint);
            } else if (SIGNOUT.equals(type)) {
                Path door = new Path();
                door.moveTo(s * 0.52f, s * 0.20f);
                door.lineTo(s * 0.22f, s * 0.20f);
                door.lineTo(s * 0.22f, s * 0.80f);
                door.lineTo(s * 0.52f, s * 0.80f);
                c.drawPath(door, strokePaint);
                c.drawLine(s * 0.44f, s * 0.50f, s * 0.80f, s * 0.50f, strokePaint);
                Path tip = new Path();
                tip.moveTo(s * 0.66f, s * 0.36f);
                tip.lineTo(s * 0.80f, s * 0.50f);
                tip.lineTo(s * 0.66f, s * 0.64f);
                c.drawPath(tip, strokePaint);
            } else if (LOCK.equals(type)) {
                c.drawRoundRect(new RectF(s * 0.24f, s * 0.44f, s * 0.76f, s * 0.82f), s * 0.08f, s * 0.08f, strokePaint);
                c.drawArc(new RectF(s * 0.33f, s * 0.20f, s * 0.67f, s * 0.56f), 180f, 180f, false, strokePaint);
            } else if (TRASH.equals(type)) {
                c.drawLine(s * 0.20f, s * 0.28f, s * 0.80f, s * 0.28f, strokePaint);
                c.drawLine(s * 0.38f, s * 0.20f, s * 0.62f, s * 0.20f, strokePaint);
                Path bin = new Path();
                bin.moveTo(s * 0.26f, s * 0.28f);
                bin.lineTo(s * 0.32f, s * 0.82f);
                bin.lineTo(s * 0.68f, s * 0.82f);
                bin.lineTo(s * 0.74f, s * 0.28f);
                c.drawPath(bin, strokePaint);
            } else if (FILM.equals(type)) {
                c.drawRoundRect(new RectF(s * 0.16f, s * 0.24f, s * 0.84f, s * 0.76f), s * 0.08f, s * 0.08f, strokePaint);
                c.drawLine(s * 0.32f, s * 0.24f, s * 0.32f, s * 0.76f, strokePaint);
                c.drawLine(s * 0.68f, s * 0.24f, s * 0.68f, s * 0.76f, strokePaint);
                c.drawLine(s * 0.16f, s * 0.50f, s * 0.32f, s * 0.50f, strokePaint);
                c.drawLine(s * 0.68f, s * 0.50f, s * 0.84f, s * 0.50f, strokePaint);
            } else if (TV.equals(type)) {
                c.drawRoundRect(new RectF(s * 0.14f, s * 0.24f, s * 0.86f, s * 0.70f), s * 0.08f, s * 0.08f, strokePaint);
                c.drawLine(s * 0.34f, s * 0.80f, s * 0.66f, s * 0.80f, strokePaint);
                c.drawLine(s * 0.50f, s * 0.70f, s * 0.50f, s * 0.80f, strokePaint);
            } else if (CLOSE.equals(type)) {
                c.drawLine(s * 0.26f, s * 0.26f, s * 0.74f, s * 0.74f, strokePaint);
                c.drawLine(s * 0.74f, s * 0.26f, s * 0.26f, s * 0.74f, strokePaint);
            } else if (SPEED.equals(type)) {
                c.drawLine(s * 0.22f, s * 0.76f, s * 0.22f, s * 0.58f, strokePaint);
                c.drawLine(s * 0.41f, s * 0.76f, s * 0.41f, s * 0.44f, strokePaint);
                c.drawLine(s * 0.60f, s * 0.76f, s * 0.60f, s * 0.32f, strokePaint);
                c.drawLine(s * 0.79f, s * 0.76f, s * 0.79f, s * 0.20f, strokePaint);
            } else if (STORAGE.equals(type)) {
                c.drawRoundRect(new RectF(s * 0.18f, s * 0.24f, s * 0.82f, s * 0.76f), s * 0.08f, s * 0.08f, strokePaint);
                c.drawLine(s * 0.18f, s * 0.54f, s * 0.82f, s * 0.54f, strokePaint);
                c.drawCircle(s * 0.68f, s * 0.65f, s * 0.04f, fillPaint);
            } else if (USERS.equals(type)) {
                c.drawCircle(s * 0.40f, s * 0.36f, s * 0.12f, strokePaint);
                c.drawArc(new RectF(s * 0.20f, s * 0.52f, s * 0.60f, s * 0.82f), 180f, 180f, false, strokePaint);
                c.drawCircle(s * 0.68f, s * 0.40f, s * 0.10f, strokePaint);
                c.drawArc(new RectF(s * 0.54f, s * 0.54f, s * 0.84f, s * 0.80f), 200f, 160f, false, strokePaint);
            } else if (STAR.equals(type)) {
                Path st = new Path();
                for (int i = 0; i < 10; i++) {
                    double ang = -Math.PI / 2 + i * Math.PI / 5.0;
                    float rad = (i % 2 == 0) ? s * 0.36f : s * 0.16f;
                    float px = (float) (s * 0.50f + Math.cos(ang) * rad);
                    float py = (float) (s * 0.52f + Math.sin(ang) * rad);
                    if (i == 0) st.moveTo(px, py); else st.lineTo(px, py);
                }
                st.close();
                c.drawPath(st, fillPaint);
            }
            c.restore();
        }
    }
}
