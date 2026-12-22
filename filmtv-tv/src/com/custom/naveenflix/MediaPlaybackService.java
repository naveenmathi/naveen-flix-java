package com.custom.naveenflix;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.media.session.MediaSession;
import android.os.Build;
import android.os.IBinder;

public class MediaPlaybackService extends Service {
    public static final String ACTION_START = "com.custom.naveenflix.action.START";
    public static final String ACTION_UPDATE = "com.custom.naveenflix.action.UPDATE";
    public static final String ACTION_STOP = "com.custom.naveenflix.action.STOP";
    public static final String ACTION_PLAY_PAUSE = "com.custom.naveenflix.action.PLAY_PAUSE";
    public static final String ACTION_PREV = "com.custom.naveenflix.action.PREV";
    public static final String ACTION_NEXT = "com.custom.naveenflix.action.NEXT";
    private static final String CHANNEL_ID = "naveenflix_playback";
    private static final int NOTIF_ID = 2001;

    private MediaSession mediaSession;
    private String lastTitle = "NaveenFlix";
    private String lastEpTitle = "Playing in background";
    private boolean lastIsPlaying = true;

    public interface PlaybackControlListener {
        void onPlayPause();
        void onPrev();
        void onNext();
        void onStop();
    }

    private static PlaybackControlListener sListener;
    private static volatile boolean sRunning = false;

    public static void setListener(PlaybackControlListener listener) {
        sListener = listener;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            mediaSession = new MediaSession(this, "NaveenFlixSession");
            mediaSession.setActive(true);
            mediaSession.setCallback(new MediaSession.Callback() {
                @Override public void onPlay() { if (sListener != null) sListener.onPlayPause(); }
                @Override public void onPause() { if (sListener != null) sListener.onPlayPause(); }
                @Override public void onSkipToPrevious() { if (sListener != null) sListener.onPrev(); }
                @Override public void onSkipToNext() { if (sListener != null) sListener.onNext(); }
                @Override public void onStop() { if (sListener != null) sListener.onStop(); }
            });
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) return START_NOT_STICKY;
        String action = intent.getAction();
        if (ACTION_STOP.equals(action)) {
            sRunning = false;
            if (sListener != null) sListener.onStop();
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        } else if (ACTION_PLAY_PAUSE.equals(action)) {
            if (sListener != null) sListener.onPlayPause();
            lastIsPlaying = !lastIsPlaying;
            showNotification(lastTitle, lastEpTitle, lastIsPlaying);
        } else if (ACTION_PREV.equals(action)) {
            if (sListener != null) sListener.onPrev();
        } else if (ACTION_NEXT.equals(action)) {
            if (sListener != null) sListener.onNext();
        } else if (ACTION_UPDATE.equals(action)) {
            if (!sRunning) {
                stopSelf();
                return START_NOT_STICKY;
            }
            String title = intent.getStringExtra("title");
            String epTitle = intent.getStringExtra("ep_title");
            if (title != null) lastTitle = title;
            if (epTitle != null) lastEpTitle = epTitle;
            lastIsPlaying = intent.getBooleanExtra("is_playing", lastIsPlaying);
            showNotification(lastTitle, lastEpTitle, lastIsPlaying);
        } else if (ACTION_START.equals(action)) {
            sRunning = true;
            String title = intent.getStringExtra("title");
            String epTitle = intent.getStringExtra("ep_title");
            if (title != null) lastTitle = title;
            if (epTitle != null) lastEpTitle = epTitle;
            lastIsPlaying = intent.getBooleanExtra("is_playing", true);
            showNotification(lastTitle, lastEpTitle, lastIsPlaying);
        }
        return START_NOT_STICKY;
    }

    private void showNotification(String title, String epTitle, boolean isPlaying) {
        PendingIntent piContent = PendingIntent.getActivity(this, 0,
                new Intent(this, PlayerActivity.class).setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));

        PendingIntent piPrev = PendingIntent.getService(this, 1,
                new Intent(this, MediaPlaybackService.class).setAction(ACTION_PREV),
                PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));

        PendingIntent piPlay = PendingIntent.getService(this, 2,
                new Intent(this, MediaPlaybackService.class).setAction(ACTION_PLAY_PAUSE),
                PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));

        PendingIntent piNext = PendingIntent.getService(this, 3,
                new Intent(this, MediaPlaybackService.class).setAction(ACTION_NEXT),
                PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));

        PendingIntent piStop = PendingIntent.getService(this, 4,
                new Intent(this, MediaPlaybackService.class).setAction(ACTION_STOP),
                PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));

        Notification.Builder nb;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nb = new Notification.Builder(this, CHANNEL_ID);
        } else {
            nb = new Notification.Builder(this);
        }

        nb.setContentTitle(title != null ? title : "NaveenFlix")
          .setContentText(epTitle != null ? epTitle : "Playing in background")
          .setSmallIcon(R.mipmap.ic_launcher)
          .setContentIntent(piContent)
          .setOngoing(isPlaying)
          .setVisibility(Notification.VISIBILITY_PUBLIC);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP && mediaSession != null) {
            android.media.session.PlaybackState.Builder ps = new android.media.session.PlaybackState.Builder()
                    .setActions(android.media.session.PlaybackState.ACTION_PLAY
                            | android.media.session.PlaybackState.ACTION_PAUSE
                            | android.media.session.PlaybackState.ACTION_PLAY_PAUSE
                            | android.media.session.PlaybackState.ACTION_SKIP_TO_NEXT
                            | android.media.session.PlaybackState.ACTION_SKIP_TO_PREVIOUS
                            | android.media.session.PlaybackState.ACTION_STOP)
                    .setState(isPlaying ? android.media.session.PlaybackState.STATE_PLAYING
                                    : android.media.session.PlaybackState.STATE_PAUSED,
                            android.media.session.PlaybackState.PLAYBACK_POSITION_UNKNOWN,
                            isPlaying ? 1.0f : 0f);
            mediaSession.setPlaybackState(ps.build());

            Notification.MediaStyle style = new Notification.MediaStyle();
            style.setMediaSession(mediaSession.getSessionToken());
            style.setShowActionsInCompactView(0, 1, 2);
            nb.setStyle(style);

            nb.addAction(android.R.drawable.ic_media_previous, "Prev", piPrev);
            nb.addAction(isPlaying ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play, isPlaying ? "Pause" : "Play", piPlay);
            nb.addAction(android.R.drawable.ic_media_next, "Next", piNext);
            nb.addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", piStop);
        }

        startForeground(NOTIF_ID, nb.build());
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "Background Playback", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("Controls for background audio playback");
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        sRunning = false;
        if (mediaSession != null) {
            mediaSession.release();
            mediaSession = null;
        }
        sListener = null;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
