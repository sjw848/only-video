package kr.co.onlyvideo;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import androidx.annotation.NonNull;
import androidx.documentfile.provider.DocumentFile;
import androidx.work.Worker;
import androidx.work.WorkerParameters;
import java.io.File;
import java.io.FileInputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.Arrays;
import java.util.Comparator;

public class AutomaticBackupWorker extends Worker {
    public AutomaticBackupWorker(@NonNull Context context, @NonNull WorkerParameters params) { super(context, params); }

    @NonNull @Override public Result doWork() {
        Context context = getApplicationContext();
        SharedPreferences prefs = context.getSharedPreferences("only_video_auto_backup", Context.MODE_PRIVATE);
        String treeValue = prefs.getString("tree_uri", null);
        File snapshot = new File(new File(context.getFilesDir(), "automatic-backup"), "snapshot.json");
        if (treeValue == null || !snapshot.isFile() || snapshot.length() == 0) return Result.retry();
        try {
            DocumentFile tree = DocumentFile.fromTreeUri(context, Uri.parse(treeValue));
            if (tree == null || !tree.canWrite()) return Result.failure();
            String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
            DocumentFile target = tree.createFile("application/octet-stream", "only-video-auto-" + stamp + ".onlyvideo");
            if (target == null) return Result.retry();
            try (FileInputStream in = new FileInputStream(snapshot);
                 OutputStream out = context.getContentResolver().openOutputStream(target.getUri(), "w")) {
                if (out == null) throw new java.io.IOException("Unable to open backup destination");
                byte[] buffer = new byte[64 * 1024]; int count;
                while ((count = in.read(buffer)) != -1) { if (isStopped()) return Result.retry(); out.write(buffer, 0, count); }
                out.flush();
            }
            DocumentFile[] files = tree.listFiles();
            Arrays.sort(files, Comparator.comparing(DocumentFile::getName, Comparator.nullsFirst(String::compareTo)).reversed());
            int kept = 0;
            for (DocumentFile file : files) {
                String name = file.getName();
                if (name != null && name.startsWith("only-video-auto-") && name.endsWith(".onlyvideo")) {
                    kept++; if (kept > 7) file.delete();
                }
            }
            String done = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(new Date());
            prefs.edit().putString("last_backup", done).apply();
            return Result.success();
        } catch (Exception error) { return Result.retry(); }
    }
}
