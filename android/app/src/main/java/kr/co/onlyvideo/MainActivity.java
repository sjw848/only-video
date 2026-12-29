package kr.co.onlyvideo;

import android.app.Activity;
import android.app.PictureInPictureParams;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.Context;
import android.content.ContentValues;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Environment;
import android.os.Bundle;
import android.util.Rational;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.WebResourceRequest;
import android.webkit.ValueCallback;
import android.net.Uri;
import android.provider.MediaStore;
import android.util.Base64;
import android.view.ViewGroup;
import java.io.OutputStream;
import java.io.IOException;
import java.io.File;
import java.util.concurrent.TimeUnit;
import androidx.documentfile.provider.DocumentFile;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.PeriodicWorkRequest;
import androidx.work.OneTimeWorkRequest;
import androidx.work.WorkManager;

public class MainActivity extends Activity {
    private WebView webView;
    private boolean videoMode = false;
    private volatile boolean videoPlaying = false;
    private static final int REQUEST_FILE_CHOOSER = 9101;
    private static final int REQUEST_BACKUP_CREATE = 9102;
    private static final int REQUEST_AUTO_BACKUP_FOLDER = 9103;
    private static final int REQUEST_EXPORT_CREATE = 9104;
    private static final String AUTO_BACKUP_PREFS = "only_video_auto_backup";
    private static final String AUTO_BACKUP_WORK = "only-video-auto-backup";
    private ValueCallback<Uri[]> fileChooserCallback;
    private volatile OutputStream backupOutput;
    private volatile OutputStream exportOutput;
    private volatile Uri exportUri;
    private volatile String backupWriteError;
    private volatile java.io.FileOutputStream autoSnapshotOutput;
    private volatile boolean autoSnapshotError;
    private volatile java.io.FileOutputStream localMediaOutput;
    private volatile File localMediaFile;
    private volatile String localMediaTitle = "영상만", localMediaArtist = "", localMediaMime = "audio/mpeg";
    private volatile long localMediaStartMs;
    private volatile boolean localMediaError;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        webView = BackgroundWebViewHolder.obtain(this);
        if (webView.getParent() instanceof ViewGroup) {
            ((ViewGroup) webView.getParent()).removeView(webView);
        }
        setContentView(webView);
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(true);
        settings.setSupportMultipleWindows(false);
        webView.setWebViewClient(new WebViewClient() {
            private boolean isAppPage(Uri uri) {
                return uri != null && "sjw848.github.io".equalsIgnoreCase(uri.getHost())
                        && uri.getPath() != null && uri.getPath().startsWith("/only-video");
            }
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                if (isAppPage(uri)) return false;
                view.evaluateJavascript("window.__onlyVideoExternalBlocked&&window.__onlyVideoExternalBlocked()", null);
                return true;
            }
            @Override public boolean shouldOverrideUrlLoading(WebView view, String url) {
                Uri uri = Uri.parse(url);
                if (isAppPage(uri)) return false;
                view.evaluateJavascript("window.__onlyVideoExternalBlocked&&window.__onlyVideoExternalBlocked()", null);
                return true;
            }
        });
        if (webView.getUrl() == null) webView.loadUrl("https://sjw848.github.io/only-video/");
        // The WebView can survive Activity recreation, so attach the chooser to the current Activity every time.
        webView.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onCreateWindow(WebView view, boolean isDialog, boolean isUserGesture, android.os.Message resultMsg) {
                return false;
            }
            @Override public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback,
                    FileChooserParams params) {
                if (fileChooserCallback != null) fileChooserCallback.onReceiveValue(null);
                fileChooserCallback = callback;
                try {
                    Intent pick = params.createIntent();
                    startActivityForResult(pick, REQUEST_FILE_CHOOSER);
                    return true;
                } catch (Exception error) {
                    fileChooserCallback = null;
                    callback.onReceiveValue(null);
                    return false;
                }
            }
        });
        webView.addJavascriptInterface(new NativeBridge(), "OnlyVideoNative");
        // Android 13+ requires runtime notification permission for visible media controls.
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] { "android.permission.POST_NOTIFICATIONS" }, 9105);
        }
    }

    public class NativeBridge {
        @JavascriptInterface public void beginExportSave(String filename, String mime) {
            runOnUiThread(() -> {
                try {
                    exportOutput = null;
                    exportUri = null;
                    String contentType = mime == null || mime.isEmpty()
                            ? "application/octet-stream" : mime;
                    if (Build.VERSION.SDK_INT >= 29) {
                        ContentValues values = new ContentValues();
                        values.put(MediaStore.MediaColumns.DISPLAY_NAME, filename);
                        values.put(MediaStore.MediaColumns.MIME_TYPE, contentType);
                        values.put(MediaStore.MediaColumns.RELATIVE_PATH,
                                Environment.DIRECTORY_DOWNLOADS + "/OnlyVideo");
                        values.put(MediaStore.MediaColumns.IS_PENDING, 1);
                        exportUri = getContentResolver().insert(
                                MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                        if (exportUri == null) throw new IOException("다운로드 파일을 만들지 못했습니다.");
                        exportOutput = getContentResolver().openOutputStream(exportUri, "w");
                        if (exportOutput == null) throw new IOException("다운로드 파일을 열지 못했습니다.");
                        notifyExportPicker(true);
                        return;
                    }
                    Intent create = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                    create.addCategory(Intent.CATEGORY_OPENABLE);
                    create.setType(contentType);
                    create.putExtra(Intent.EXTRA_TITLE, filename);
                    startActivityForResult(create, REQUEST_EXPORT_CREATE);
                } catch (Exception error) {
                    if (exportUri != null) {
                        try { getContentResolver().delete(exportUri, null, null); } catch (Exception ignored) {}
                    }
                    exportUri = null;
                    exportOutput = null;
                    notifyExportPicker(false);
                }
            });
        }

        @JavascriptInterface public synchronized boolean writeExportChunk(String encoded) {
            if (exportOutput == null) return false;
            try { exportOutput.write(Base64.decode(encoded, Base64.DEFAULT)); return true; }
            catch (Exception error) {
                try { exportOutput.close(); } catch (Exception ignored) {}
                exportOutput = null;
                return false;
            }
        }

        @JavascriptInterface public synchronized void finishExportSave(boolean requestedSuccess) {
            boolean success = requestedSuccess && exportOutput != null;
            try {
                if (exportOutput != null) exportOutput.close();
            } catch (Exception error) {
                success = false;
            }
            exportOutput = null;
            if (exportUri != null) {
                try {
                    if (success && Build.VERSION.SDK_INT >= 29) {
                        ContentValues values = new ContentValues();
                        values.put(MediaStore.MediaColumns.IS_PENDING, 0);
                        success = getContentResolver().update(exportUri, values, null, null) > 0;
                    }
                    if (!success) getContentResolver().delete(exportUri, null, null);
                } catch (Exception error) {
                    success = false;
                    try { getContentResolver().delete(exportUri, null, null); } catch (Exception ignored) {}
                }
                exportUri = null;
            }
            notifyExportFinished(success);
        }

        @JavascriptInterface public void beginBackupSave(String filename) {
            runOnUiThread(() -> {
                try {
                    backupOutput = null;
                    backupWriteError = null;
                    Intent create = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                    create.addCategory(Intent.CATEGORY_OPENABLE);
                    create.setType("application/octet-stream");
                    create.putExtra(Intent.EXTRA_TITLE, filename);
                    startActivityForResult(create, REQUEST_BACKUP_CREATE);
                } catch (Exception error) {
                    notifyBackupPicker(false);
                }
            });
        }

        @JavascriptInterface public synchronized boolean writeBackupChunk(String encoded) {
            if (backupOutput == null || backupWriteError != null) return false;
            try {
                backupOutput.write(Base64.decode(encoded, Base64.DEFAULT));
                return true;
            } catch (Exception error) {
                backupWriteError = error.getMessage();
                try { backupOutput.close(); } catch (Exception ignored) {}
                backupOutput = null;
                return false;
            }
        }

        @JavascriptInterface public synchronized void finishBackupSave() {
            boolean success = backupOutput != null && backupWriteError == null;
            try {
                if (backupOutput != null) backupOutput.close();
            } catch (IOException error) {
                success = false;
                backupWriteError = error.getMessage();
            }
            backupOutput = null;
            final boolean result = success;
            runOnUiThread(() -> {
                if (webView != null) webView.evaluateJavascript(
                        "window.__onlyVideoBackupFinished && window.__onlyVideoBackupFinished(" + result + ")", null);
            });
        }


        @JavascriptInterface public void selectAutomaticBackupFolder() {
            runOnUiThread(() -> {
                try {
                    Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
                    pick.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                            | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                    startActivityForResult(pick, REQUEST_AUTO_BACKUP_FOLDER);
                } catch (Exception error) { notifyAutoBackupFolder(false); }
            });
        }

        @JavascriptInterface public synchronized boolean beginAutomaticBackupSnapshot() {
            try {
                if (autoSnapshotOutput != null) autoSnapshotOutput.close();
                File dir = new File(getFilesDir(), "automatic-backup");
                if (!dir.exists() && !dir.mkdirs()) return false;
                File temp = new File(dir, "snapshot.tmp");
                autoSnapshotOutput = new java.io.FileOutputStream(temp, false);
                autoSnapshotError = false;
                return true;
            } catch (Exception error) { autoSnapshotOutput = null; autoSnapshotError = true; return false; }
        }

        @JavascriptInterface public synchronized boolean writeAutomaticBackupSnapshotChunk(String encoded) {
            if (autoSnapshotOutput == null || autoSnapshotError) return false;
            try { autoSnapshotOutput.write(Base64.decode(encoded, Base64.DEFAULT)); return true; }
            catch (Exception error) { autoSnapshotError = true; try { autoSnapshotOutput.close(); } catch (Exception ignored) {} autoSnapshotOutput = null; return false; }
        }

        @JavascriptInterface public synchronized boolean finishAutomaticBackupSnapshot() {
            if (autoSnapshotOutput == null || autoSnapshotError) return false;
            try {
                autoSnapshotOutput.flush(); autoSnapshotOutput.getFD().sync(); autoSnapshotOutput.close(); autoSnapshotOutput = null;
                File dir = new File(getFilesDir(), "automatic-backup");
                File temp = new File(dir, "snapshot.tmp"), ready = new File(dir, "snapshot.json");
                if (ready.exists() && !ready.delete()) return false;
                boolean saved = temp.renameTo(ready);
                if (saved) {
                    SharedPreferences prefs = getSharedPreferences(AUTO_BACKUP_PREFS, MODE_PRIVATE);
                    if (prefs.getBoolean("run_initial", false)) {
                        prefs.edit().putBoolean("run_initial", false).apply();
                        WorkManager.getInstance(MainActivity.this).enqueueUniqueWork("only-video-auto-backup-initial", androidx.work.ExistingWorkPolicy.REPLACE, new OneTimeWorkRequest.Builder(AutomaticBackupWorker.class).build());
                    }
                }
                return saved;
            } catch (Exception error) { try { if (autoSnapshotOutput != null) autoSnapshotOutput.close(); } catch (Exception ignored) {} autoSnapshotOutput = null; return false; }
        }

        @JavascriptInterface public void disableAutomaticBackup() {
            WorkManager.getInstance(MainActivity.this).cancelUniqueWork(AUTO_BACKUP_WORK);
            getSharedPreferences(AUTO_BACKUP_PREFS, MODE_PRIVATE).edit().remove("tree_uri").apply();
            runOnUiThread(() -> notifyAutoBackupStatus("자동 백업이 꺼졌습니다."));
        }

        @JavascriptInterface public void getAutomaticBackupStatus() {
            SharedPreferences prefs = getSharedPreferences(AUTO_BACKUP_PREFS, MODE_PRIVATE);
            String uri = prefs.getString("tree_uri", null);
            String status = uri == null ? "자동 백업 폴더가 설정되지 않았습니다." :
                    "자동 백업 사용 중 · 매일 1회 실행 (최근 백업: " + prefs.getString("last_backup", "아직 없음") + ")";
            runOnUiThread(() -> notifyAutoBackupStatus(status));
        }

        @JavascriptInterface public void updatePlayback(boolean active, boolean playing,
                String title, String artist, String artwork, long duration, long position) {
            videoPlaying = active && playing && videoMode;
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

        @JavascriptInterface public synchronized boolean beginLocalMedia(String title, String artist, String mime, long startMs) {
            try {
                if (localMediaOutput != null) localMediaOutput.close();
                File dir = new File(getCacheDir(), "native-media");
                if (!dir.exists() && !dir.mkdirs()) return false;
                localMediaFile = new File(dir, "current-audio");
                localMediaOutput = new java.io.FileOutputStream(localMediaFile, false);
                localMediaTitle = title == null ? "영상만" : title;
                localMediaArtist = artist == null ? "" : artist;
                localMediaMime = mime == null ? "audio/mpeg" : mime;
                localMediaStartMs = Math.max(0, startMs);
                localMediaError = false;
                return true;
            } catch (Exception error) {
                localMediaOutput = null;
                localMediaError = true;
                return false;
            }
        }

        @JavascriptInterface public synchronized boolean writeLocalMediaChunk(String encoded) {
            if (localMediaOutput == null || localMediaError) return false;
            try {
                localMediaOutput.write(Base64.decode(encoded, Base64.DEFAULT));
                return true;
            } catch (Exception error) {
                localMediaError = true;
                try { localMediaOutput.close(); } catch (Exception ignored) {}
                localMediaOutput = null;
                return false;
            }
        }

        @JavascriptInterface public synchronized boolean finishLocalMedia() {
            if (localMediaOutput == null || localMediaError || localMediaFile == null) return false;
            try {
                localMediaOutput.flush();
                localMediaOutput.getFD().sync();
                localMediaOutput.close();
                localMediaOutput = null;
                Intent intent = new Intent(MainActivity.this, PlaybackService.class);
                intent.setAction(PlaybackService.ACTION_PLAY_FILE);
                intent.putExtra("path", localMediaFile.getAbsolutePath());
                intent.putExtra("title", localMediaTitle);
                intent.putExtra("artist", localMediaArtist);
                intent.putExtra("mime", localMediaMime);
                intent.putExtra("startMs", localMediaStartMs);
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent); else startService(intent);
                if (localMediaMime != null && localMediaMime.startsWith("video/")) {
                    Intent video = new Intent(MainActivity.this, NativeVideoActivity.class);
                    video.putExtra("title", localMediaTitle);
                    video.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
                    runOnUiThread(() -> startActivity(video));
                }
                return true;
            } catch (Exception error) {
                try { if (localMediaOutput != null) localMediaOutput.close(); } catch (Exception ignored) {}
                localMediaOutput = null;
                return false;
            }
        }

        @JavascriptInterface public synchronized void cancelLocalMedia() {
            try {
                if (localMediaOutput != null) localMediaOutput.close();
            } catch (Exception ignored) {}
            localMediaOutput = null;
            if (localMediaFile != null && localMediaFile.exists()) localMediaFile.delete();
            localMediaFile = null;
            localMediaError = false;
        }

        @JavascriptInterface public void controlLocalMedia(String action) {
            Intent intent = new Intent(MainActivity.this, PlaybackService.class);
            if ("pause".equals(action)) intent.setAction(PlaybackService.ACTION_PAUSE);
            else if ("play".equals(action)) intent.setAction(PlaybackService.ACTION_PLAY);
            else if ("stop".equals(action)) intent.setAction(PlaybackService.ACTION_STOP);
            else return;
            startService(intent);
        }

        @JavascriptInterface public void seekLocalMedia(long positionMs) {
            Intent intent = new Intent(MainActivity.this, PlaybackService.class);
            intent.setAction(PlaybackService.ACTION_SEEK);
            intent.putExtra("positionMs", Math.max(0, positionMs));
            startService(intent);
        }

        @JavascriptInterface public void setBackgroundPlaybackActive(boolean active) {
            BackgroundWebViewHolder.setActivePlayback(active);
        }

        @JavascriptInterface public void updateLocalQueueNavigation(boolean hasNext, boolean hasPrevious) {
            Intent intent = new Intent(MainActivity.this, PlaybackService.class);
            intent.setAction(PlaybackService.ACTION_QUEUE_STATE);
            intent.putExtra("hasNext", hasNext);
            intent.putExtra("hasPrevious", hasPrevious);
            startService(intent);
        }

        @JavascriptInterface public void pause() {
            startService(new Intent(MainActivity.this, PlaybackService.class).setAction(PlaybackService.ACTION_PAUSE));
        }
        @JavascriptInterface public void play() {
            startService(new Intent(MainActivity.this, PlaybackService.class).setAction(PlaybackService.ACTION_PLAY));
        }
        @JavascriptInterface public void setVideoMode(boolean enabled) {
            videoMode = enabled;
            if (!enabled) videoPlaying = false;
        }
        @JavascriptInterface public void enterPip() {
            runOnUiThread(() -> enterPipIfAllowed());
        }
    }

    private void notifyAutoBackupFolder(boolean success) {
        if (webView != null) webView.evaluateJavascript("window.__onlyVideoAutoBackupFolderResult && window.__onlyVideoAutoBackupFolderResult(" + success + ")", null);
    }

    private void notifyAutoBackupStatus(String status) {
        String encoded = org.json.JSONObject.quote(status);
        if (webView != null) webView.evaluateJavascript("window.__onlyVideoAutoBackupStatus && window.__onlyVideoAutoBackupStatus(" + encoded + ")", null);
    }

    private void notifyExportPicker(boolean success) {
        if (webView != null) webView.evaluateJavascript(
                "window.__onlyVideoExportPickerResult && window.__onlyVideoExportPickerResult(" + success + ")", null);
    }

    private void notifyExportFinished(boolean success) {
        if (webView != null) webView.evaluateJavascript(
                "window.__onlyVideoExportFinished && window.__onlyVideoExportFinished(" + success + ")", null);
    }

    private void notifyBackupPicker(boolean success) {
        if (webView != null) webView.evaluateJavascript(
                "window.__onlyVideoBackupPickerResult && window.__onlyVideoBackupPickerResult(" + success + ")", null);
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_FILE_CHOOSER) {
            if (fileChooserCallback != null) {
                Uri[] result = resultCode == RESULT_OK && data != null && data.getData() != null
                        ? new Uri[] { data.getData() } : null;
                fileChooserCallback.onReceiveValue(result);
                fileChooserCallback = null;
            }
            return;
        }
        if (requestCode == REQUEST_AUTO_BACKUP_FOLDER) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                Uri tree = data.getData();
                try {
                    int flags = data.getFlags() & (Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                    getContentResolver().takePersistableUriPermission(tree, flags);
                    getSharedPreferences(AUTO_BACKUP_PREFS, MODE_PRIVATE).edit().putString("tree_uri", tree.toString()).putBoolean("run_initial", true).apply();
                    PeriodicWorkRequest request = new PeriodicWorkRequest.Builder(AutomaticBackupWorker.class, 24, TimeUnit.HOURS).build();
                    WorkManager.getInstance(this).enqueueUniquePeriodicWork(AUTO_BACKUP_WORK, ExistingPeriodicWorkPolicy.UPDATE, request);
                    notifyAutoBackupFolder(true);
                } catch (Exception error) { notifyAutoBackupFolder(false); }
            } else notifyAutoBackupFolder(false);
            return;
        }
        if (requestCode == REQUEST_EXPORT_CREATE) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                try {
                    exportOutput = getContentResolver().openOutputStream(data.getData(), "w");
                    if (exportOutput == null) throw new IOException("저장 파일을 열지 못했어요.");
                    notifyExportPicker(true);
                } catch (Exception error) {
                    exportOutput = null;
                    notifyExportPicker(false);
                }
            } else {
                exportOutput = null;
                notifyExportPicker(false);
            }
            return;
        }
        if (requestCode == REQUEST_BACKUP_CREATE) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                try {
                    backupOutput = getContentResolver().openOutputStream(data.getData(), "w");
                    if (backupOutput == null) throw new IOException("저장 파일을 열지 못했어요.");
                    backupWriteError = null;
                    notifyBackupPicker(true);
                } catch (Exception error) {
                    backupOutput = null;
                    backupWriteError = error.getMessage();
                    notifyBackupPicker(false);
                }
            } else {
                backupOutput = null;
                notifyBackupPicker(false);
            }
        }
    }

    private void enterPipIfAllowed() {
        if (Build.VERSION.SDK_INT >= 26 && videoMode && videoPlaying
                && getPackageManager().hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            enterPictureInPictureMode(new PictureInPictureParams.Builder()
                    .setAspectRatio(new Rational(16, 9)).build());
        }
    }

    @Override public void onUserLeaveHint() {
        super.onUserLeaveHint();
        enterPipIfAllowed();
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
