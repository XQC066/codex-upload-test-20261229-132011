package local.qingdan;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.webkit.WebChromeClient;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Collections;

public final class MainActivity extends Activity {
    private static final String HOST = "todo.local";
    private static final String START_URL = "https://" + HOST + "/index.html";
    private static final int BACKGROUND = Color.rgb(247, 244, 251);
    private static final int DARK_BACKGROUND = Color.rgb(25, 20, 34);
    private WebView webView;
    private FrameLayout root;
    private AiBridge aiBridge;
    private AudioCapture audioCapture;
    private boolean pageReady;
    private boolean firstInstall;
    private String versionName = "";

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        readPackageInfo();
        root = new FrameLayout(this);
        root.setBackgroundColor(BACKGROUND);
        webView = new WebView(this);
        webView.setBackgroundColor(BACKGROUND);
        webView.getSettings().setJavaScriptEnabled(true);
        webView.getSettings().setDomStorageEnabled(true);
        webView.getSettings().setAllowFileAccess(false);
        webView.getSettings().setAllowContentAccess(false);
        webView.getSettings().setBlockNetworkLoads(true);
        webView.setWebChromeClient(new WebChromeClient());
        webView.setWebViewClient(new BundledContentClient());
        audioCapture = new AudioCapture(this, webView);
        aiBridge = new AiBridge(this, webView, audioCapture);
        webView.addJavascriptInterface(aiBridge, "TodoAI");
        webView.addJavascriptInterface(audioCapture, "TodoAudio");
        webView.addJavascriptInterface(new ReminderBridge(this), "AndroidReminders");
        webView.addJavascriptInterface(new AppearanceBridge(), "AppearanceBridge");
        root.addView(webView, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                Insets padding = insets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout()
                    | WindowInsets.Type.ime());
                view.setPadding(padding.left, padding.top, padding.right, padding.bottom);
                return WindowInsets.CONSUMED;
            });
            root.requestApplyInsets();
        }
        applyAppearance(systemDark());
        webView.loadUrl(START_URL);
    }

    @Override
    public void onBackPressed() {
        webView.evaluateJavascript(
            "typeof closeAppDialog === 'function' && (closeAppDialog() || returnFromCompleted())", result -> {
                if (!"true".equals(result) && !isFinishing()) super.onBackPressed();
            });
    }

    @Override
    protected void onStart() {
        super.onStart();
        audioCapture.onStart();
    }

    @Override
    protected void onStop() {
        audioCapture.onStop();
        super.onStop();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (pageReady) webView.evaluateJavascript("refreshApp(); window.QingdanSettings?.apply()", null);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (pageReady) openReminderTask();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (!audioCapture.onActivityResult(requestCode, resultCode, data)
            && !aiBridge.onActivityResult(requestCode, resultCode, data)) {
            super.onActivityResult(requestCode, resultCode, data);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        audioCapture.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (pageReady) webView.evaluateJavascript("refreshApp()", null);
    }

    private void openReminderTask() {
        if (getIntent().getBooleanExtra(ReminderBridge.EXTRA_OPEN_TODAY, false)) {
            getIntent().removeExtra(ReminderBridge.EXTRA_OPEN_TODAY);
            webView.evaluateJavascript("showTodayFromDigest()", null);
            return;
        }
        String id = getIntent().getStringExtra(ReminderBridge.EXTRA_TASK_ID);
        if (id == null || !id.matches("[a-fA-F0-9]{32}")) return;
        getIntent().removeExtra(ReminderBridge.EXTRA_TASK_ID);
        webView.evaluateJavascript("openTaskFromReminder(" + JSONObject.quote(id) + ")", null);
    }

    @Override
    public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        if (pageReady) webView.evaluateJavascript("window.QingdanSettings?.apply()", null);
    }

    private boolean systemDark() {
        return (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
            == Configuration.UI_MODE_NIGHT_YES;
    }

    private void readPackageInfo() {
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            firstInstall = info.firstInstallTime > 0 && info.firstInstallTime == info.lastUpdateTime;
            if (info.versionName != null) versionName = info.versionName;
        } catch (PackageManager.NameNotFoundException error) {
            // Keep the default values if package metadata is unavailable.
        }
    }

    private void applyAppearance(boolean dark) {
        int color = dark ? DARK_BACKGROUND : BACKGROUND;
        root.setBackgroundColor(color);
        webView.setBackgroundColor(color);
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController controller = getWindow().getInsetsController();
            if (controller != null) {
                int lightBars = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                controller.setSystemBarsAppearance(dark ? 0 : lightBars, lightBars);
            }
        } else {
            int buttons = android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                | android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            android.view.View decor = getWindow().getDecorView();
            int visibility = decor.getSystemUiVisibility();
            decor.setSystemUiVisibility(dark ? visibility & ~buttons : visibility | buttons);
            getWindow().setStatusBarColor(color);
            getWindow().setNavigationBarColor(color);
        }
    }

    public final class AppearanceBridge {
        @JavascriptInterface
        public String getAppName() {
            return getString(local.qingdan.todo.R.string.app_name);
        }

        @JavascriptInterface
        public boolean isFirstInstall() {
            return firstInstall;
        }

        @JavascriptInterface
        public String getVersionName() {
            return versionName;
        }

        @JavascriptInterface
        public boolean isSystemDark() {
            return systemDark();
        }

        @JavascriptInterface
        public void setDark(boolean dark) {
            runOnUiThread(() -> {
                if (!isDestroyed()) applyAppearance(dark);
            });
        }
    }

    @Override
    public void onDestroy() {
        aiBridge.destroy();
        audioCapture.destroy();
        ((FrameLayout) webView.getParent()).removeView(webView);
        webView.destroy();
        super.onDestroy();
    }

    private final class BundledContentClient extends WebViewClient {
        @Override
        public void onPageFinished(WebView view, String url) {
            if (!START_URL.equals(url)) return;
            pageReady = true;
            boolean fromReminder = getIntent().hasExtra(ReminderBridge.EXTRA_TASK_ID)
                || getIntent().getBooleanExtra(ReminderBridge.EXTRA_OPEN_TODAY, false);
            openReminderTask();
            if (!fromReminder) view.evaluateJavascript("window.QingdanTour?.maybeStart()", null);
        }

        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            return !START_URL.equals(request.getUrl().toString());
        }

        @Override
        public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
            Uri url = request.getUrl();
            String path = url.getPath();
            if ("https".equals(url.getScheme()) && HOST.equals(url.getHost()) && path != null) {
                String type;
                switch (path) {
                    case "/index.html": type = "text/html"; break;
                    case "/app.css":
                    case "/longterm.css":
                    case "/ai.css":
                    case "/settings.css":
                    case "/onboarding.css":
                    case "/dragon-theme.css": type = "text/css"; break;
                    case "/app.js":
                    case "/longterm.js":
                    case "/ai.js":
                    case "/settings.js":
                    case "/onboarding.js": type = "text/javascript"; break;
                    case "/dragon-avatar.webp":
                    case "/dragon-planner.webp": type = "image/webp"; break;
                    default: return missingAsset();
                }
                try {
                    String encoding = type.startsWith("image/") ? null : "UTF-8";
                    return new WebResourceResponse(type, encoding, getAssets().open(path.substring(1)));
                } catch (IOException error) {
                    return missingAsset();
                }
            }
            return missingAsset();
        }
    }

    private static WebResourceResponse missingAsset() {
        return new WebResourceResponse("text/plain", "UTF-8", 404, "Not Found",
            Collections.emptyMap(), new ByteArrayInputStream(new byte[0]));
    }
}
