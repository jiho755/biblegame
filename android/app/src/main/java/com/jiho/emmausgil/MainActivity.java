package com.jiho.emmausgil;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.content.ActivityNotFoundException;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Base64;
import android.view.View;
import android.view.WindowInsets;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;
import android.window.OnBackInvokedDispatcher;

import androidx.core.content.FileProvider;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 엠마오길: 앱 안에 든 게임(www 폴더)을 보여 주는 화면 하나짜리 앱. */
public class MainActivity extends Activity {
    // 앱 안의 파일에 붙이는 주소. 실제 인터넷 주소가 아니라 이 앱 안에서만 쓰인다
    private static final String HOST = "appassets.androidplatform.net";
    private static final String HOME = "https://" + HOST + "/index.html";
    // 새 게임 파일이 있는 곳. 시험용 앱은 test, 스토어 앱은 live만 본다
    private static final String FILES = "https://jiho755.github.io/biblegame/app/";
    private static final String PRIVACY = "https://jiho755.github.io/biblegame/privacy.html";

    private FrameLayout root;
    private WebView web;
    private Backup backup;
    private long lastBack;
    private boolean toRoad;
    private int wanted = -1;
    private long lastCheck;
    private Updates updates;
    private Ads ads;
    private Shop shop;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        toRoad = state == null && getIntent().getBooleanExtra(Reminder.OPEN_ROAD, false);
        root = new FrameLayout(this);
        root.setBackgroundColor(getColor(R.color.back));
        // 상태 표시줄·아래 버튼·키보드가 게임을 가리지 않게 그만큼 안쪽으로 들인다
        root.setOnApplyWindowInsetsListener((v, in) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                Insets b = in.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                v.setPadding(b.left, b.top, b.right, b.bottom);
                return WindowInsets.CONSUMED;
            }
            v.setPadding(in.getSystemWindowInsetLeft(), in.getSystemWindowInsetTop(),
                    in.getSystemWindowInsetRight(), in.getSystemWindowInsetBottom());
            return in.consumeSystemWindowInsets();
        });
        setContentView(root);
        backup = new Backup(this, (kind, data) -> web.evaluateJavascript(
                "window.appCloud&&window.appCloud(" + JSONObject.quote(kind) + "," + data + ")", null));
        updates = new Updates(getAssets()::open, new File(getFilesDir(), "web"),
                FILES + (debuggable() ? "test/" : "live/"));
        ads = new Ads(this, getString(R.string.ad_app), getString(R.string.ad_unit));
        shop = new Shop(this, what -> tell("appShop", "'" + what + "'"));
        openGame();

        if (Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::goBack);
        }
    }

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    private void openGame() {
        web = new WebView(this);
        web.setBackgroundColor(getColor(R.color.back));
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.setVerticalScrollBarEnabled(false);
        web.setHorizontalScrollBarEnabled(false);
        // 길게 눌렀을 때 글자가 선택되거나 진동이 울리지 않게 한다 (어려움 단계의 입력칸은 그대로)
        web.setOnLongClickListener(v ->
                web.getHitTestResult().getType() != WebView.HitTestResult.EDIT_TEXT_TYPE);
        web.setHapticFeedbackEnabled(false);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setMediaPlaybackRequiresUserGesture(false);
        // 글자 크기는 게임 설정에서 고른다. 폰 글자 크기까지 겹치면 화면이 깨진다
        s.setTextZoom(100);

        web.addJavascriptInterface(new Bridge(), "EmmausApp");
        web.setWebViewClient(new Files());
        root.addView(web, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        web.loadUrl(HOME);
    }

    /** 앱이 떠 있을 때 알림을 누르면 오늘의 걸음 길로 간다. */
    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        if (i.getBooleanExtra(Reminder.OPEN_ROAD, false)) tell("appRoad", "");
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] names, int[] results) {
        super.onRequestPermissionsResult(code, names, results);
        if (code != 7 || wanted < 0) return;
        boolean ok = Reminder.allowed(this);
        Reminder.set(this, ok, wanted);
        wanted = -1;
        tell("appAlarm", ok ? "true" : "false");
    }

    private void tell(String name, String value) {
        if (!isDestroyed()) web.evaluateJavascript("window." + name + "&&window." + name + "(" + value + ")", null);
    }

    private boolean debuggable() {
        return (getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
    }

    /** 켤 때와 다시 돌아올 때 새 게임 파일을 찾는다. 다 받으면 게임에 알린다. 인터넷이 없으면 조용히 넘어간다. */
    private void findUpdate() {
        long now = SystemClock.elapsedRealtime();
        if (lastCheck != 0 && now - lastCheck < (debuggable() ? 20_000 : 3_600_000)) return;
        lastCheck = now;
        if (worker.isShutdown()) return;
        worker.execute(() -> {
            try {
                if (updates.fetch()) runOnUiThread(() -> {
                    if (!isDestroyed()) web.evaluateJavascript("window.appUpdate&&window.appUpdate()", null);
                });
            } catch (IOException | RuntimeException ignored) {
                // 다음에 앱을 열 때 다시 찾는다
            }
        });
    }

    /** 게임(자바스크립트)이 부르는 기능. 이 앱 안의 파일만 열리므로 다른 사이트는 쓸 수 없다. */
    private final class Bridge {
        private final SharedPreferences p = getSharedPreferences("progress", MODE_PRIVATE);

        @JavascriptInterface
        public String load() {
            return p.getString("save", "{}");
        }

        /** 로그인하지 않아도 구글 계정 자동 백업에 들어가는 저장소에 한 벌 더 둔다. */
        @JavascriptInterface
        public void save(String json) {
            if (json != null && json.startsWith("{")) p.edit().putString("save", json).apply();
        }

        @JavascriptInterface
        public String account() {
            return backup.account();
        }

        /** 개인정보 처리방침을 폰의 브라우저로 연다. 주소를 고정해 다른 사이트는 열 수 없다. */
        @JavascriptInterface
        public void privacy() {
            runOnUiThread(() -> {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(PRIVACY)));
                } catch (ActivityNotFoundException e) {
                    Toast.makeText(MainActivity.this, "인터넷 브라우저를 찾지 못했어요", Toast.LENGTH_SHORT).show();
                }
            });
        }

        /** 시험용(디버그) 앱인지. 스토어 앱은 항상 false라 시험 단추가 나오지 않는다. */
        @JavascriptInterface
        public boolean test() {
            return debuggable();
        }

        /** 게임이 잘 열렸다고 알리면 그때부터 새 파일을 찾는다. */
        @JavascriptInterface
        public void ok() {
            runOnUiThread(() -> {
                updates.healthy();
                findUpdate();
            });
        }

        /** 알림을 눌러 앱을 열었는지. 한 번만 참을 준다. */
        @JavascriptInterface
        public boolean fromAlarm() {
            boolean b = toRoad;
            toRoad = false;
            return b;
        }

        @JavascriptInterface
        public String alarm() {
            boolean ok = Reminder.allowed(MainActivity.this);
            return "{\"on\":" + (ok && Reminder.on(MainActivity.this))
                    + ",\"minute\":" + Reminder.minute(MainActivity.this) + "}";
        }

        /** 알림을 켜거나 끈다. 허락이 필요하면 폰의 허락 창을 띄우고, 결과는 appAlarm으로 알린다. */
        @JavascriptInterface
        public void setAlarm(boolean on, int minute) {
            runOnUiThread(() -> {
                if (!on || Reminder.allowed(MainActivity.this)) {
                    Reminder.set(MainActivity.this, on, minute);
                    tell("appAlarm", "true");
                } else if (Build.VERSION.SDK_INT >= 33) {
                    wanted = minute;
                    requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 7);
                } else {
                    tell("appAlarm", "false");
                }
            });
        }

        @JavascriptInterface
        public void testAlarm() {
            if (debuggable()) Reminder.ring(MainActivity.this, true);
        }

        /** 알림을 막아 둔 사람이 풀 수 있게 폰의 알림 설정을 연다. */
        @JavascriptInterface
        public void alarmSettings() {
            runOnUiThread(() -> startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName())));
        }

        /** 광고로 힌트를 줄 수 있는지. */
        @JavascriptInterface
        public boolean ads() {
            return ads.available();
        }

        @JavascriptInterface
        public void adPrepare() {
            runOnUiThread(() -> {
                if (!shop.noAds()) ads.prepare();
            });
        }

        /** 광고를 보여 주고 결과를 appAd로 알린다. */
        @JavascriptInterface
        public void adShow() {
            runOnUiThread(() -> ads.show(result -> tell("appAd", "'" + result + "'")));
        }

        @JavascriptInterface
        public String shop() {
            return shop.json();
        }

        @JavascriptInterface
        public void buy(String id) {
            runOnUiThread(() -> shop.buy(id));
        }

        @JavascriptInterface
        public void shopRefresh() {
            runOnUiThread(shop::refresh);
        }

        @JavascriptInterface
        public String takeThanks() {
            return shop.takeThanks();
        }

        @JavascriptInterface
        public int version() {
            return updates.version();
        }

        /** 받아 둔 새 버전으로 게임을 다시 연다. 기록은 그대로다. */
        @JavascriptInterface
        public void apply() {
            runOnUiThread(() -> {
                updates.start();
                web.clearCache(true);
                web.loadUrl(HOME);
            });
        }

        /** 말씀 카드 그림과 말씀을 다른 앱(카카오톡 등)으로 보낸다. 그림은 임시 폴더의 파일 하나만 덮어쓴다. */
        @JavascriptInterface
        public void share(String png, String text) {
            int at = png == null ? -1 : png.indexOf("base64,");
            if (at < 0) return;
            try {
                File dir = new File(getCacheDir(), "cards");
                if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("폴더를 만들지 못함");
                File f = new File(dir, "emmausgil-card.png");
                try (FileOutputStream o = new FileOutputStream(f)) {
                    o.write(Base64.decode(png.substring(at + 7), Base64.DEFAULT));
                }
                Uri uri = FileProvider.getUriForFile(MainActivity.this, getPackageName() + ".cards", f);
                Intent send = new Intent(Intent.ACTION_SEND).setType("image/png")
                        .putExtra(Intent.EXTRA_STREAM, uri)
                        .putExtra(Intent.EXTRA_TEXT, text)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                send.setClipData(ClipData.newRawUri(null, uri));
                runOnUiThread(() -> startActivity(Intent.createChooser(send, "말씀 카드 보내기")));
            } catch (IOException | IllegalArgumentException e) {
                runOnUiThread(() -> Toast.makeText(MainActivity.this, "카드를 보내지 못했어요", Toast.LENGTH_SHORT).show());
            }
        }

        @JavascriptInterface
        public void login() {
            ui(backup::login);
        }

        @JavascriptInterface
        public void logout() {
            ui(backup::logout);
        }

        @JavascriptInterface
        public void erase() {
            ui(backup::erase);
        }

        @JavascriptInterface
        public void pull() {
            ui(backup::pull);
        }

        @JavascriptInterface
        public void push(String json, double at) {
            ui(() -> backup.push(json, at));
        }

        private void ui(Runnable r) {
            runOnUiThread(() -> {
                if (backup.ready()) r.run();
            });
        }
    }

    /** 앱 안의 파일만 열어 주고, 다른 주소는 모두 막는다. */
    private final class Files extends WebViewClient {
        @Override
        public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
            Uri u = r.getUrl();
            if ("blob".equals(u.getScheme()) || "data".equals(u.getScheme())) return null;
            String path = u.getPath();
            if (HOST.equals(u.getHost()) && path != null && path.length() > 1 && !path.contains("..")) {
                try {
                    String type = type(path);
                    return new WebResourceResponse(type,
                            type.startsWith("image") || type.startsWith("font") ? null : "utf-8",
                            updates.open(path.substring(1)));
                } catch (IOException ignored) {
                    // 아래에서 404로 답한다
                }
            }
            return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", null,
                    new ByteArrayInputStream(new byte[0]));
        }

        private String type(String p) {
            if (p.endsWith(".html")) return "text/html";
            if (p.endsWith(".json")) return "application/json";
            if (p.endsWith(".png")) return "image/png";
            if (p.endsWith(".woff2")) return "font/woff2";
            return "application/octet-stream";
        }

        @Override
        public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
            return !HOST.equals(r.getUrl().getHost());
        }

        /** 폰 메모리가 모자라 화면 엔진이 꺼지면 앱이 죽지 않고 게임을 다시 연다. */
        @Override
        public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
            root.removeView(v);
            v.destroy();
            openGame();
            return true;
        }
    }

    /** 뒤로 가기: 게임 안에서 한 단계 뒤로. 첫 화면이면 두 번 눌러야 끝난다. */
    private void goBack() {
        web.evaluateJavascript("!!(window.appBack&&window.appBack())", done -> {
            if ("true".equals(done)) return;
            long now = SystemClock.elapsedRealtime();
            if (now - lastBack < 2000) {
                finish();
            } else {
                lastBack = now;
                Toast.makeText(this, "한 번 더 누르면 끝나요", Toast.LENGTH_SHORT).show();
            }
        });
    }

    @SuppressLint("GestureBackNavigation")
    @SuppressWarnings("deprecation")
    @Override
    public void onBackPressed() {
        goBack();
    }

    @Override
    protected void onPause() {
        web.onPause();
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        web.onResume();
        Reminder.dismiss(this);
        if (lastCheck != 0) {
            findUpdate();
            shop.refresh();
        }
    }

    @Override
    protected void onDestroy() {
        worker.shutdownNow();
        shop.close();
        root.removeView(web);
        web.destroy();
        super.onDestroy();
    }
}
