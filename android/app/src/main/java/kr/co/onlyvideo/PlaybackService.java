package kr.co.onlyvideo;

import android.content.Intent;
import android.net.Uri;
import android.util.Base64;
import androidx.annotation.Nullable;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.Player;
import androidx.media3.common.ForwardingPlayer;
import androidx.media3.exoplayer.ExoPlayer;
import java.util.concurrent.CopyOnWriteArrayList;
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
    public static final String ACTION_QUEUE_STATE = "kr.co.onlyvideo.QUEUE_STATE";
    private ExoPlayer player;
    private MediaSession session;
    private QueueRoutingPlayer routingPlayer;
    private boolean queueHasNext;
    private boolean queueHasPrevious;
    private final CopyOnWriteArrayList<Player.Listener> sessionListeners = new CopyOnWriteArrayList<>();

    /**
     * The ExoPlayer contains only the current local file. Route system/lock-screen
     * next and previous commands back to the app-owned queue instead of asking
     * the single-item player to navigate an empty native playlist.
     */
    private final class QueueRoutingPlayer extends ForwardingPlayer {
        QueueRoutingPlayer(Player wrapped) { super(wrapped); }

        @Override public void seekToNext() {
            if (queueHasNext) BackgroundWebViewHolder.dispatch("next", 0);
        }
        @Override public void seekToNextMediaItem() {
            if (queueHasNext) BackgroundWebViewHolder.dispatch("next", 0);
        }
        @Override public void seekToPrevious() {
            if (queueHasPrevious) BackgroundWebViewHolder.dispatch("previous", 0);
        }
        @Override public void seekToPreviousMediaItem() {
            if (queueHasPrevious) BackgroundWebViewHolder.dispatch("previous", 0);
        }
        @Override public Player.Commands getAvailableCommands() {
            Player.Commands.Builder commands = super.getAvailableCommands().buildUpon();
            setCommand(commands, Player.COMMAND_SEEK_TO_NEXT, queueHasNext);
            setCommand(commands, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, queueHasNext);
            setCommand(commands, Player.COMMAND_SEEK_TO_PREVIOUS, queueHasPrevious);
            setCommand(commands, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM, queueHasPrevious);
            return commands.build();
        }
        @Override public void addListener(Player.Listener listener) {
            sessionListeners.add(listener);
            super.addListener(listener);
        }
        @Override public void removeListener(Player.Listener listener) {
            sessionListeners.remove(listener);
            super.removeListener(listener);
        }
        void notifyQueueCommandsChanged() {
            Player.Commands available = getAvailableCommands();
            for (Player.Listener listener : sessionListeners) {
                listener.onAvailableCommandsChanged(available);
            }
        }
    }

    private static void setCommand(Player.Commands.Builder commands, int command, boolean enabled) {
        if (enabled) commands.add(command); else commands.remove(command);
    }

    private void updateQueueNavigation(boolean hasNext, boolean hasPrevious) {
        if (queueHasNext == hasNext && queueHasPrevious == hasPrevious) return;
        queueHasNext = hasNext;
        queueHasPrevious = hasPrevious;
        if (routingPlayer != null) routingPlayer.notifyQueueCommandsChanged();
    }
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable progressTicker = new Runnable() {
        @Override public void run() {
            if (player == null || !player.isPlaying()) return;
            BackgroundWebViewHolder.dispatch("native-progress", player.getCurrentPosition());
            handler.postDelayed(this, 500);
        }
    };

    // Do not keep a 2 Hz main-thread ticker alive while playback is paused or idle.
    private void startProgressTicker() {
        stopProgressTicker();
        if (player != null && player.isPlaying()) {
            handler.post(progressTicker);
        }
    }

    private void stopProgressTicker() {
        handler.removeCallbacks(progressTicker);
    }

    @Override public void onCreate() {
        super.onCreate();
        player = new ExoPlayer.Builder(this).build();
        // Let Media3 request/release Android audio focus and pause/resume around other audio.
        player.setAudioAttributes(
                new AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                        .build(),
                true);
        routingPlayer = new QueueRoutingPlayer(player);
        session = new MediaSession.Builder(this, routingPlayer).build();
        player.addListener(new Player.Listener() {
            @Override public void onIsPlayingChanged(boolean isPlaying) {
                BackgroundWebViewHolder.dispatch(isPlaying ? "native-playing" : "native-paused", player.getCurrentPosition());
                if (isPlaying) startProgressTicker(); else stopProgressTicker();
            }
            @Override public void onPlaybackStateChanged(int state) {
                if (state == Player.STATE_ENDED) BackgroundWebViewHolder.dispatch("native-ended", player.getCurrentPosition());
            }
        });
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) return START_NOT_STICKY;
        String action = intent.getAction();
        if (ACTION_QUEUE_STATE.equals(action)) {
            updateQueueNavigation(
                    intent.getBooleanExtra("hasNext", false),
                    intent.getBooleanExtra("hasPrevious", false));
        } else if (ACTION_PLAY_DATA_URL.equals(action)) {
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
        sessionListeners.clear();
        routingPlayer = null;
        if (player != null) player.release();
        super.onDestroy();
    }
}
