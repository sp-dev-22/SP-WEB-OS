package com.sp.webos.builder;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ContentValues;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.IBinder;
import android.provider.MediaStore;
import android.util.Base64;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.GeolocationPermissions;
import android.webkit.JavascriptInterface;
import android.webkit.MimeTypeMap;
import android.webkit.PermissionRequest;
import android.webkit.SslErrorHandler;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Login Sync Shortcut window (v6.4): webndroid jaisi feeling —
 * draggable star, blue progress line, session restore — lekin ye
 * SP WEB OS APK ke andar hai, isliye cookies/login SP Browser ke
 * saath shared hain. Har shortcut apne alag Recent task me khulta
 * hai (unique data Uri + NEW_DOCUMENT intent, ShortcutStore dekho).
 */
public class ShortcutActivity extends Activity {

    private static final int REQ_FILE = 61;
    private static final int REQ_PERM = 62;
    private static final String DESKTOP_UA =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";

    private ShortcutStore.Item item;
    private WebView web;
    private ProgressBar progress;
    private TextView star;
    private FrameLayout root;
    private String defaultUa;
    private ValueCallback<Uri[]> fileCallback;
    private View customView;
    private WebChromeClient.CustomViewCallback customCallback;
    private long lastBlockedToastMs;
    private String expectedNavUrl;

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String id = getIntent() == null ? null
                : getIntent().getStringExtra(ShortcutStore.EXTRA_ID);
        if (id == null && getIntent() != null && getIntent().getData() != null) {
            id = getIntent().getData().getLastPathSegment();
        }
        item = ShortcutStore.find(this, id);
        if (item == null) {
            toast("Shortcut not found. Create it again from SP WEB OS.");
            finish();
            return;
        }
        setTitle(item.name);
        // Recent card par shortcut ka naam dikhe.
        try {
            setTaskDescription(new android.app.ActivityManager.TaskDescription(
                    item.name));
        } catch (Exception ignored) { }

        root = new FrameLayout(this);
        root.setBackgroundColor(0xFFFFFFFF);

        web = new WebView(this);
        root.addView(web, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        progress = new ProgressBar(this, null,
                android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        progress.setProgressTintList(ColorStateList.valueOf(0xFF2196F3));
        progress.setProgressBackgroundTintList(
                ColorStateList.valueOf(0x00000000));
        FrameLayout.LayoutParams pp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(3));
        pp.gravity = Gravity.TOP;
        root.addView(progress, pp);

        setupWebView();
        addStar();
        installEdgeGestures();
        setContentView(root);

        // Session restore: pichli baar ka URL + scroll, warna home URL.
        SharedPreferences sp = ShortcutStore.sessionPrefs(this);
        String lastUrl = sp.getString(item.id + "_url", null);
        final int lastScroll = sp.getInt(item.id + "_scroll", 0);
        if (savedInstanceState != null && web.restoreState(savedInstanceState) != null) {
            // Rotation / process restore — WebView khud sambhal lega.
        } else if (lastUrl != null && lastUrl.startsWith("http")) {
            expectedNavUrl = lastUrl;
            web.loadUrl(lastUrl);
            if (lastScroll > 0) {
                web.postDelayed(() -> {
                    try { web.scrollTo(0, lastScroll); } catch (Exception ignored) { }
                }, 1200);
            }
        } else {
            expectedNavUrl = item.url;
            web.loadUrl(item.url);
        }
        updateBgService();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        // Wahi shortcut dobara tap: wahi window saamne, reload nahi.
    }

    private void setupWebView() {
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setGeolocationEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(true);
        s.setAllowFileAccessFromFileURLs(false);
        s.setAllowUniversalAccessFromFileURLs(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        s.setSupportMultipleWindows(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setSupportZoom(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        if (Build.VERSION.SDK_INT >= 26) s.setSafeBrowsingEnabled(true);
        defaultUa = s.getUserAgentString();
        applyDesktop();
        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(web, true);

        web.addJavascriptInterface(new DlBridge(), "SpShortcutDl");
        web.setDownloadListener((url, ua, cd, mime, len) ->
                startDownload(url, ua, cd, mime));
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view,
                                                    WebResourceRequest request) {
                if (request == null || request.getUrl() == null) return true;
                String url = request.getUrl().toString();
                String lower = url.toLowerCase(Locale.ROOT);
                if (lower.startsWith("http://") || lower.startsWith("https://")
                        || lower.startsWith("about:") || lower.startsWith("blob:")
                        || lower.startsWith("data:")) {
                    // Redirect block (browser jaisa): bina tap ke
                    // cross-site main-frame JS/meta redirect roko;
                    // server 3xx (login/payment) chhod do.
                    if (request.isForMainFrame() && !request.hasGesture()
                            && !request.isRedirect()
                            && (lower.startsWith("http://")
                                || lower.startsWith("https://"))
                            && !url.equals(expectedNavUrl)
                            && isCrossSite(view, url)) {
                        blockedToast("Redirect blocked: "
                                + ShortcutStore.hostOf(url));
                        return true;
                    }
                    return false;
                }
                if (!request.hasGesture() && !request.isRedirect()
                        && !url.equals(expectedNavUrl)
                        && view.getUrl() != null
                        && !"about:blank".equals(view.getUrl())) {
                    String scheme = request.getUrl().getScheme();
                    blockedToast("Redirect blocked: "
                            + (scheme == null ? "link" : scheme));
                    return true;
                }
                try {
                    if (lower.startsWith("intent:")) {
                        Intent intent = Intent.parseUri(url,
                                Intent.URI_INTENT_SCHEME);
                        try {
                            startActivity(intent);
                        } catch (Exception e) {
                            String fb = intent.getStringExtra(
                                    "browser_fallback_url");
                            if (fb != null && !fb.isEmpty()) {
                                expectedNavUrl = fb;
                                view.loadUrl(fb);
                            } else toast("No app found for this link");
                        }
                        return true;
                    }
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                } catch (Exception e) {
                    toast("No app found for this link");
                }
                return true;
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap fav) {
                super.onPageStarted(view, url, fav);
                injectShim(view);
            }

            @Override
            public void doUpdateVisitedHistory(WebView view, String url,
                                               boolean isReload) {
                super.doUpdateVisitedHistory(view, url, isReload);
                injectShim(view);
                saveSession(url);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                injectShim(view);
                view.postDelayed(() -> injectShim(view), 600);
                saveSession(url);
                try { CookieManager.getInstance().flush(); }
                catch (Exception ignored) { }
            }

            @Override
            public void onReceivedSslError(WebView view,
                                           SslErrorHandler handler,
                                           SslError error) {
                new AlertDialog.Builder(ShortcutActivity.this)
                        .setTitle("Security warning")
                        .setMessage("This site's certificate could not be "
                                + "verified. Continue anyway?")
                        .setPositiveButton("Continue",
                                (d, w) -> handler.proceed())
                        .setNegativeButton("Go back",
                                (d, w) -> handler.cancel())
                        .setOnCancelListener(d -> handler.cancel())
                        .show();
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int p) {
                progress.setProgress(p);
                progress.setVisibility(p >= 100 ? View.GONE : View.VISIBLE);
            }

            @Override
            public boolean onShowFileChooser(WebView view,
                    ValueCallback<Uri[]> callback,
                    FileChooserParams params) {
                if (fileCallback != null) fileCallback.onReceiveValue(null);
                fileCallback = callback;
                try {
                    Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("*/*");
                    String[] types = params == null ? null
                            : params.getAcceptTypes();
                    if (types != null && types.length > 0
                            && types[0] != null && !types[0].isEmpty()) {
                        i.putExtra(Intent.EXTRA_MIME_TYPES, types);
                    }
                    i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                    startActivityForResult(i, REQ_FILE);
                    return true;
                } catch (Exception e) {
                    fileCallback = null;
                    return false;
                }
            }

            @Override
            public void onGeolocationPermissionsShowPrompt(String origin,
                    GeolocationPermissions.Callback callback) {
                if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                        == PackageManager.PERMISSION_GRANTED) {
                    callback.invoke(origin, true, false);
                } else {
                    requestPermissions(new String[]{
                            Manifest.permission.ACCESS_FINE_LOCATION,
                            Manifest.permission.ACCESS_COARSE_LOCATION}, REQ_PERM);
                    callback.invoke(origin, false, false);
                }
            }

            @Override
            public void onPermissionRequest(PermissionRequest request) {
                runOnUiThread(() -> {
                    try {
                        boolean cam = false, mic = false;
                        for (String r : request.getResources()) {
                            if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(r)) cam = true;
                            if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(r)) mic = true;
                        }
                        java.util.List<String> need = new java.util.ArrayList<>();
                        if (cam && checkSelfPermission(Manifest.permission.CAMERA)
                                != PackageManager.PERMISSION_GRANTED) {
                            need.add(Manifest.permission.CAMERA);
                        }
                        if (mic && checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                                != PackageManager.PERMISSION_GRANTED) {
                            need.add(Manifest.permission.RECORD_AUDIO);
                        }
                        if (!need.isEmpty()) {
                            requestPermissions(
                                    need.toArray(new String[0]), REQ_PERM);
                            request.deny();
                        } else {
                            request.grant(request.getResources());
                        }
                    } catch (Exception e) {
                        try { request.deny(); } catch (Exception ignored) { }
                    }
                });
            }

            @Override
            public boolean onCreateWindow(WebView view, boolean isDialog,
                    boolean isUserGesture, android.os.Message resultMsg) {
                // Popup window: usi WebView me kholo (alag tab nahi hai).
                WebView temp = new WebView(ShortcutActivity.this);
                temp.setWebViewClient(new WebViewClient() {
                    @Override
                    public boolean shouldOverrideUrlLoading(WebView v,
                            WebResourceRequest req) {
                        if (req != null && req.getUrl() != null) {
                            String u = req.getUrl().toString();
                            if (u.startsWith("http://") || u.startsWith("https://")) {
                                expectedNavUrl = u;
                                web.loadUrl(u);
                                return true;
                            }
                        }
                        return false;
                    }
                });
                WebView.WebViewTransport transport =
                        (WebView.WebViewTransport) resultMsg.obj;
                transport.setWebView(temp);
                resultMsg.sendToTarget();
                return true;
            }

            @Override
            public void onShowCustomView(View view,
                    CustomViewCallback callback) {
                if (customView != null) {
                    callback.onCustomViewHidden();
                    return;
                }
                customView = view;
                customCallback = callback;
                root.addView(view, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));
                web.setVisibility(View.GONE);
                if (star != null) star.setVisibility(View.GONE);
            }

            @Override
            public void onHideCustomView() {
                if (customView != null) root.removeView(customView);
                customView = null;
                web.setVisibility(View.VISIBLE);
                if (star != null) star.setVisibility(View.VISIBLE);
                if (customCallback != null) customCallback.onCustomViewHidden();
                customCallback = null;
            }
        });
    }

    private boolean isCrossSite(WebView view, String url) {
        try {
            String cur = view.getUrl();
            if (cur == null || "about:blank".equals(cur)) return false;
            String a = ShortcutStore.hostOf(cur);
            String b = ShortcutStore.hostOf(url);
            if (a.equalsIgnoreCase(b)) return false;
            // Ek hi family (google.com -> youtube.com jaisi) chhod do.
            String[] family = {"google.", "youtube.", "microsoft.",
                    "live.com", "apple.", "facebook.", "meta.", "instagram."};
            for (String f : family) {
                if (a.contains(f) && b.contains(f)) return false;
            }
            if ((a.contains("google.") && b.contains("youtube."))
                    || (a.contains("youtube.") && b.contains("google."))) {
                return false;
            }
            // Shortcut ki apni site par wapas aana hamesha theek hai.
            if (b.equalsIgnoreCase(ShortcutStore.hostOf(item.url))) return false;
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private void blockedToast(String s) {
        long now = System.currentTimeMillis();
        if (now - lastBlockedToastMs < 2500) return;
        lastBlockedToastMs = now;
        toast(s);
    }

    private void saveSession(String url) {
        try {
            if (url == null || !url.startsWith("http")) return;
            ShortcutStore.sessionPrefs(this).edit()
                    .putString(item.id + "_url", url)
                    .putInt(item.id + "_scroll", web == null ? 0 : web.getScrollY())
                    .apply();
        } catch (Exception ignored) { }
    }

    private void applyDesktop() {
        try {
            web.getSettings().setUserAgentString(
                    item.desktop ? DESKTOP_UA : defaultUa);
        } catch (Exception ignored) { }
    }

    // ---------------- star + panel ----------------

    private void addStar() {
        star = new TextView(this);
        star.setText("⭐");
        star.setTextSize(22);
        star.setGravity(Gravity.CENTER);
        star.setPadding(dp(8), dp(6), dp(8), dp(6));
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(0x66000000);
        star.setBackground(bg);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.TOP | Gravity.END;
        lp.topMargin = dp(56);
        lp.rightMargin = dp(10);
        root.addView(star, lp);
        star.setOnClickListener(v -> showPanel());
        // Draggable: ghaseeto, kinare par chipkega, aadha chhupega.
        star.setOnTouchListener(new View.OnTouchListener() {
            float downX, downY, startX, startY;
            boolean moved;
            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = e.getRawX(); downY = e.getRawY();
                        startX = v.getX(); startY = v.getY();
                        moved = false;
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        float dx = e.getRawX() - downX;
                        float dy = e.getRawY() - downY;
                        if (Math.abs(dx) > dp(8) || Math.abs(dy) > dp(8)) {
                            moved = true;
                        }
                        if (moved) {
                            v.setX(startX + dx);
                            v.setY(Math.max(dp(8),
                                    Math.min(startY + dy,
                                            root.getHeight() - v.getHeight() - dp(8))));
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        if (!moved) {
                            v.performClick();
                        } else {
                            // Kinare par snap + aadha chhupa.
                            float mid = root.getWidth() / 2f;
                            float targetX = v.getX() + v.getWidth() / 2f < mid
                                    ? -v.getWidth() / 3f
                                    : root.getWidth() - v.getWidth() * 2f / 3f;
                            v.animate().x(targetX).setDuration(150).start();
                        }
                        return true;
                    default:
                        return false;
                }
            }
        });
    }

    private void showPanel() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(20), dp(10), dp(20), dp(10));

        Button reload = panelButton("↻ Reload");
        Button home = panelButton("⌂ Home");
        col.addView(reload);
        col.addView(home);

        final Switch swGest = panelSwitch("Gestures", item.gestures);
        final Switch swBg = panelSwitch("BG Play", item.bgPlay);
        final Switch swDesk = panelSwitch("Desktop mode", item.desktop);
        col.addView(swGest);
        col.addView(swBg);
        col.addView(swDesk);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(item.name)
                .setView(col)
                .setNegativeButton("Close", null)
                .create();
        reload.setOnClickListener(v -> { web.reload(); dialog.dismiss(); });
        home.setOnClickListener(v -> {
            expectedNavUrl = item.url;
            web.loadUrl(item.url);
            dialog.dismiss();
        });
        swGest.setOnCheckedChangeListener((b, on) -> {
            item.gestures = on;
            ShortcutStore.upsert(this, item);
        });
        swBg.setOnCheckedChangeListener((b, on) -> {
            item.bgPlay = on;
            ShortcutStore.upsert(this, item);
            updateBgService();
        });
        swDesk.setOnCheckedChangeListener((b, on) -> {
            item.desktop = on;
            ShortcutStore.upsert(this, item);
            applyDesktop();
            web.reload();
        });
        dialog.show();
    }

    private Button panelButton(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        return b;
    }

    private Switch panelSwitch(String label, boolean on) {
        Switch sw = new Switch(this);
        sw.setText(label);
        sw.setTextSize(15);
        sw.setChecked(on);
        sw.setPadding(0, dp(8), 0, dp(8));
        return sw;
    }

    /** Kinare se swipe: left edge = back, right edge = forward. */
    private void installEdgeGestures() {
        web.setOnTouchListener(new View.OnTouchListener() {
            float downX, downY;
            @Override
            public boolean onTouch(View v, MotionEvent e) {
                if (!item.gestures) return false;
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = e.getX(); downY = e.getY();
                        break;
                    case MotionEvent.ACTION_UP: {
                        float dx = e.getX() - downX;
                        float dy = Math.abs(e.getY() - downY);
                        int edge = dp(28);
                        if (dy < dp(60) && Math.abs(dx) > dp(70)) {
                            if (downX < edge && dx > 0 && web.canGoBack()) {
                                web.goBack();
                                return true;
                            }
                            if (downX > web.getWidth() - edge && dx < 0
                                    && web.canGoForward()) {
                                web.goForward();
                                return true;
                            }
                        }
                        break;
                    }
                    default:
                        break;
                }
                return false;
            }
        });
    }

    // ---------------- downloads ----------------

    public class DlBridge {
        @JavascriptInterface
        public void toast(final String s) {
            runOnUiThread(() -> ShortcutActivity.this.toast(s));
        }

        @JavascriptInterface
        public void saveDownload(final String name, final String mime,
                                 final String base64) {
            new Thread(() -> {
                try {
                    byte[] bytes = Base64.decode(base64, Base64.DEFAULT);
                    saveBytes(name, mime, bytes);
                } catch (Exception e) {
                    runOnUiThread(() ->
                            toast("Download failed: " + e.getMessage()));
                }
            }).start();
        }
    }

    private void injectShim(WebView view) {
        if (view == null) return;
        String js = "(function(){try{"
            + "if(window.__spDlShim)return;window.__spDlShim=1;"
            + "var reg={},order=[];"
            + "var co=URL.createObjectURL.bind(URL),ro=URL.revokeObjectURL.bind(URL);"
            + "URL.createObjectURL=function(b){var u=co(b);"
            + "try{reg[u]=b;order.push(u);while(order.length>5){delete reg[order.shift()];}}catch(e){}"
            + "return u;};"
            + "URL.revokeObjectURL=function(u){try{ro(u);}catch(e){}};"
            + "window.__spBlobToBridge=function(b,name){try{"
            + "if(b.size>33554432){SpShortcutDl.toast('File is too large (over 32 MB) — use the direct link');return;}"
            + "var fr=new FileReader();"
            + "fr.onload=function(){var s=String(fr.result);var i=s.indexOf(',');"
            + "SpShortcutDl.saveDownload(name||'download',b.type||'',i>=0?s.substring(i+1):'');};"
            + "fr.onerror=function(){SpShortcutDl.toast('Download failed: file could not be read');};"
            + "fr.readAsDataURL(b);}catch(e){SpShortcutDl.toast('Download failed: '+e);}};"
            + "window.__spSaveBlob=function(u,name,mime){"
            + "var b=reg[u];if(b){window.__spBlobToBridge(b,name);return;}"
            + "fetch(u).then(function(r){if(!r.ok)throw new Error('HTTP '+r.status);return r.blob();})"
            + ".then(function(b2){window.__spBlobToBridge(b2,name);})"
            + ".catch(function(e){SpShortcutDl.toast('Download failed: '+e);});};"
            + "document.addEventListener('click',function(ev){try{"
            + "var a=ev.target&&ev.target.closest?ev.target.closest('a[download]'):null;"
            + "if(!a)return;var href=a.href||'';"
            + "if(href.indexOf('blob:')===0){ev.preventDefault();ev.stopPropagation();"
            + "window.__spSaveBlob(href,a.getAttribute('download')||'download','');}"
            + "else if(href.indexOf('data:')===0){ev.preventDefault();ev.stopPropagation();"
            + "fetch(href).then(function(r){return r.blob();})"
            + ".then(function(b){window.__spBlobToBridge(b,a.getAttribute('download')||'download');})"
            + ".catch(function(e){SpShortcutDl.toast('Download failed: '+e);});}"
            + "}catch(e){}},true);"
            + "if(!window.showSaveFilePicker){"
            + "window.showSaveFilePicker=function(opts){return new Promise(function(res){"
            + "var name=(opts&&opts.suggestedName)||'download';var chunks=[];"
            + "res({kind:'file',name:name,"
            + "queryPermission:function(){return Promise.resolve('granted');},"
            + "requestPermission:function(){return Promise.resolve('granted');},"
            + "createWritable:function(){return Promise.resolve({"
            + "write:function(d){chunks.push(d);return Promise.resolve();},"
            + "seek:function(){return Promise.resolve();},"
            + "truncate:function(){chunks=[];return Promise.resolve();},"
            + "close:function(){try{var b=new Blob(chunks);"
            + "window.__spBlobToBridge(b,name);}catch(e){"
            + "SpShortcutDl.toast('Download failed: '+e);}"
            + "return Promise.resolve();}});}});});};}"
            + "var wo=window.open;"
            + "window.open=function(u){try{"
            + "if(typeof u==='string'&&(u.indexOf('blob:')===0||u.indexOf('data:')===0)){"
            + "if(u.indexOf('blob:')===0)window.__spSaveBlob(u,'download','');"
            + "else fetch(u).then(function(r){return r.blob();})"
            + ".then(function(b){window.__spBlobToBridge(b,'download');});"
            + "return{closed:false,close:function(){},focus:function(){},"
            + "location:{href:u}};}}catch(e){}"
            + "return wo.apply(window,arguments);};"
            + "}catch(e){}})();";
        try { view.evaluateJavascript(js, null); } catch (Exception ignored) { }
    }

    private String safeFileName(String name, String mime) {
        String n = name == null ? "" : name.trim();
        n = n.replaceAll("[\\\\/:*?\"<>|]", "_");
        if (n.isEmpty() || ".".equals(n)) n = "download";
        if (!n.contains(".") && mime != null && !mime.isEmpty()) {
            String ext = MimeTypeMap.getSingleton()
                    .getExtensionFromMimeType(mime.split(";")[0].trim());
            if (ext != null && !ext.isEmpty()) n = n + "." + ext;
        }
        return n;
    }

    private void startDownload(String url, String ua, String cd, String mime) {
        String fileName = safeFileName(
                URLUtil.guessFileName(url, cd, mime), mime);
        String lower = url == null ? "" : url.toLowerCase(Locale.ROOT);
        try {
            if (lower.startsWith("blob:")) {
                toast("Preparing download: " + fileName);
                String js = "(function(){try{"
                        + "if(window.__spSaveBlob){window.__spSaveBlob("
                        + JSONObject.quote(url) + ","
                        + JSONObject.quote(fileName) + ",'');return;}"
                        + "fetch(" + JSONObject.quote(url) + ")"
                        + ".then(function(r){if(!r.ok)throw new Error('HTTP '+r.status);return r.blob();})"
                        + ".then(function(b){window.__spBlobToBridge(b,"
                        + JSONObject.quote(fileName) + ");})"
                        + ".catch(function(e){SpShortcutDl.toast('Download failed: '+e);});"
                        + "}catch(e){SpShortcutDl.toast('Download failed: '+e);}})();";
                web.evaluateJavascript(js, null);
                return;
            }
            if (lower.startsWith("data:")) {
                int comma = url.indexOf(',');
                if (comma < 0) throw new Exception("Bad data link");
                String meta = url.substring(5, comma).toLowerCase(Locale.ROOT);
                String data = url.substring(comma + 1);
                String m = mime;
                if (m == null || m.isEmpty()) {
                    m = meta.split(";")[0];
                    if (m.isEmpty()) m = "application/octet-stream";
                }
                byte[] bytes = meta.contains(";base64")
                        ? Base64.decode(data, Base64.DEFAULT)
                        : URLDecoder.decode(data, "UTF-8")
                                .getBytes(StandardCharsets.UTF_8);
                final String fm = m;
                new Thread(() -> saveBytes(fileName, fm, bytes)).start();
                return;
            }
            DownloadManager.Request req =
                    new DownloadManager.Request(Uri.parse(url));
            if (mime != null && !mime.isEmpty()) req.setMimeType(mime);
            if (ua != null) req.addRequestHeader("User-Agent", ua);
            String cookie = CookieManager.getInstance().getCookie(url);
            if (cookie != null) req.addRequestHeader("Cookie", cookie);
            String referer = web.getUrl();
            if (referer != null && referer.startsWith("http")) {
                req.addRequestHeader("Referer", referer);
            }
            req.setTitle(fileName);
            req.setDescription(item.name + " download");
            req.setNotificationVisibility(
                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            req.setDestinationInExternalPublicDir(
                    Environment.DIRECTORY_DOWNLOADS, fileName);
            req.setAllowedOverMetered(true);
            req.setAllowedOverRoaming(true);
            DownloadManager dm =
                    (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
            if (dm == null) throw new Exception("DownloadManager not available");
            dm.enqueue(req);
            toast("Download started: " + fileName);
        } catch (Exception e) {
            toast("Download failed: " + e.getMessage());
        }
    }

    /** Bytes hamesha public Downloads me (browser jaisa). */
    private void saveBytes(String fileName, String mime, byte[] bytes) {
        String name = safeFileName(fileName, mime);
        String m = (mime == null || mime.isEmpty())
                ? "application/octet-stream" : mime;
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.Downloads.DISPLAY_NAME, name);
                cv.put(MediaStore.Downloads.MIME_TYPE, m);
                cv.put(MediaStore.Downloads.RELATIVE_PATH,
                        Environment.DIRECTORY_DOWNLOADS);
                cv.put(MediaStore.Downloads.IS_PENDING, 1);
                Uri uri = getContentResolver().insert(
                        MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                if (uri == null) throw new Exception("No space in Downloads");
                try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                    if (out == null) throw new Exception("Could not open file");
                    out.write(bytes);
                }
                cv.clear();
                cv.put(MediaStore.Downloads.IS_PENDING, 0);
                getContentResolver().update(uri, cv, null, null);
            } else {
                File dir = Environment.getExternalStoragePublicDirectory(
                        Environment.DIRECTORY_DOWNLOADS);
                //noinspection ResultOfMethodCallIgnored
                dir.mkdirs();
                File out = new File(dir, name);
                int n = 1;
                while (out.exists()) {
                    int dot = name.lastIndexOf('.');
                    String alt = dot > 0
                            ? name.substring(0, dot) + " (" + n + ")"
                                    + name.substring(dot)
                            : name + " (" + n + ")";
                    out = new File(dir, alt);
                    n++;
                }
                try (OutputStream os = new FileOutputStream(out)) {
                    os.write(bytes);
                }
            }
            runOnUiThread(() -> toast("Saved: " + name + " (Downloads folder)"));
        } catch (Exception e) {
            runOnUiThread(() ->
                    toast("Download could not be saved: " + e.getMessage()));
        }
    }

    // ---------------- BG Play ----------------

    private void updateBgService() {
        try {
            Intent i = new Intent(this, BgService.class);
            i.putExtra(ShortcutStore.EXTRA_ID, item.id);
            i.putExtra("name", item.name);
            if (item.bgPlay) {
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
                else startService(i);
            } else {
                stopService(i);
            }
        } catch (Exception ignored) { }
    }

    /** BG Play keep-alive: chhoti si notification ke saath process
     *  zinda rehta hai taaki media background me chalta rahe. */
    public static class BgService extends Service {
        @Override
        public int onStartCommand(Intent intent, int flags, int startId) {
            String name = intent == null ? "SP WEB OS"
                    : intent.getStringExtra("name");
            if (name == null) name = "SP WEB OS";
            try {
                NotificationManager nm =
                        (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                if (Build.VERSION.SDK_INT >= 26 && nm != null) {
                    nm.createNotificationChannel(new NotificationChannel(
                            "sp_bg_play", "Background play",
                            NotificationManager.IMPORTANCE_LOW));
                }
                Intent open = new Intent(this, ShortcutActivity.class);
                if (intent != null) {
                    open.putExtra(ShortcutStore.EXTRA_ID,
                            intent.getStringExtra(ShortcutStore.EXTRA_ID));
                }
                open.addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT
                        | Intent.FLAG_ACTIVITY_NEW_TASK);
                PendingIntent pi = PendingIntent.getActivity(this, 7, open,
                        PendingIntent.FLAG_UPDATE_CURRENT
                                | PendingIntent.FLAG_IMMUTABLE);
                Notification.Builder b = Build.VERSION.SDK_INT >= 26
                        ? new Notification.Builder(this, "sp_bg_play")
                        : new Notification.Builder(this);
                Notification n = b.setContentTitle(name)
                        .setContentText("Background play is on")
                        .setSmallIcon(android.R.drawable.stat_sys_download_done)
                        .setContentIntent(pi)
                        .setOngoing(true)
                        .build();
                if (Build.VERSION.SDK_INT >= 29) {
                    startForeground(7101, n,
                            android.content.pm.ServiceInfo
                                    .FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
                } else {
                    startForeground(7101, n);
                }
            } catch (Exception ignored) { }
            return START_STICKY;
        }

        @Override
        public IBinder onBind(Intent intent) {
            return null;
        }
    }

    // ---------------- lifecycle ----------------

    @Override
    protected void onActivityResult(int requestCode, int resultCode,
                                    Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_FILE && fileCallback != null) {
            Uri[] result = null;
            if (resultCode == RESULT_OK && data != null) {
                if (data.getClipData() != null
                        && data.getClipData().getItemCount() > 0) {
                    result = new Uri[data.getClipData().getItemCount()];
                    for (int i = 0; i < result.length; i++) {
                        result[i] = data.getClipData().getItemAt(i).getUri();
                    }
                } else if (data.getData() != null) {
                    result = new Uri[]{data.getData()};
                }
            }
            fileCallback.onReceiveValue(result);
            fileCallback = null;
        }
    }

    @Override
    public void onBackPressed() {
        if (customView != null) {
            if (customCallback != null) customCallback.onCustomViewHidden();
            return;
        }
        if (web != null && web.canGoBack()) {
            web.goBack();
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onPause() {
        saveSession(web == null ? null : web.getUrl());
        try { CookieManager.getInstance().flush(); } catch (Exception ignored) { }
        if (web != null && !item.bgPlay) web.onPause();
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (web != null) web.onResume();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (web != null) web.saveState(outState);
    }

    @Override
    protected void onDestroy() {
        if (web != null) {
            try {
                ViewGroup parent = (ViewGroup) web.getParent();
                if (parent != null) parent.removeView(web);
                web.destroy();
            } catch (Exception ignored) { }
            web = null;
        }
        super.onDestroy();
    }
}
