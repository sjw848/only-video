package kr.co.onlyvideo;

import android.app.Activity;
import android.content.MutableContextWrapper;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebView;
import org.json.JSONObject;

public final class BackgroundWebViewHolder {
    private static WebView webView;
    private static MutableContextWrapper context;
    private static boolean activePlayback;

    private BackgroundWebViewHolder() {}

    public static synchronized WebView obtain(Activity activity) {
        if (webView == null) {
            context = new MutableContextWrapper(activity);
            webView = new WebView(context);
        } else {
            context.setBaseContext(activity);
        }
        return webView;
    }

    public static synchronized void setActivePlayback(boolean active) {
        activePlayback = active;
    }

    public static synchronized boolean shouldPreserve() {
        return activePlayback && webView != null;
    }

    public static synchronized void release(Activity activity, boolean preserve) {
        if (webView == null) return;
        View parent = (View) webView.getParent();
        if (parent instanceof ViewGroup) ((ViewGroup) parent).removeView(webView);
        if (preserve) {
            context.setBaseContext(activity.getApplicationContext());
        } else {
            webView.removeJavascriptInterface("OnlyVideoNative");
            webView.stopLoading();
            webView.destroy();
            webView = null;
            context = null;
            activePlayback = false;
        }
    }

    public static void dispatch(String action, long positionMs) {
        dispatch(action, positionMs, "");
    }

    public static void dispatch(String action, long positionMs, String detail) {
        final WebView target;
        synchronized (BackgroundWebViewHolder.class) {
            target = webView;
        }
        if (target == null) return;
        String js = "window.__onlyVideoNativeAction&&window.__onlyVideoNativeAction("
                + JSONObject.quote(action) + "," + Math.max(0, positionMs) + ","
                + JSONObject.quote(detail == null ? "" : detail) + ");";
        target.post(() -> target.evaluateJavascript(js, null));
    }
}
