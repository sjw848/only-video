package kr.co.onlyvideo;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.IntentFilter;
import android.media.AudioManager;
import android.graphics.BitmapFactory;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

public class WebPlaybackService extends Service {
    public static final String ACTION_UPDATE = "kr.co.onlyvideo.WEB_PLAYBACK_UPDATE";
    public static final String ACTION_CONTROL = "kr.co.onlyvideo.WEB_PLAYBACK_CONTROL";
    private static final String CHANNEL_ID = "only_video_playback";
    private static final int NOTIFICATION_ID = 42;

    private MediaSession mediaSession;
    private PowerManager.WakeLock wakeLock;
    private String title = "영상만";
    private String artist = "";
    private String artwork = "";
    private boolean playing;
    private long durationMs;
    private long positionMs;
    private BroadcastReceiver noisyReceiver;

    @Override public void onCreate() {
        super.onCreate();
        createChannel();
        mediaSession = new MediaSession(this, "OnlyVideoWebPlayback");
        mediaSession.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS
                | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
        mediaSession.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { BackgroundWebViewHolder.dispatch("play", 0); }
            @Override public void onPause() { BackgroundWebViewHolder.dispatch("pause", 0); }
            @Override public void onSkipToNext() { BackgroundWebViewHolder.dispatch("next", 0); }
            @Override public void onSkipToPrevious() { BackgroundWebViewHolder.dispatch("previous", 0); }
            @Override public void onSeekTo(long pos) { BackgroundWebViewHolder.dispatch("seek", pos); }
        });
        Intent open = new Intent(this, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent content = PendingIntent.getActivity(this, 1, open, pendingFlags());
        mediaSession.setSessionActivity(content);
        noisyReceiver = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                if (AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(intent.getAction()) && playing) {
                    playing = false;
                    BackgroundWebViewHolder.dispatch("pause", 0);
                    updateSession();
                    try { startForeground(NOTIFICATION_ID, buildNotification()); } catch (Exception ignored) {}
                }
            }
        };
        IntentFilter noisyFilter = new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(noisyReceiver, noisyFilter, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(noisyReceiver, noisyFilter);

        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "OnlyVideo:WebPlayback");
        wakeLock.setReferenceCounted(false);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) return START_NOT_STICKY;
        if (ACTION_CONTROL.equals(intent.getAction())) {
            String action = intent.getStringExtra("action");
            if (action != null) BackgroundWebViewHolder.dispatch(action, 0);
            return START_NOT_STICKY;
        }
        if (!ACTION_UPDATE.equals(intent.getAction())) return START_NOT_STICKY;

        boolean active = intent.getBooleanExtra("active", false);
        if (!active) {
            BackgroundWebViewHolder.setActivePlayback(false);
            if (wakeLock.isHeld()) wakeLock.release();
            mediaSession.setActive(false);
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }

        title = value(intent.getStringExtra("title"), "영상만");
        artist = value(intent.getStringExtra("artist"), "");
        artwork = value(intent.getStringExtra("artwork"), "");
        playing = intent.getBooleanExtra("playing", false);
        durationMs = Math.max(0, intent.getLongExtra("duration", 0));
        positionMs = Math.max(0, intent.getLongExtra("position", 0));
        BackgroundWebViewHolder.setActivePlayback(true);

        updateSession();
        updateWakeLock();
        startForeground(NOTIFICATION_ID, buildNotification());
        return START_NOT_STICKY;
    }

    private void updateSession() {
        MediaMetadata.Builder metadata = new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, artist)
                .putString(MediaMetadata.METADATA_KEY_ALBUM, "영상만")
                .putLong(MediaMetadata.METADATA_KEY_DURATION, durationMs);
        if (!artwork.isEmpty()) {
            try { metadata.putString(MediaMetadata.METADATA_KEY_ART_URI, artwork); } catch (Exception ignored) {}
        }
        mediaSession.setMetadata(metadata.build());

        long actions = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SKIP_TO_NEXT
                | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_SEEK_TO;
        PlaybackState state = new PlaybackState.Builder()
                .setActions(actions)
                .setState(playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED,
                        positionMs, 1f)
                .build();
        mediaSession.setPlaybackState(state);
        mediaSession.setActive(true);
    }

    private Notification buildNotification() {
        PendingIntent previous = controlIntent("previous", 2);
        PendingIntent playPause = controlIntent(playing ? "pause" : "play", 3);
        PendingIntent next = controlIntent("next", 4);
        Notification.Builder builder = new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle(title)
                .setContentText(artist.isEmpty() ? "영상만에서 재생 중" : artist)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setCategory(Notification.CATEGORY_TRANSPORT)
                .setOngoing(playing)
                .setShowWhen(false)
                .setContentIntent(mediaSession.getController().getSessionActivity())
                .addAction(new Notification.Action.Builder(android.R.drawable.ic_media_previous, "이전", previous).build())
                .addAction(new Notification.Action.Builder(
                        playing ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play,
                        playing ? "일시정지" : "재생", playPause).build())
                .addAction(new Notification.Action.Builder(android.R.drawable.ic_media_next, "다음", next).build())
                .setStyle(new Notification.MediaStyle()
                        .setMediaSession(mediaSession.getSessionToken())
                        .setShowActionsInCompactView(0, 1, 2));
        return builder.build();
    }

    private PendingIntent controlIntent(String action, int requestCode) {
        Intent intent = new Intent(this, WebPlaybackService.class);
        intent.setAction(ACTION_CONTROL);
        intent.putExtra("action", action);
        return PendingIntent.getService(this, requestCode, intent, pendingFlags());
    }

    private int pendingFlags() {
        return Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
                : PendingIntent.FLAG_UPDATE_CURRENT;
    }

    private void updateWakeLock() {
        if (playing && !wakeLock.isHeld()) wakeLock.acquire();
        else if (!playing && wakeLock.isHeld()) wakeLock.release();
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(CHANNEL_ID,
                    "영상만 재생", NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("영상만의 백그라운드 미디어 제어");
            NotificationManager manager = getSystemService(NotificationManager.class);
            manager.createNotificationChannel(channel);
        }
    }

    private String value(String text, String fallback) {
        return text == null || text.isEmpty() ? fallback : text;
    }

    @Override public void onDestroy() {
        if (noisyReceiver != null) {
            try { unregisterReceiver(noisyReceiver); } catch (Exception ignored) {}
            noisyReceiver = null;
        }
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        if (mediaSession != null) {
            mediaSession.setActive(false);
            mediaSession.release();
        }
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
