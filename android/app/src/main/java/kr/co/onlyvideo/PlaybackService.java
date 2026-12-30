package kr.co.onlyvideo;

import android.content.Intent;
import android.net.Uri;
import android.util.Base64;
import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.Player;
import androidx.media3.common.PlaybackException;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.session.MediaSession;
import androidx.media3.session.MediaSessionService;
import android.os.Handler;
import android.os.Looper;
import java.io.File;

public class PlaybackService extends MediaSessionService {
    public static final String ACTION_PLAY_FILE = "kr.co.onlyvideo.PLAY_FILE";
    // Backward compatibility for the existing JavaScript bridge.
    public static final String ACTION_PLAY_DATA_URL = "kr.co.onlyvideo.PLAY_DATA_URL";
    public static final String ACTION_PAUSE = "kr.co.onlyvideo.PAUSE";
    public static final String ACTION_PLAY = "kr.co.onlyvideo.PLAY";
    public static final String ACTION_SEEK = "kr.co.onlyvideo.SEEK";
    public static final String ACTION_STOP = "kr.co.onlyvideo.STOP";
    private ExoPlayer player;
    private MediaSession session;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable progressTicker = new Runnable() {
        @Override public void run() {
            if (player != null && player.isPlaying()) {
                BackgroundWebViewHolder.dispatch("native-progress", player.getCurrentPosition());
            }
            handler.postDelayed(this, 500);
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        player = new ExoPlayer.Builder(this)
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                        .build(), true)
                .build();
        // Keep local-file playback active while the app is backgrounded and
        // request audio focus so other audio is handled by Android correctly.
        player.setWakeMode(C.WAKE_MODE_LOCAL);
        player.setHandleAudioBecomingNoisy(true);
        session = new MediaSession.Builder(this, player).build();
        player.addListener(new Player.Listener() {
            @Override public void onIsPlayingChanged(boolean isPlaying) {
                BackgroundWebViewHolder.dispatch(isPlaying ? "native-playing" : "native-paused", player.getCurrentPosition());
            }
            @Override public void onPlaybackStateChanged(int state) {
                if (state == Player.STATE_READY && player.getDuration() != C.TIME_UNSET) {
                    BackgroundWebViewHolder.dispatch("native-duration", Math.max(0, player.getDuration()));
                }
                if (state == Player.STATE_ENDED) BackgroundWebViewHolder.dispatch("native-ended", player.getCurrentPosition());
            }
            @Override public void onPlayerError(PlaybackException error) {
                // Forward the decoder/source reason so unsupported codecs and file-read
                // failures can be distinguished during real-device testing.
                String detail = "Playback error " + error.errorCode + (error.getMessage() == null
                        ? "" : ": " + error.getMessage());
                BackgroundWebViewHolder.dispatch("native-error", player.getCurrentPosition(), detail);
                player.pause();
            }
        });
        handler.post(progressTicker);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) return START_NOT_STICKY;
        String action = intent.getAction();
        if (ACTION_PLAY_DATA_URL.equals(action)) {
            String dataUrl = intent.getStringExtra("dataUrl");
            String title = intent.getStringExtra("title");
            String mime = intent.getStringExtra("mime");
            try {
                int comma = dataUrl == null ? -1 : dataUrl.indexOf(',');
                if (comma < 0) throw new IllegalArgumentException("Invalid audio data");
                byte[] bytes = Base64.decode(dataUrl.substring(comma + 1), Base64.DEFAULT);
                File file = new File(getCacheDir(), "current-media");
                java.io.FileOutputStream out = new java.io.FileOutputStream(file, false);
                try { out.write(bytes); out.flush(); out.getFD().sync(); } finally { out.close(); }
                MediaMetadata metadata = new MediaMetadata.Builder()
                        .setTitle(title == null ? "영상만" : title).build();
                MediaItem item = new MediaItem.Builder().setUri(Uri.fromFile(file))
                        .setMimeType(mime == null || mime.isEmpty() ? "audio/mpeg" : mime)
                        .setMediaMetadata(metadata).build();
                player.setMediaItem(item);
                player.prepare();
                player.play();
            } catch (Exception error) {
                BackgroundWebViewHolder.dispatch("native-error", 0);
                stopSelf();
            }
        } else if (ACTION_PLAY_FILE.equals(action)) {
            String path = intent.getStringExtra("path");
            String title = intent.getStringExtra("title");
            String artist = intent.getStringExtra("artist");
            String mime = intent.getStringExtra("mime");
            long startMs = Math.max(0, intent.getLongExtra("startMs", 0));
            try {
                File file = path == null ? null : new File(path);
                if (file == null || !file.isFile() || file.length() == 0) throw new IllegalArgumentException("Media file missing");
                MediaMetadata metadata = new MediaMetadata.Builder()
                        .setTitle(title == null ? "영상만" : title)
                        .setArtist(artist == null ? "" : artist)
                        .build();
                MediaItem item = new MediaItem.Builder()
                        .setUri(Uri.fromFile(file))
                        .setMimeType(mime == null || mime.isEmpty() ? "audio/mpeg" : mime)
                        .setMediaMetadata(metadata)
                        .build();
                player.setMediaItem(item, startMs);
                player.prepare();
                player.play();
            } catch (Exception error) {
                BackgroundWebViewHolder.dispatch("native-error", 0);
                stopSelf();
            }
        } else if (ACTION_PAUSE.equals(action)) {
            player.pause();
        } else if (ACTION_PLAY.equals(action)) {
            player.play();
        } else if (ACTION_SEEK.equals(action)) {
            player.seekTo(Math.max(0, intent.getLongExtra("positionMs", 0)));
        } else if (ACTION_STOP.equals(action)) {
            player.stop();
            player.clearMediaItems();
            stopSelf();
        }
        return super.onStartCommand(intent, flags, startId);
    }

    @Nullable @Override public MediaSession onGetSession(MediaSession.ControllerInfo controllerInfo) {
        return session;
    }

    @Override public void onDestroy() {
        handler.removeCallbacks(progressTicker);
        if (session != null) session.release();
        if (player != null) player.release();
        super.onDestroy();
    }
}
