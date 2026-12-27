package kr.co.onlyvideo;

import android.app.Activity;
import android.app.PictureInPictureParams;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.util.Rational;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.view.ViewGroup;

public class MainActivity extends Activity {
    private WebView webView;
    private boolean videoMode = false;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        webView = BackgroundWebViewHolder.obtain(this);
        if (webView.getParent() instanceof ViewGroup) {
            ((ViewGroup) webView.getParent()).removeView(webView);
        }
        setContentView(webView);
        if (!webView.getSettings().getJavaScriptEnabled()) {
            WebSettings settings = webView.getSettings();
            settings.setJavaScriptEnabled(true);
            settings.setDomStorageEnabled(true);
            settings.setMediaPlaybackRequiresUserGesture(false);
            settings.setAllowFileAccess(false);
            settings.setAllowContentAccess(true);
            webView.setWebChromeClient(new WebChromeClient());
            webView.setWebViewClient(new WebViewClient());
            webView.loadUrl("https://sjw848.github.io/only-video/");
        }
        webView.addJavascriptInterface(new NativeBridge(), "OnlyVideoNative");
    }

    public class NativeBridge {
        @JavascriptInterface public void updatePlayback(boolean active, boolean playing,
                String title, String artist, String artwork, long duration, long position) {
            Intent intent = new Intent(MainActivity.this, WebPlaybackService.class);
            intent.setAction(WebPlaybackService.ACTION_UPDATE);
            intent.putExtra("active", active);
            intent.putExtra("playing", playing);
            intent.putExtra("title", title);
            intent.putExtra("artist", artist);
            intent.putExtra("artwork", artwork);
            intent.putExtra("duration", duration);
            intent.putExtra("position", position);
            if (active) {
                // Mark the WebView for retention immediately. Do not wait for the
                // service's onStartCommand: Activity.onDestroy can run first.
                BackgroundWebViewHolder.setActivePlayback(true);
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent);
                else startService(intent);
            } else {
                BackgroundWebViewHolder.setActivePlayback(false);
                stopService(new Intent(MainActivity.this, WebPlaybackService.class));
            }
        }

        @JavascriptInterface public void playLocalAudio(String dataUrl, String title, String mime) {
            Intent i = new Intent(MainActivity.this, PlaybackService.class);
            i.setAction(PlaybackService.ACTION_PLAY_DATA_URL);
            i.putExtra("dataUrl", dataUrl);
            i.putExtra("title", title);
            i.putExtra("mime", mime);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
        }
        @JavascriptInterface public void pause() {
            startService(new Intent(MainActivity.this, PlaybackService.class).setAction(PlaybackService.ACTION_PAUSE));
        }
        @JavascriptInterface public void play() {
            startService(new Intent(MainActivity.this, PlaybackService.class).setAction(PlaybackService.ACTION_PLAY));
        }
        @JavascriptInterface public void setVideoMode(boolean enabled) { videoMode = enabled; }
        @JavascriptInterface public void enterPip() {
            runOnUiThread(() -> {
                if (Build.VERSION.SDK_INT >= 26 && videoMode && getPackageManager().hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
                    enterPictureInPictureMode(new PictureInPictureParams.Builder().setAspectRatio(new Rational(16, 9)).build());
                }
            });
        }
    }

    @Override public void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (Build.VERSION.SDK_INT >= 26 && videoMode) {
            enterPictureInPictureMode(new PictureInPictureParams.Builder().setAspectRatio(new Rational(16, 9)).build());
        }
    }

    @Override public void onBackPressed() {
        if (webView != null && webView.canGoBack()) webView.goBack(); else super.onBackPressed();
    }

    @Override protected void onDestroy() {
        boolean preserve = BackgroundWebViewHolder.shouldPreserve();
        // Keep the native media-control bridge attached while the WebView is retained.
        // Removing it here prevents notification/lock-screen actions from reaching JS.
        if (!preserve && webView != null) {
            webView.removeJavascriptInterface("OnlyVideoNative");
        }
        BackgroundWebViewHolder.release(this, preserve);
        super.onDestroy();
    }
}
