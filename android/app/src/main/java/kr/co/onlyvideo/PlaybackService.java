package kr.co.onlyvideo;

import android.content.Intent;
import android.net.Uri;
import android.util.Base64;
import androidx.annotation.Nullable;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.session.MediaSession;
import androidx.media3.session.MediaSessionService;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

public class PlaybackService extends MediaSessionService {
    public static final String ACTION_PLAY_DATA_URL = "kr.co.onlyvideo.PLAY_DATA_URL";
    public static final String ACTION_PAUSE = "kr.co.onlyvideo.PAUSE";
    public static final String ACTION_PLAY = "kr.co.onlyvideo.PLAY";
    private ExoPlayer player;
    private MediaSession session;

    @Override public void onCreate() {
        super.onCreate();
        player = new ExoPlayer.Builder(this).build();
        session = new MediaSession.Builder(this, player).build();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_PLAY_DATA_URL.equals(intent.getAction())) {
            String dataUrl = intent.getStringExtra("dataUrl");
            String title = intent.getStringExtra("title");
            try {
                int comma = dataUrl == null ? -1 : dataUrl.indexOf(',');
                if (comma < 0) throw new IllegalArgumentException("Invalid audio data");
                byte[] bytes = Base64.decode(dataUrl.substring(comma + 1), Base64.DEFAULT);
                File file = new File(getCacheDir(), "current-media");
                try (FileOutputStream out = new FileOutputStream(file)) { out.write(bytes); }
                MediaMetadata metadata = new MediaMetadata.Builder().setTitle(title == null ? "영상만" : title).build();
                player.setMediaItem(new MediaItem.Builder().setUri(Uri.fromFile(file)).setMediaMetadata(metadata).build());
                player.prepare();
                player.play();
            } catch (Exception e) {
                stopSelf();
            }
        } else if (intent != null && ACTION_PAUSE.equals(intent.getAction())) {
            player.pause();
        } else if (intent != null && ACTION_PLAY.equals(intent.getAction())) {
            player.play();
        }
        return super.onStartCommand(intent, flags, startId);
    }

    @Nullable @Override public MediaSession onGetSession(MediaSession.ControllerInfo controllerInfo) {
        return session;
    }

    @Override public void onDestroy() {
        if (session != null) session.release();
        if (player != null) player.release();
        super.onDestroy();
    }
}
