package com.sp.webos.template;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.app.PictureInPictureParams;
import android.content.ClipData;
import android.content.ContentValues;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.util.Rational;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Parcel;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.GeolocationPermissions;
import android.webkit.JavascriptInterface;
import android.net.http.SslError;
import android.webkit.SslErrorHandler;
import android.webkit.WebResourceError;
import android.webkit.PermissionRequest;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * SP WEB OS template app — a mini-browser shell.
 * Loads assets/index.html in a full-screen WebView and gives the page
 * browser-like powers: camera/mic (WebRTC), geolocation, file upload,
 * downloads, HTML5 fullscreen video and notifications permission.
 * Every power is still granted at runtime, exactly like a browser:
 * the page asks, Android shows its permission dialog, the user decides.
 */
public class MainActivity extends Activity {

    private static final int REQ_FILE_CHOOSER = 1001;
    private static final int REQ_WEB_PERMS = 1002;
    private static final int REQ_GEO_PERMS = 1003;
    private static final int REQ_NOTIFY_PERM = 1004;

    private WebView webView;
    private FrameLayout rootLayout;
    private FrameLayout webFrame;
    private ProgressBar loadProgress;
    private boolean pageLoading;
    // v6.3: draggable star ki haalat (edge + unchai, prefs me save)
    private TextView starView;
    private int starEdge = 1; // 0 = left kinara, 1 = right kinara
    private float starYFrac = 0.02f;
    private boolean starDragging;
    // v6.3: session restore ke baad scroll wapas lagana hai
    private boolean restoreScrollPending;
    private int pendingScrollX, pendingScrollY;
    private boolean homeSessionCleared;
    private View errorOverlay;
    private TextView errorText;
    private String lastFailedUrl;

    private ValueCallback<Uri[]> filePathCallback;
    private PermissionRequest pendingWebRequest;
    private GeolocationPermissions.Callback pendingGeoCallback;
    private String pendingGeoOrigin;
    private boolean notifyAsked = false;

    private View customView;
    private WebChromeClient.CustomViewCallback customViewCallback;

    // v5.3 tak features builder ke likhe assets/config.json se aate the.
    // v6.0: config.json sirf type/url + PANEL DEFAULTS deta hai — asal
    // on/off haalat ab app ke andar ke secret panel (SharedPreferences
    // "sp_panel") me rehti hai aur LIVE badalti hai. Purane flat keys
    // (fullscreen/adBlock/...) config me milein to woh bhi seed ban
    // jate hain, taaki v5.3 se bane apps bilkul waise hi chalein.
    private String cfgType = "html";
    private String cfgUrl = "";
    private JSONObject cfgPanelDefaults;
    private boolean cfgSeedFull, cfgSeedAd, cfgSeedHist, cfgSeedGest, cfgSeedNight;
    private boolean cfgSeedHasFull, cfgSeedHasAd, cfgSeedHasHist, cfgSeedHasGest, cfgSeedHasNight;

    // ---- Panel ki LIVE haalat (sp_panel prefs ke mirror fields) ----
    private static final String PANEL_PREFS = "sp_panel";
    private boolean pNight, pFull, pBg, pPip, pAd, pGest, pHist, pDesk;
    // v6.5.1: lambi neend ke baad resume par soft reload (default OFF).
    private boolean pWakeRefresh;
    private long pausedAt;
    private String defaultUa;
    private boolean inPip;
    private boolean bgServiceOn;
    private boolean panelReloadNeeded;
    private View panelOverlay;
    private int panelTab = 0; // 0=History, 1=App Lock
    // v6.1: App Lock (app level) — haalat sp_panel me (lock on/off +
    // PIN ka SHA-256 hash; asli PIN kabhi save nahi hota).
    private boolean pLock;
    private String pPinHash = "";
    private boolean sessionLocked;
    private long backgroundAt;
    private View lockOverlay;
    private int lockFormMode; // panel ke lock form ki haalat: 0=main, 2=PIN badlo
    private LinearLayout panelBtnGrid;
    private FrameLayout panelContent;
    private ListView panelHistList;
    private TextView panelHistEmpty;
    private JSONArray historyShown;
    private static final String HISTORY_PREFS = "sp_url_history";
    private static final String HISTORY_KEY = "entries";
    private static final int HISTORY_CAP = 200;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        loadConfig();

        rootLayout = new FrameLayout(this);
        webView = new WebView(this);
        // v6.3: browser bar (back/forward/reload/address/Go) hata
        // diya gaya — upar sirf patli si blue progress line rehti
        // hai, neeche WebView. Panel/lock overlays rootLayout par
        // hi aate hain (poori screen dhakte hain); ⭐ star webFrame
        // ke kinare par rehta hai aur drag karke idhar-udhar ho
        // sakta hai.
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        loadProgress = new ProgressBar(this, null,
                android.R.attr.progressBarStyleHorizontal);
        loadProgress.setMax(100);
        loadProgress.setProgressTintList(ColorStateList.valueOf(0xFF2196F3));
        loadProgress.setProgressBackgroundTintList(
                ColorStateList.valueOf(0xFFE3F2FD));
        loadProgress.setVisibility(View.GONE);
        column.addView(loadProgress, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(3)));
        webFrame = new FrameLayout(this);
        webFrame.addView(webView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        column.addView(webFrame, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        rootLayout.addView(column, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(rootLayout);

        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setGeolocationEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        s.setAllowFileAccessFromFileURLs(true);
        s.setAllowUniversalAccessFromFileURLs(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setSupportZoom(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        // v6.2 "could not load" ilaaj: jo page Chrome me khulta hai
        // woh yahan bhi khule — cookies (third-party samet, login
        // wali sites ke liye), windows/popups, images, text encoding
        // sab browser jaisa. Mixed content hamesha allow hai: kuchh
        // https pages http resources mangte hain aur compatibility
        // mode unhe rok kar page tod deta tha (trade-off: halki si
        // security kam, lekin ye user ke apne chune hue pages hain).
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        s.setSupportMultipleWindows(true);
        s.setLoadsImagesAutomatically(true);
        s.setBlockNetworkImage(false);
        s.setBlockNetworkLoads(false);
        s.setDefaultTextEncodingName("UTF-8");
        s.setTextZoom(100);
        if (Build.VERSION.SDK_INT >= 26) s.setSafeBrowsingEnabled(true);
        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(webView, true);

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                if (url == null) return true;
                String u = url.toLowerCase(Locale.ROOT);
                if (u.startsWith("http://") || u.startsWith("https://")
                        || u.startsWith("file://") || u.startsWith("about:")
                        || u.startsWith("blob:") || u.startsWith("data:")) {
                    return false; // load inside the WebView
                }
                // tel:, mailto:, sms:, geo:, intent:, market: -> Android ko do.
                // intent:// ke andar chhupa browser_fallback_url bhi try karo.
                try {
                    if (u.startsWith("intent:")) {
                        Intent intent = Intent.parseUri(url, Intent.URI_INTENT_SCHEME);
                        try {
                            startActivity(intent);
                            return true;
                        } catch (Exception e) {
                            String fb = intent.getStringExtra("browser_fallback_url");
                            if (fb != null && !fb.isEmpty()) view.loadUrl(fb);
                            return true;
                        }
                    }
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this,
                            "Could not open this link: " + url, Toast.LENGTH_LONG).show();
                }
                return true;
            }

            @Override
            public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
                super.onPageStarted(view, url, favicon);
                pageLoading = true;
                hideError();
                // v6.3.1: download shim page shuru hote hi lagao,
                // sirf finish par nahi — SPA page finish se pehle
                // hi download mang sakta hai. Injection purane
                // document me chali jaye to delayed retries naye
                // document me laga dete hain; guard duplicate rokta hai.
                injectDownloadShim(view);
                injectDownloadShimSoon(view);
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request,
                                        WebResourceError error) {
                super.onReceivedError(view, request, error);
                // Sirf main page ki galti par error screen — chhoti
                // sub-resource fail ho to page phir bhi chalta rahe.
                if (request != null && request.isForMainFrame()) {
                    String msg = error == null ? "" : String.valueOf(error.getDescription());
                    showError(request.getUrl() == null ? view.getUrl()
                            : request.getUrl().toString(), msg);
                }
            }

            // onReceivedHttpError par koi toast nahi (v6.3.1):
            // server ka jawab (403/404 jaisa) page khud dikhata
            // hai aur kaam aksar chalta rehta hai — upar se toast
            // sirf pareshan karta tha. Asli network fail par
            // onReceivedError wala error screen pehle jaisa hai.

            @Override
            public void onReceivedSslError(WebView view, SslErrorHandler handler,
                                           SslError error) {
                // Andha proceed NAHI: user ko saaf batao aur faisla
                // usi ka. Cancel = page nahi khulega (surakshit).
                String what = "has a certificate problem";
                if (error != null) {
                    switch (error.getPrimaryError()) {
                        case SslError.SSL_EXPIRED: what = "has an expired certificate"; break;
                        case SslError.SSL_IDMISMATCH: what = "has a certificate for a different site name"; break;
                        case SslError.SSL_NOTYETVALID: what = "has a certificate that is not valid yet"; break;
                        case SslError.SSL_UNTRUSTED: what = "has an untrusted certificate"; break;
                        default: break;
                    }
                }
                String host = "";
                try { host = Uri.parse(error.getUrl()).getHost(); } catch (Exception ignored) { }
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("⚠️ Security warning")
                        .setMessage((host == null || host.isEmpty() ? "This website" : host)
                                + " " + what + ".\n\nContinuing may be risky. Open it anyway?")
                        .setPositiveButton("Open anyway", (d, w) -> handler.proceed())
                        .setNegativeButton("Cancel", (d, w) -> handler.cancel())
                        .setOnCancelListener(d -> handler.cancel())
                        .show();
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                // Ad Block (v6.0: panel ki LIVE haalat dekhta hai):
                // ad/tracker host ki sub-resource requests typed khaali
                // jawab se rok do. Page ka main-frame document KABHI
                // nahi rukta, aur video ki asal media (googlevideo)
                // bhi nahi — warna YouTube player ad ke intezaar me
                // atak jata tha (purana stall wala bug).
                if (pAd && request != null && !request.isForMainFrame()) {
                    try {
                        Uri u = request.getUrl();
                        if (u != null) {
                            String host = u.getHost();
                            if (host != null && !host.endsWith("googlevideo.com")
                                    && isAdHost(host)) {
                                return emptyAdResponse(u.getPath());
                            }
                        }
                    } catch (Exception ignored) { }
                }
                return null;
            }

            @Override
            public void doUpdateVisitedHistory(WebView view, String url, boolean isReload) {
                super.doUpdateVisitedHistory(view, url, isReload);
                if (pHist && !isReload) recordHistory(url, view.getTitle());
                // v6.3.1: in-page navigation ke baad bhi shim
                // dobara check karo — guard ek hi document me
                // duplicate nahi lagne deta, aur site ne download
                // hooks badal diye hon to repair ho jate hain.
                // v6.4.1: shim page ki history ko bilkul nahi
                // chhoota — site ka apna router bina rukawat chalta
                // hai (Chats se Feed jaisi tab navigation theek).
                injectDownloadShim(view);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                // Title ab pakka mil gaya hoga — history entry tazaa karo.
                if (pHist) recordHistory(url, view.getTitle());
                pageLoading = false;
                // v6.3: cookies turant disk par (login bacha rahe),
                // restore ke baad scroll wapas, aur session save.
                flushCookies();
                boolean wasRestore = restoreScrollPending;
                if (wasRestore) {
                    restoreScrollPending = false;
                    final int sx = pendingScrollX;
                    final int sy = pendingScrollY;
                    view.postDelayed(() -> {
                        try { view.scrollTo(sx, sy); } catch (Exception ignored) { }
                    }, 200);
                } else {
                    homeSessionCleared = false;
                    saveSession();
                }
                // v6.2.1: blob/save-picker download shim (Muse jaise
                // attachment downloads ke liye) — har page par, guard
                // ke saath taaki dobara na lage.
                injectDownloadShim(view);
                // Night mode: naye page par bhi (bina reload ke).
                if (pNight) applyNightCss(view, true);
                // Ask for the notifications permission once, like browsers do.
                if (!notifyAsked && Build.VERSION.SDK_INT >= 33
                        && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED) {
                    notifyAsked = true;
                    requestPermissions(
                            new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIFY_PERM);
                }
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {

            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                super.onProgressChanged(view, newProgress);
                if (loadProgress != null) {
                    loadProgress.setProgress(newProgress);
                    loadProgress.setVisibility(newProgress >= 100 ? View.GONE : View.VISIBLE);
                }
                if (newProgress >= 100) pageLoading = false;
            }

            @Override
            public boolean onCreateWindow(WebView view, boolean isDialog,
                                          boolean isUserGesture, android.os.Message resultMsg) {
                // target=_blank / window.open — nayi window ki jagah
                // wahi page isi WebView me kholo (link gum nahi hoga).
                WebView.HitTestResult hit = view.getHitTestResult();
                String url = hit == null ? null : hit.getExtra();
                if (url != null && !url.isEmpty()) {
                    view.loadUrl(url);
                    return true;
                }
                // v6.2.1: popup/temp window ko bhi poori taakat do —
                // pehle isme JS, bridge aur download listener hi nahi
                // the, isliye window.open se aaya download (jaise Muse
                // attachment) yahin gum ho jata tha.
                WebView temp = new WebView(MainActivity.this);
                WebSettings ts = temp.getSettings();
                ts.setJavaScriptEnabled(true);
                ts.setDomStorageEnabled(true);
                ts.setAllowFileAccess(true);
                ts.setAllowContentAccess(true);
                ts.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
                ts.setJavaScriptCanOpenWindowsAutomatically(true);
                ts.setSupportMultipleWindows(true);
                CookieManager.getInstance().setAcceptThirdPartyCookies(temp, true);
                temp.addJavascriptInterface(new SpWebOsBridge(), "SpWebOS");
                temp.setDownloadListener((dlUrl, dlUa, dlCd, dlMime, dlLen) ->
                        startDownload(temp, dlUrl, dlUa, dlCd, dlMime));
                temp.setWebChromeClient(new WebChromeClient() {
                    @Override
                    public boolean onShowFileChooser(WebView v,
                            ValueCallback<Uri[]> callback, FileChooserParams params) {
                        return handleFileChooser(callback, params);
                    }
                });
                temp.setWebViewClient(new WebViewClient() {
                    @Override
                    public boolean shouldOverrideUrlLoading(WebView v, String u) {
                        if (u == null) return true;
                        if (u.startsWith("blob:") || u.startsWith("data:")) {
                            // Popup me khula blob/data = download hi hai.
                            startDownload(v, u, null, null, null);
                            return true;
                        }
                        webView.loadUrl(u);
                        return true;
                    }
                    @Override
                    public void onPageStarted(WebView v, String u,
                                              android.graphics.Bitmap favicon) {
                        injectDownloadShim(v);
                        injectDownloadShimSoon(v);
                    }
                    @Override
                    public void doUpdateVisitedHistory(WebView v, String u,
                                                       boolean isReload) {
                        injectDownloadShim(v);
                    }
                    @Override
                    public void onPageFinished(WebView v, String u) {
                        injectDownloadShim(v);
                    }
                });
                WebView.WebViewTransport transport =
                        (WebView.WebViewTransport) resultMsg.obj;
                transport.setWebView(temp);
                resultMsg.sendToTarget();
                return true;
            }

            // ---- Camera / mic for WebRTC (getUserMedia) ----
            @Override
            public void onPermissionRequest(PermissionRequest request) {
                List<String> androidPerms = new ArrayList<>();
                boolean grantedSomethingDirect = false;
                for (String res : request.getResources()) {
                    if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(res)) {
                        androidPerms.add(Manifest.permission.CAMERA);
                    } else if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(res)) {
                        androidPerms.add(Manifest.permission.RECORD_AUDIO);
                    } else {
                        grantedSomethingDirect = true; // e.g. protected media / midi
                    }
                }
                if (androidPerms.isEmpty()) {
                    request.grant(request.getResources());
                    return;
                }
                if (allGranted(androidPerms)) {
                    request.grant(request.getResources());
                    return;
                }
                if (pendingWebRequest != null) {
                    // One prompt at a time; deny extras (page can retry).
                    if (!grantedSomethingDirect) request.deny();
                    else request.grant(request.getResources());
                    return;
                }
                pendingWebRequest = request;
                requestPermissions(androidPerms.toArray(new String[0]), REQ_WEB_PERMS);
            }

            @Override
            public void onPermissionRequestCanceled(PermissionRequest request) {
                if (pendingWebRequest == request) pendingWebRequest = null;
            }

            // ---- Location for navigator.geolocation ----
            @Override
            public void onGeolocationPermissionsShowPrompt(
                    String origin, GeolocationPermissions.Callback callback) {
                if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                        == PackageManager.PERMISSION_GRANTED
                        || checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
                        == PackageManager.PERMISSION_GRANTED) {
                    callback.invoke(origin, true, false);
                    return;
                }
                pendingGeoCallback = callback;
                pendingGeoOrigin = origin;
                requestPermissions(new String[]{
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION}, REQ_GEO_PERMS);
            }

            // ---- File upload: <input type="file"> ----
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback,
                                             FileChooserParams params) {
                return handleFileChooser(callback, params);
            }

            // ---- HTML5 fullscreen (video) ----
            @Override
            public void onShowCustomView(View view, CustomViewCallback callback) {
                if (customView != null) {
                    callback.onCustomViewHidden();
                    return;
                }
                customView = view;
                customViewCallback = callback;
                view.setBackgroundColor(Color.BLACK);
                webFrame.addView(view, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                webView.setVisibility(View.GONE);
                getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            }

            @Override
            public void onHideCustomView() {
                exitFullscreen();
            }
        });

        // ---- Downloads (http/https/blob/data — v6.2) ----
        webView.setDownloadListener((url, userAgent, contentDisposition, mimeType, contentLength) ->
                startDownload(webView, url, userAgent, contentDisposition, mimeType));

        // ---- SpWebOS JS bridge: notifications + background keep-alive ----
        NotifyHelper.ensureChannel(this);
        webView.addJavascriptInterface(new SpWebOsBridge(), "SpWebOS");

        // ---- v6.0: panel state seed/load, phir LIVE vyavhaar ----
        seedPanelIfNeeded();
        loadPanelState();
        // Kuchh sites WebView wala "; wv" nishaan dekh kar page rok
        // deti hain ("could not load") — Chrome jaisa UA rakho.
        defaultUa = s.getUserAgentString().replace("; wv", "");
        s.setUserAgentString(pDesk ? DESKTOP_UA : defaultUa);
        applyNightMode();
        // v6.1: App Lock ON ho to app lock screen ke peeche se shuru
        // hota hai — jab tak PIN na khule, WebView INVISIBLE rehta
        // hai, page ka kuch dikh hi nahi sakta.
        sessionLocked = pLock;
        if (sessionLocked) webView.setVisibility(View.INVISIBLE);
        if (pFull) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            applyImmersive();
        }
        // v6.3: pichhla session ho to wahi khule (page + back/
        // forward history + scroll); na ho to aam shuruaat.
        if (!restoreSession()) {
            webView.loadUrl(homeUrl());
        }
        installEdgeGestures();  // listener hamesha; gate panel state par hai
        addSecretStar();        // ⭐ star ab HAR app me — yahi panel ka darwaza hai
        updateBgService();      // BG Play default ON ho to service shuru
        if (sessionLocked) showLockScreen();  // v6.1: lock screen sabse upar
    }


    // ---------------- error screen

    /** Page load fail ho to dead-end ki jagah saaf error + Retry. */
    private void showError(String url, String detail) {
        pageLoading = false;
        lastFailedUrl = url;
        if (errorOverlay == null) {
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.CENTER);
            col.setPadding(dp(28), dp(28), dp(28), dp(28));
            col.setBackgroundColor(0xFFFAFAFA);
            TextView icon = new TextView(this);
            icon.setText("⚠️");
            icon.setTextSize(40);
            icon.setGravity(Gravity.CENTER);
            col.addView(icon);
            TextView title = new TextView(this);
            title.setText("Page could not load");
            title.setTextSize(18);
            title.setTextColor(0xFF212121);
            title.setTypeface(null, android.graphics.Typeface.BOLD);
            title.setGravity(Gravity.CENTER);
            col.addView(title, lpWrap(10));
            errorText = new TextView(this);
            errorText.setTextSize(13);
            errorText.setTextColor(0xFF616161);
            errorText.setGravity(Gravity.CENTER);
            col.addView(errorText, lpWrap(8));
            Button retry = new Button(this);
            retry.setText("↻ Retry");
            retry.setAllCaps(false);
            retry.setOnClickListener(v -> {
                hideError();
                if (lastFailedUrl != null && !lastFailedUrl.isEmpty()) {
                    webView.loadUrl(lastFailedUrl);
                } else {
                    webView.reload();
                }
            });
            col.addView(retry, lpWrap(16));
            errorOverlay = col;
            webFrame.addView(errorOverlay, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
        }
        if (errorText != null) {
            errorText.setText((url == null ? "" : url)
                    + (detail == null || detail.isEmpty() ? ""
                            : "\n\n" + detail));
        }
        errorOverlay.setVisibility(View.VISIBLE);
        errorOverlay.bringToFront();
        if (starView != null) starView.bringToFront();
    }

    private void hideError() {
        if (errorOverlay != null) errorOverlay.setVisibility(View.GONE);
    }

    // ---------------- v6.3: session restore + cookies

    private static final String SESSION_PREFS = "sp_session";
    private static final String SESSION_FILE = "webview_state.bin";
    private static final int SESSION_MAX_BYTES = 512 * 1024;

    /** App ka shuruaati page (config ke hisaab se). */
    private String homeUrl() {
        return "url".equals(cfgType)
                ? (cfgUrl.isEmpty() ? "https://example.com" : cfgUrl)
                : "file:///android_asset/index.html";
    }

    private void flushCookies() {
        try { CookieManager.getInstance().flush(); } catch (Exception ignored) { }
    }

    /** Current page + back/forward history + scroll save karo,
     *  taaki app dobara khulne par wahi session wapas aaye.
     *  WebView state Bundle ko Parcel se private file me likhte
     *  hain; state bahut badi ho jaye to file hata kar sirf
     *  last URL + scroll wala fallback rehta hai. */
    private void saveSession() {
        if (webView == null || homeSessionCleared) return;
        try {
            String url = webView.getUrl();
            if (url == null || url.isEmpty() || url.startsWith("about:")) return;
            getSharedPreferences(SESSION_PREFS, MODE_PRIVATE).edit()
                    .putString("last_url", url)
                    .putInt("scroll_x", webView.getScrollX())
                    .putInt("scroll_y", webView.getScrollY())
                    .apply();
            Bundle state = new Bundle();
            webView.saveState(state);
            Parcel parcel = Parcel.obtain();
            try {
                state.writeToParcel(parcel, 0);
                byte[] bytes = parcel.marshall();
                if (bytes.length <= SESSION_MAX_BYTES) {
                    File tmp = new File(getFilesDir(), SESSION_FILE + ".tmp");
                    try (FileOutputStream out = new FileOutputStream(tmp)) {
                        out.write(bytes);
                    }
                    File dst = new File(getFilesDir(), SESSION_FILE);
                    // rename fail ho to purani state hi rehti hai;
                    // last_url fallback to hai hi.
                    if (!tmp.renameTo(dst)) tmp.delete();
                } else {
                    new File(getFilesDir(), SESSION_FILE).delete();
                }
            } finally {
                parcel.recycle();
            }
        } catch (Exception ignored) { }
    }

    /** Saved session wapas lao. True = session mil gaya (page
     *  restore/load ho raha hai); false = koi session nahi,
     *  caller aam shuruaati page khole. */
    private boolean restoreSession() {
        try {
            SharedPreferences sp =
                    getSharedPreferences(SESSION_PREFS, MODE_PRIVATE);
            pendingScrollX = sp.getInt("scroll_x", 0);
            pendingScrollY = sp.getInt("scroll_y", 0);
            File f = new File(getFilesDir(), SESSION_FILE);
            if (f.isFile() && f.length() > 0
                    && f.length() <= SESSION_MAX_BYTES) {
                byte[] bytes = new byte[(int) f.length()];
                int off = 0;
                try (FileInputStream in = new FileInputStream(f)) {
                    while (off < bytes.length) {
                        int n = in.read(bytes, off, bytes.length - off);
                        if (n < 0) break;
                        off += n;
                    }
                }
                if (off == bytes.length) {
                    Parcel parcel = Parcel.obtain();
                    try {
                        parcel.unmarshall(bytes, 0, bytes.length);
                        parcel.setDataPosition(0);
                        Bundle state =
                                Bundle.CREATOR.createFromParcel(parcel);
                        state.setClassLoader(getClassLoader());
                        if (webView.restoreState(state) != null) {
                            restoreScrollPending = true;
                            return true;
                        }
                    } finally {
                        parcel.recycle();
                    }
                }
            }
            // State file na ho/kharab ho to last URL + scroll.
            String last = sp.getString("last_url", "");
            if (last != null && (last.startsWith("http://")
                    || last.startsWith("https://")
                    || last.startsWith("file://"))) {
                restoreScrollPending = true;
                webView.loadUrl(last);
                return true;
            }
        } catch (Exception ignored) { }
        restoreScrollPending = false;
        return false;
    }

    /** Home jaane par purana session saaf — agli baar app
     *  shuruaati page se hi khulega. */
    private void clearSession() {
        try {
            new File(getFilesDir(), SESSION_FILE).delete();
        } catch (Exception ignored) { }
        try {
            getSharedPreferences(SESSION_PREFS, MODE_PRIVATE)
                    .edit().clear().apply();
        } catch (Exception ignored) { }
        restoreScrollPending = false;
        // Home page finish hone tak saveSession ruka rahe, warna
        // onPause purane page ko hi session bana dega.
        homeSessionCleared = true;
    }

    // ---------------- v6.2: downloads (http/https/blob/data)

    /** Download shuru karo — type ke hisaab se sahi rasta:
     *  http/https = DownloadManager (cookie/UA ke saath),
     *  blob: = page se hi file padhkar save, data: = seedha decode.
     *  Baaki schemes Android ko; kuch na bane to saaf error toast. */
    private void startDownload(WebView source, String url, String userAgent,
                               String contentDisposition, String mimeType) {
        if (url == null || url.isEmpty()) {
            Toast.makeText(this, "❌ Empty download link", Toast.LENGTH_LONG).show();
            return;
        }
        String lower = url.toLowerCase(Locale.ROOT);
        String fileName = safeFileName(
                URLUtil.guessFileName(url, contentDisposition, mimeType), mimeType);
        try {
            if (lower.startsWith("http://") || lower.startsWith("https://")) {
                DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url));
                if (mimeType != null && !mimeType.isEmpty()) req.setMimeType(mimeType);
                // UA listener se na mile to source WebView ka UA lo
                // (popup window se aaye download me bhi sahi jaye).
                String ua = userAgent;
                if (ua == null && source != null) {
                    ua = source.getSettings().getUserAgentString();
                }
                if (ua != null) req.addRequestHeader("User-Agent", ua);
                String cookie = CookieManager.getInstance().getCookie(url);
                if (cookie != null && !cookie.isEmpty()) {
                    req.addRequestHeader("Cookie", cookie);
                }
                String referer = source != null ? source.getUrl()
                        : (webView == null ? null : webView.getUrl());
                if (referer != null && referer.startsWith("http")) {
                    req.addRequestHeader("Referer", referer);
                }
                req.setTitle(fileName);
                req.setDescription("SP WEB OS download");
                req.setNotificationVisibility(
                        DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                req.setDestinationInExternalPublicDir(
                        Environment.DIRECTORY_DOWNLOADS, fileName);
                req.setAllowedOverMetered(true);
                req.setAllowedOverRoaming(true);
                DownloadManager dm = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
                if (dm == null) throw new Exception("Download manager unavailable");
                dm.enqueue(req);
                Toast.makeText(this, "⬇️ Download started: " + fileName
                        + " (in Downloads)", Toast.LENGTH_LONG).show();
            } else if (lower.startsWith("blob:")) {
                downloadBlob(source, url, fileName, mimeType);
            } else if (lower.startsWith("data:")) {
                downloadDataUrl(url, fileName, mimeType);
            } else {
                // ftp:/magnet:/market: jaisi schemes — Android ke
                // kisi app ko de do; koi na mile to saaf error.
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                } catch (Exception e) {
                    Toast.makeText(this,
                            "❌ This download type is not supported: "
                                    + url.substring(0, Math.min(60, url.length()))
                                    + " (" + e + ")",
                            Toast.LENGTH_LONG).show();
                }
            }
        } catch (Exception e) {
            Toast.makeText(this, "❌ Download failed: " + e,
                    Toast.LENGTH_LONG).show();
        }
    }

    /** blob: URL sirf page ke andar zinda hota hai — page se hi
     *  fetch karke base64 me bridge ko bhejo, wahan file banti hai. */
    private void downloadBlob(WebView source, String url, String fileName, String mimeType) {
        WebView view = source != null ? source : webView;
        if (view == null) {
            Toast.makeText(this,
                    "❌ Download failed: page is no longer available",
                    Toast.LENGTH_LONG).show();
            return;
        }
        Toast.makeText(this, "⬇️ Preparing download: " + fileName,
                Toast.LENGTH_SHORT).show();
        // v6.3.1: pehle shim pakka lagao (registry wala rasta),
        // phir save mangao. Shim kisi wajah se na laga ho to bhi
        // neeche wala JS khud fetch + FileReader se bridge tak
        // pahunchta hai — pehle __spBlobToBridge na mile to
        // download chupchaap gum ho jata tha.
        injectDownloadShim(view);
        String js = "(function(){try{"
                + "var u=" + JSONObject.quote(url) + ";"
                + "var name=" + JSONObject.quote(fileName) + ";"
                + "var mime=" + JSONObject.quote(mimeType == null ? "" : mimeType) + ";"
                + "if(window.__spSaveBlob){"
                + "window.__spSaveBlob(u,name,mime).catch(function(){});return;}"
                + "fetch(u).then(function(r){"
                + "if(!r.ok)throw new Error('HTTP '+r.status);return r.blob();})"
                + ".then(function(b){"
                + "if(b.size>33554432)throw new Error('File too large (over 32 MB)');"
                + "var fr=new FileReader();"
                + "fr.onload=function(){try{var t=String(fr.result);"
                + "var i=t.indexOf(',');"
                + "if(i<0)throw new Error('Could not read file data');"
                + "SpWebOS.saveDownload(name,mime||b.type||'',t.substring(i+1));"
                + "}catch(e){SpWebOS.toast('❌ Download failed: '"
                + "+(e&&e.message?e.message:e));}};"
                + "fr.onerror=function(){SpWebOS.toast('❌ Download failed: '"
                + "+(fr.error&&fr.error.message?fr.error.message:'could not read file'))};"
                + "fr.readAsDataURL(b);})"
                + ".catch(function(e){SpWebOS.toast('❌ Download failed: '"
                + "+(e&&e.message?e.message:e));});"
                + "}catch(e){SpWebOS.toast('❌ Download failed: '"
                + "+(e&&e.message?e.message:e));}})();";
        try {
            view.evaluateJavascript(js, null);
        } catch (Exception e) {
            Toast.makeText(this, "❌ Download failed: " + e,
                    Toast.LENGTH_LONG).show();
        }
    }

    /** v6.3.1 download shim (v6.2.1 wala mazboot kiya gaya) —
     *  Muse jaise sites attachment ko fetch karke blob banate
     *  hain, phir <a> click (download attribute ho ya na ho),
     *  window.open(blob:/data:) ya showSaveFilePicker se save
     *  mangte hain — WebView me ye raste aksar chupchaap fail
     *  ho jate the, jabki direct https link theek chalta tha.
     *  Shim:
     *  1) createObjectURL wale blob yaad rakhta hai (revoke ke
     *     baad bhi; cap: aakhiri 8 blob, kul 64 MB — Go phone
     *     ki memory bandhi rahe);
     *  2) blob:/data: wale har <a> click ko (download attribute
     *     ho ya na ho) bridge se save karta hai — aam http/https
     *     navigation links bilkul nahi rukte;
     *  3) window.open(blob:/data:) ko download bana deta hai;
     *  4) showSaveFilePicker ka poora fallback deta hai
     *     (WritableStream wala, taaki pipeTo/getWriter bhi chale;
     *     write/seek/truncate/close/abort sab);
     *  5) har fail par wajah ke saath saaf English toast —
     *     chupchaap fail kabhi nahi.
     *  Guard document se bandha hai: naye document me shim phir
     *  lagta hai, ek hi document me duplicate nahi hota, aur
     *  dobara injection par site ke badle hue download hooks
     *  repair ho jate hain (registry aur click listener dobara
     *  nahi bante). Injection onPageStarted,
     *  doUpdateVisitedHistory aur onPageFinished — teeno par.
     *  v6.4.1: shim page ki history ko bilkul nahi chhoota —
     *  pehle ke history hooks site ke router ko bypass karke
     *  in-page tab navigation (Chats se Feed) tod dete the. */
    private void injectDownloadShim(WebView view) {
        if (view == null) return;
        String js = "(function(){try{"
            + "var st=window.__spDlShimState;"
            + "if(st&&st.doc===document){st.repair();return;}"
            + "var reg={},order=[],regBytes=0;"
            + "var origCo=URL.createObjectURL.bind(URL);"
            + "var origRo=URL.revokeObjectURL.bind(URL);"
            + "var origOpen=window.open;"
            + "function errText(e){return e&&e.message?String(e.message):String(e);}"
            + "function fail(e){var m=errText(e);try{e.__spToasted=1;}catch(x){}try{SpWebOS.toast('❌ Download failed: '+m);}catch(x){}return m;}"
            + "function failPromise(e){fail(e);return Promise.reject(e instanceof Error?e:new Error(errText(e)));}"
            + "function blobToBridge(b,name,mime){"
            + "  try{"
            + "    if(!b||typeof b.size!=='number')throw new Error('File data is missing');"
            + "    if(b.size>33554432)throw new Error('File too large (over 32 MB)');"
            + "  }catch(e){return failPromise(e);}"
            + "  return new Promise(function(resolve,reject){"
            + "    try{"
            + "      var fr=new FileReader();"
            + "      fr.onload=function(){try{"
            + "        var s=String(fr.result);var i=s.indexOf(',');"
            + "        if(i<0)throw new Error('Could not read file data');"
            + "        SpWebOS.saveDownload(name||'download',mime||b.type||'',s.substring(i+1));"
            + "        resolve();"
            + "      }catch(e){fail(e);reject(e);}};"
            + "      fr.onerror=function(){var e=fr.error||new Error('Could not read file');fail(e);reject(e);};"
            + "      fr.onabort=function(){var e=new Error('File reading was cancelled');fail(e);reject(e);};"
            + "      fr.readAsDataURL(b);"
            + "    }catch(e){fail(e);reject(e);}"
            + "  });"
            + "}"
            + "function saveData(u,name){"
            + "  try{"
            + "    var comma=u.indexOf(',');"
            + "    if(comma<0)throw new Error('Invalid data link');"
            + "    var meta=u.substring(5,comma);"
            + "    var data=u.substring(comma+1);"
            + "    var mime=meta.split(';')[0]||'';"
            + "    var blob;"
            + "    if(/;base64/i.test(meta)){"
            + "      var bin=atob(data.replace(/\\s/g,''));"
            + "      var bytes=new Uint8Array(bin.length);"
            + "      for(var i=0;i<bin.length;i++)bytes[i]=bin.charCodeAt(i);"
            + "      blob=new Blob([bytes],{type:mime});"
            + "    }else{"
            + "      blob=new Blob([decodeURIComponent(data)],{type:mime});"
            + "    }"
            + "    return blobToBridge(blob,name,mime);"
            + "  }catch(e){return failPromise(e);}"
            + "}"
            + "function saveBlob(u,name,mime){"
            + "  var b=reg[u];"
            + "  if(b)return blobToBridge(b,name,mime);"
            + "  try{"
            + "    return fetch(u).then(function(r){"
            + "      if(!r.ok)throw new Error('HTTP '+r.status);"
            + "      return r.blob();"
            + "    }).then(function(b2){return blobToBridge(b2,name,mime);})"
            + "    .catch(function(e){if(!e||!e.__spToasted)fail(e);throw e;});"
            + "  }catch(e){return failPromise(e);}"
            + "}"
            + "function saveUrl(u,name){"
            + "  var low=u.toLowerCase();"
            + "  if(low.indexOf('blob:')===0)return saveBlob(u,name,'');"
            + "  return saveData(u,name);"
            + "}"
            + "function onClick(ev){"
            + "  try{"
            + "    var t=ev.target;"
            + "    var a=t&&t.closest?t.closest('a'):null;"
            + "    if(!a)return;"
            + "    var href='';"
            + "    try{href=typeof a.href==='string'?a.href:((a.href&&a.href.baseVal)||a.getAttribute('href')||'');}"
            + "    catch(e){href=a.getAttribute('href')||'';}"
            + "    var low=href.toLowerCase();"
            + "    if(low.indexOf('blob:')!==0&&low.indexOf('data:')!==0)return;"
            + "    ev.preventDefault();"
            + "    ev.stopPropagation();"
            + "    if(ev.stopImmediatePropagation)ev.stopImmediatePropagation();"
            + "    var name='';"
            + "    try{name=a.getAttribute('download')||'';}catch(e){}"
            + "    saveUrl(href,name||'download').catch(function(){});"
            + "  }catch(e){fail(e);}"
            + "}"
            + "function byteLen(d){"
            + "  if(typeof d==='string')return new Blob([d]).size;"
            + "  if(d&&typeof d.size==='number')return d.size;"
            + "  if(d&&typeof d.byteLength==='number')return d.byteLength;"
            + "  return 0;"
            + "}"
            + "function pickerMime(opts){"
            + "  try{"
            + "    var types=opts&&opts.types;"
            + "    if(types)for(var i=0;i<types.length;i++){"
            + "      var accept=types[i]&&types[i].accept;"
            + "      if(accept)for(var k in accept){"
            + "        if(k&&k!=='*/*')return k;"
            + "      }"
            + "    }"
            + "  }catch(e){}"
            + "  return '';"
            + "}"
            + "function makeHandle(opts){"
            + "  var name=(opts&&opts.suggestedName)?String(opts.suggestedName):'download';"
            + "  var mime=pickerMime(opts);"
            + "  var parts=[],size=0,pos=0,closed=false;"
            + "  function materialize(){"
            + "    return new Blob(parts).arrayBuffer().then(function(buf){return new Uint8Array(buf);});"
            + "  }"
            + "  function writeRaw(d){"
            + "    var len=byteLen(d);"
            + "    if(pos===size){parts.push(d);size+=len;pos+=len;return Promise.resolve();}"
            + "    if(pos>size){var pad=new Uint8Array(pos-size);parts.push(pad);size+=pad.length;}"
            + "    if(pos===size){parts.push(d);size+=len;pos+=len;return Promise.resolve();}"
            + "    return materialize().then(function(old){"
            + "      return new Blob([d]).arrayBuffer().then(function(buf){"
            + "        var add=new Uint8Array(buf);"
            + "        var end=pos+add.length;"
            + "        var out=new Uint8Array(Math.max(old.length,end));"
            + "        out.set(old);out.set(add,pos);"
            + "        parts=[out];size=out.length;pos=end;"
            + "      });"
            + "    });"
            + "  }"
            + "  function writeData(d){"
            + "    try{"
            + "      if(closed)throw new Error('File is already closed');"
            + "      if(d&&typeof d==='object'&&typeof d.type==='string'"
            + "          &&!(d instanceof Blob)&&!ArrayBuffer.isView(d)"
            + "          &&!(d instanceof ArrayBuffer)){"
            + "        if(d.type==='write'){"
            + "          if(typeof d.position==='number')pos=d.position;"
            + "          return writeRaw(d.data);"
            + "        }"
            + "        if(d.type==='seek'){pos=d.position||0;return Promise.resolve();}"
            + "        if(d.type==='truncate')return truncateData(d.size||0);"
            + "        throw new Error('Unsupported file write type: '+d.type);"
            + "      }"
            + "      if(typeof d!=='string'&&!(d instanceof Blob)"
            + "          &&!(d instanceof ArrayBuffer)&&!ArrayBuffer.isView(d)){"
            + "        throw new Error('Unsupported file write data');"
            + "      }"
            + "      return writeRaw(d);"
            + "    }catch(e){return failPromise(e);}"
            + "  }"
            + "  function truncateData(n){"
            + "    try{"
            + "      if(n===size){pos=Math.min(pos,size);return Promise.resolve();}"
            + "      if(n>size){"
            + "        var pad=new Uint8Array(n-size);parts.push(pad);size=n;"
            + "        return Promise.resolve();"
            + "      }"
            + "      return materialize().then(function(old){"
            + "        parts=[old.slice(0,n)];size=n;pos=Math.min(pos,size);"
            + "      });"
            + "    }catch(e){return failPromise(e);}"
            + "  }"
            + "  function closeData(){"
            + "    if(closed)return Promise.resolve();"
            + "    closed=true;"
            + "    try{"
            + "      return blobToBridge(new Blob(parts,{type:mime}),name,mime);"
            + "    }catch(e){return failPromise(e);}"
            + "  }"
            + "  function abortData(){"
            + "    parts=[];size=0;pos=0;closed=true;"
            + "    return Promise.resolve();"
            + "  }"
            + "  function makeWritable(){"
            + "    var w=null;"
            + "    if(typeof WritableStream!=='undefined'){"
            + "      try{w=new WritableStream({"
            + "        write:function(d){return writeData(d);},"
            + "        close:function(){return closeData();},"
            + "        abort:function(){return abortData();}"
            + "      });}catch(e){w=null;}"
            + "    }"
            + "    if(!w)w={};"
            + "    try{"
            + "      w.write=function(d){return writeData(d);};"
            + "      w.seek=function(p){pos=p||0;return Promise.resolve();};"
            + "      w.truncate=function(n){return truncateData(n||0);};"
            + "      w.close=function(){return closeData();};"
            + "      w.abort=function(){return abortData();};"
            + "    }catch(e){}"
            + "    return w;"
            + "  }"
            + "  return {"
            + "    kind:'file',name:name,"
            + "    queryPermission:function(){return Promise.resolve('granted');},"
            + "    requestPermission:function(){return Promise.resolve('granted');},"
            + "    isSameEntry:function(other){return Promise.resolve(other===this);},"
            + "    getFile:function(){"
            + "      try{return Promise.resolve(new File(parts,name,{type:mime}));}"
            + "      catch(e){return Promise.resolve(new Blob(parts,{type:mime}));}"
            + "    },"
            + "    createWritable:function(){return Promise.resolve(makeWritable());}"
            + "  };"
            + "}"
            + "function myPicker(opts){"
            + "  try{return Promise.resolve(makeHandle(opts||{}));}"
            + "  catch(e){return failPromise(e);}"
            + "}"
            + "function fakeWindow(u){"
            + "  var fw={closed:false,opener:window};"
            + "  fw.close=function(){fw.closed=true;};"
            + "  fw.focus=function(){};"
            + "  fw.blur=function(){};"
            + "  fw.postMessage=function(){};"
            + "  fw.document={write:function(){},writeln:function(){},"
            + "    open:function(){return fw.document;},close:function(){}};"
            + "  var loc={};"
            + "  var current=u;"
            + "  try{"
            + "    Object.defineProperty(loc,'href',{"
            + "      get:function(){return current;},"
            + "      set:function(v){"
            + "        current=String(v);"
            + "        var low=current.toLowerCase();"
            + "        if(low.indexOf('blob:')===0||low.indexOf('data:')===0){"
            + "          saveUrl(current,'download').catch(function(){});"
            + "        }"
            + "      }});"
            + "    Object.defineProperty(fw,'location',{"
            + "      get:function(){return loc;},"
            + "      set:function(v){"
            + "        var s=String(v);current=s;"
            + "        var low=s.toLowerCase();"
            + "        if(low.indexOf('blob:')===0||low.indexOf('data:')===0){"
            + "          saveUrl(s,'download').catch(function(){});"
            + "        }"
            + "      }});"
            + "  }catch(e){fw.location={href:u};}"
            + "  return fw;"
            + "}"
            + "function myOpen(u){"
            + "  var s=(u===null||u===undefined)?'':String(u);"
            + "  var low=s.toLowerCase();"
            + "  if(low.indexOf('blob:')===0||low.indexOf('data:')===0){"
            + "    saveUrl(s,'download').catch(function(){});"
            + "    return fakeWindow(s);"
            + "  }"
            + "  return origOpen.apply(window,arguments);"
            + "}"
            + "function myCo(b){"
            + "  var u=origCo(b);"
            + "  try{"
            + "    if(b&&typeof b.size==='number'"
            + "        &&(typeof Blob==='undefined'||b instanceof Blob)){"
            + "      if(reg[u]){"
            + "        regBytes-=reg[u].size;"
            + "        var at=order.indexOf(u);"
            + "        if(at>=0)order.splice(at,1);"
            + "      }"
            + "      reg[u]=b;order.push(u);regBytes+=b.size;"
            + "      while(order.length>1&&(order.length>8||regBytes>67108864)){"
            + "        var old=order.shift();"
            + "        if(reg[old])regBytes-=reg[old].size;"
            + "        delete reg[old];"
            + "      }"
            + "    }"
            + "  }catch(e){}"
            + "  return u;"
            + "}"
            + "function myRo(u){"
            + "  try{origRo(u);}catch(e){}"
            + "}"
            + "function installHooks(){"
            + "  URL.createObjectURL=myCo;"
            + "  URL.revokeObjectURL=myRo;"
            + "  window.open=myOpen;"
            + "  window.showSaveFilePicker=myPicker;"
            + "  window.__spSaveBlob=saveBlob;"
            + "  window.__spBlobToBridge=blobToBridge;"
            + "  window.__spDlShim=1;"
            + "}"
            + "document.addEventListener('click',onClick,true);"
            + "installHooks();"
            + "window.__spDlShimState={doc:document,repair:installHooks};"
            + "}catch(e){try{SpWebOS.toast('❌ Download failed: download helper could not start: '+(e&&e.message?e.message:e));}catch(x){}}})();";
        try { view.evaluateJavascript(js, null); } catch (Exception ignored) { }
    }

    /** onPageStarted par injection kabhi purane document me
     *  chali jati hai aur naye page par shim lagta hi nahi —
     *  isliye thodi der baad do baar aur try karo. Guard ki
     *  wajah se jahan shim pehle se hai wahan kuch nahi hota,
     *  aur page badal gaya ho to naye document me lag jata hai. */
    private void injectDownloadShimSoon(final WebView view) {
        if (view == null) return;
        view.postDelayed(() -> injectDownloadShim(view), 400);
        view.postDelayed(() -> injectDownloadShim(view), 1500);
    }

    /** v6.2.1 file chooser — multiple upload ka ilaaj. Pehle
     *  createChooser ke andar intent jata tha aur kuch phones
     *  (XOS) par EXTRA_ALLOW_MULTIPLE wahi gum ho jata tha, isliye
     *  ek se zyada file chun hi nahi pate the. Ab seedha
     *  ACTION_OPEN_DOCUMENT (DocumentsUI) khulta hai, accept types
     *  saaf karke diye jate hain, aur result ke saare Uri (ClipData
     *  samet) callback ko milte hain — callback hamesha ek hi baar,
     *  cancel par null. */
    private boolean handleFileChooser(ValueCallback<Uri[]> callback,
                                      WebChromeClient.FileChooserParams params) {
        if (filePathCallback != null) filePathCallback.onReceiveValue(null);
        filePathCallback = callback;
        boolean multiple = params != null && params.getMode()
                == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE;
        try {
            if (params != null && params.isCaptureEnabled()) {
                // Camera capture wala input — WebView ka apna intent.
                startActivityForResult(params.createIntent(), REQ_FILE_CHOOSER);
                return true;
            }
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, multiple);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            // Accept types: ek saaf MIME ho to wahi, kai hon to
            // */* + EXTRA_MIME_TYPES, extension (.pdf) ko MIME banao.
            List<String> mimes = new ArrayList<>();
            String[] accept = params == null ? null : params.getAcceptTypes();
            if (accept != null) {
                for (String a : accept) {
                    if (a == null) continue;
                    for (String part : a.split(",")) {
                        String t = part.trim().toLowerCase(Locale.ROOT);
                        if (t.isEmpty()) continue;
                        if (t.startsWith(".")) {
                            String m = android.webkit.MimeTypeMap.getSingleton()
                                    .getMimeTypeFromExtension(t.substring(1));
                            if (m != null) t = m; else continue;
                        }
                        if (t.contains("/") && !mimes.contains(t)) mimes.add(t);
                    }
                }
            }
            if (mimes.size() == 1) {
                intent.setType(mimes.get(0));
            } else {
                intent.setType("*/*");
                if (mimes.size() > 1) {
                    intent.putExtra(Intent.EXTRA_MIME_TYPES,
                            mimes.toArray(new String[0]));
                }
            }
            try {
                startActivityForResult(intent, REQ_FILE_CHOOSER);
            } catch (Exception noDocUi) {
                // DocumentsUI na mile to GET_CONTENT, phir chooser.
                intent.setAction(Intent.ACTION_GET_CONTENT);
                try {
                    startActivityForResult(intent, REQ_FILE_CHOOSER);
                } catch (Exception noPicker) {
                    startActivityForResult(
                            Intent.createChooser(intent, "Choose file"),
                            REQ_FILE_CHOOSER);
                }
            }
        } catch (Exception e) {
            ValueCallback<Uri[]> cb = filePathCallback;
            filePathCallback = null;
            if (cb != null) cb.onReceiveValue(null);
            Toast.makeText(this, "❌ Could not open file picker: " + e.getMessage(),
                    Toast.LENGTH_LONG).show();
        }
        return true;
    }

    /** data: URL ko seedha decode karke Downloads me save karo. */
    private void downloadDataUrl(String url, String fileName, String mimeType) {
        try {
            int comma = url.indexOf(',');
            if (comma < 0) throw new Exception("Invalid data link");
            String meta = url.substring(5, comma).toLowerCase(Locale.ROOT);
            String data = url.substring(comma + 1);
            String mime = mimeType;
            if (mime == null || mime.isEmpty()) {
                mime = meta.split(";")[0];
                if (mime.isEmpty()) mime = "application/octet-stream";
            }
            byte[] bytes;
            if (meta.contains(";base64")) {
                bytes = android.util.Base64.decode(data, android.util.Base64.DEFAULT);
            } else {
                bytes = Uri.decode(data).getBytes(StandardCharsets.UTF_8);
            }
            saveBytesToDownloads(fileName, mime, bytes);
        } catch (Exception e) {
            Toast.makeText(this, "❌ Download failed: " + e,
                    Toast.LENGTH_LONG).show();
        }
    }

    /** Bytes ko Downloads folder me likho (API 29+ MediaStore,
     *  purane Android par public Downloads folder). */
    private void saveBytesToDownloads(String fileName, String mimeType, byte[] bytes)
            throws Exception {
        String name = safeFileName(fileName, mimeType);
        String mime = (mimeType == null || mimeType.isEmpty())
                ? "application/octet-stream" : mimeType;
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Downloads.DISPLAY_NAME, name);
            cv.put(MediaStore.Downloads.MIME_TYPE, mime);
            cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
            cv.put(MediaStore.Downloads.IS_PENDING, 1);
            Uri uri = getContentResolver().insert(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            if (uri == null) throw new Exception("Could not create file in Downloads");
            try {
                try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                    if (out == null) throw new Exception("Could not open file");
                    out.write(bytes);
                }
            } catch (Exception e) {
                // Aadhi bani pending file Downloads me atki na rahe.
                try {
                    getContentResolver().delete(uri, null, null);
                } catch (Exception ignored) { }
                throw e;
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
                        ? name.substring(0, dot) + " (" + n + ")" + name.substring(dot)
                        : name + " (" + n + ")";
                out = new File(dir, alt);
                n++;
            }
            try (OutputStream os = new FileOutputStream(out)) {
                os.write(bytes);
            }
        }
        Toast.makeText(this, "✅ Downloaded: " + name
                + " (in Downloads)", Toast.LENGTH_LONG).show();
    }

    /** File naam ki safai: khatarnak akshar hatao, extension na ho
     *  to mime se jodo, khaali ho to "download" rakho. */
    private static String safeFileName(String name, String mimeType) {
        String n = name == null ? "" : name.trim();
        n = n.replaceAll("[\\\\/:*?\"<>|]", "_");
        if (n.isEmpty() || n.equals(".") || n.equals("..")) n = "download";
        if (!n.contains(".") && mimeType != null) {
            String ext = android.webkit.MimeTypeMap.getSingleton()
                    .getExtensionFromMimeType(mimeType);
            if (ext != null && !ext.isEmpty()) n = n + "." + ext;
        }
        if (n.startsWith(".")) n = "download" + n;
        if (n.length() > 120) {
            int dot = n.lastIndexOf('.');
            String ext = dot > 0 && n.length() - dot <= 10
                    ? n.substring(dot) : "";
            n = n.substring(0, 120 - ext.length()) + ext;
        }
        return n;
    }

    // ---------------- v6.2: night mode (asli dark, bina refresh)

    /** Night mode turant lagu/band — page refresh NAHI hota.
     *  Android 10+ par WebView ka apna force-dark/algorithmic
     *  darkening (tasveerein sahi rehti hain); purane Android par
     *  CSS filter wala rasta. Dono haal me toggle live hai. */
    private void applyNightMode() {
        try {
            WebSettings s = webView.getSettings();
            if (Build.VERSION.SDK_INT >= 33) {
                s.setAlgorithmicDarkeningAllowed(pNight);
            }
            if (Build.VERSION.SDK_INT >= 29) {
                s.setForceDark(pNight
                        ? WebSettings.FORCE_DARK_ON
                        : WebSettings.FORCE_DARK_OFF);
            }
            // CSS wala rasta sirf tab jab force-dark uplabdh nahi —
            // warna dono milkar rang bigaad dete hain.
            if (Build.VERSION.SDK_INT < 29) {
                applyNightCss(webView, pNight);
            } else if (!pNight) {
                applyNightCss(webView, false); // purana CSS saaf karo
            }
            webView.setBackgroundColor(pNight ? 0xFF121212 : 0xFFFFFFFF);
        } catch (Exception ignored) { }
    }

    /** CSS night mode: poora page invert + hue ghumao (rang sahi
     *  rehte hain), tasveerein/video/canvas dobara invert hokar
     *  seedhe. Band karne par style + filter dono hat-te hain —
     *  bina reload ke. */
    private void applyNightCss(WebView view, boolean on) {
        try {
            if (on) {
                view.evaluateJavascript(
                        "(function(){try{"
                        + "if(!document.getElementById('sp-night')){"
                        + "var st=document.createElement('style');st.id='sp-night';"
                        + "st.textContent='html{background:#111 !important;}"
                        + "img,video,canvas,picture,iframe{filter:invert(1) hue-rotate(180deg) !important;}';"
                        + "(document.head||document.documentElement).appendChild(st);}"
                        + "document.documentElement.style.filter='invert(1) hue-rotate(180deg)';"
                        + "document.documentElement.style.background='#111';"
                        + "}catch(e){}})();", null);
            } else {
                view.evaluateJavascript(
                        "(function(){try{"
                        + "var st=document.getElementById('sp-night');"
                        + "if(st)st.remove();"
                        + "document.documentElement.style.filter='';"
                        + "document.documentElement.style.background='';"
                        + "}catch(e){}})();", null);
            }
        } catch (Exception ignored) { }
    }

    // ---------------- Features: gestures + secret history (v5.2, v5.3 me flag-gated)

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    /** Kinare se swipe: left edge se rightward swipe = Back (<),
     *  right edge se leftward swipe = Forward (>). Android ki back key
     *  sirf peeche le jati hai — aage ke liye yahi gesture hai.
     *  Listener sirf dekhta hai aur hamesha false lautata hai; sirf jab
     *  gesture pakda jata hai tab touch consume hota hai (warna wohi
     *  tap page tak click ban kar jata). Scroll, click, file chooser —
     *  kisi par koi asar nahi. */
    private void installEdgeGestures() {
        final float edgePx = dp(28);
        final float thresholdPx = dp(80);
        final float[] downX = new float[1];
        final int[] downEdge = new int[1]; // 0 = beech me, 1 = left, 2 = right
        webView.setOnTouchListener((v, ev) -> {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (!pGest) { downEdge[0] = 0; return false; }
                    downX[0] = ev.getX();
                    if (ev.getX() <= edgePx) downEdge[0] = 1;
                    else if (ev.getX() >= v.getWidth() - edgePx) downEdge[0] = 2;
                    else downEdge[0] = 0;
                    return false;
                case MotionEvent.ACTION_UP:
                    if (downEdge[0] != 0) {
                        float dx = ev.getX() - downX[0];
                        if (downEdge[0] == 1 && dx >= thresholdPx && webView.canGoBack()) {
                            downEdge[0] = 0;
                            webView.goBack();
                            return true;
                        }
                        if (downEdge[0] == 2 && dx <= -thresholdPx && webView.canGoForward()) {
                            downEdge[0] = 0;
                            webView.goForward();
                            return true;
                        }
                    }
                    downEdge[0] = 0;
                    return false;
                case MotionEvent.ACTION_CANCEL:
                    downEdge[0] = 0;
                    return false;
                default:
                    return false;
            }
        });
    }

    /** ⭐ star (v6.3) — control panel ka darwaza. Drag karke
     *  kisi bhi kinare par le jao: chhodne par sabse paas wale
     *  kinare se chipak kar aadha chhup jata hai, jagah (kinara +
     *  unchai) prefs me save rehti hai. Halka tap = panel khulta
     *  hai. Star webFrame ke andar hai, isliye panel/lock overlay
     *  aur fullscreen video use dhak dete hain; edge gestures
     *  WebView par hain, star ka touch unse alag hai. */
    private void addSecretStar() {
        SharedPreferences sp = getSharedPreferences(PANEL_PREFS, MODE_PRIVATE);
        starEdge = sp.getInt("star_edge", 1);
        starYFrac = sp.getFloat("star_y", 0.02f);
        TextView star = new TextView(this);
        starView = star;
        star.setText("⭐");
        star.setTextSize(22);
        star.setContentDescription("Control Panel");
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(0x66000000);
        star.setBackground(bg);
        int pad = dp(7);
        star.setPadding(pad, pad, pad, pad);
        star.setClickable(true);
        star.setFocusable(true);
        // Sahi jagah par aane tak chhupa rahe (galat kone me jhalak na mare).
        star.setVisibility(View.INVISIBLE);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.START);
        lp.topMargin = dp(6);
        // Accessibility click ke liye; aam tap neeche touch se hota hai.
        star.setOnClickListener(v -> showPanel());
        final float[] downRaw = new float[2];
        final int[] downMargin = new int[2];
        final float slop = dp(8);
        star.setOnTouchListener((v, ev) -> {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN: {
                    downRaw[0] = ev.getRawX();
                    downRaw[1] = ev.getRawY();
                    FrameLayout.LayoutParams p =
                            (FrameLayout.LayoutParams) v.getLayoutParams();
                    downMargin[0] = p.leftMargin;
                    downMargin[1] = p.topMargin;
                    starDragging = false;
                    return true;
                }
                case MotionEvent.ACTION_MOVE: {
                    float dx = ev.getRawX() - downRaw[0];
                    float dy = ev.getRawY() - downRaw[1];
                    if (!starDragging && Math.hypot(dx, dy) > slop) {
                        starDragging = true;
                        // Aadha-chhupa hissa margin me mila do taaki
                        // star ungli ke neeche se jump na kare.
                        downMargin[0] += Math.round(v.getTranslationX());
                        v.setTranslationX(0f); // drag me poora dikhe
                        v.setAlpha(1f);
                    }
                    if (starDragging) {
                        FrameLayout.LayoutParams p =
                                (FrameLayout.LayoutParams) v.getLayoutParams();
                        int minX = -v.getWidth() / 2;
                        int maxX = webFrame.getWidth() - v.getWidth() / 2;
                        int maxY = Math.max(0, webFrame.getHeight() - v.getHeight());
                        p.leftMargin = clampInt(
                                downMargin[0] + Math.round(dx), minX, maxX);
                        p.topMargin = clampInt(
                                downMargin[1] + Math.round(dy), 0, maxY);
                        v.setLayoutParams(p);
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP: {
                    boolean wasDrag = starDragging;
                    starDragging = false;
                    if (wasDrag) {
                        snapStar(v);
                    } else {
                        positionStar();
                        showPanel();
                    }
                    return true;
                }
                case MotionEvent.ACTION_CANCEL: {
                    if (starDragging) {
                        starDragging = false;
                        snapStar(v);
                    } else {
                        positionStar();
                    }
                    return true;
                }
                default:
                    return true;
            }
        });
        webFrame.addView(star, lp);
        // Screen ghume ya keyboard se unchai badle to star apne
        // kinare par sahi unchai par wapas aa jaye.
        webFrame.addOnLayoutChangeListener(
                (v, left, top, right, bottom, oLeft, oTop, oRight, oBottom) -> {
                    if (!starDragging && (right - left != oRight - oLeft
                            || bottom - top != oBottom - oTop)) {
                        positionStar();
                    }
                });
        star.post(this::positionStar);
    }

    private static int clampInt(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    /** Star ko uske kinare par aadha chhupa kar rakho. */
    private void positionStar() {
        if (starView == null || webFrame == null) return;
        int pw = webFrame.getWidth();
        int ph = webFrame.getHeight();
        int sw = starView.getWidth();
        int sh = starView.getHeight();
        if (pw <= 0 || ph <= 0 || sw <= 0 || sh <= 0) return;
        FrameLayout.LayoutParams p =
                (FrameLayout.LayoutParams) starView.getLayoutParams();
        p.gravity = Gravity.TOP | Gravity.START;
        p.leftMargin = starEdge == 0 ? 0 : Math.max(0, pw - sw);
        int maxY = Math.max(0, ph - sh);
        float frac = Math.max(0f, Math.min(1f, starYFrac));
        p.topMargin = Math.round(frac * maxY);
        starView.setLayoutParams(p);
        starView.setTranslationX(starEdge == 0 ? -sw / 2f : sw / 2f);
        starView.setAlpha(0.9f);
        starView.setVisibility(View.VISIBLE);
    }

    /** Drag chhodne par: sabse paas wala kinara chuno, unchai
     *  ke saath save karo, aadha chhupa kar chipka do. */
    private void snapStar(View v) {
        int pw = webFrame.getWidth();
        int ph = webFrame.getHeight();
        int sw = v.getWidth();
        int sh = v.getHeight();
        FrameLayout.LayoutParams p =
                (FrameLayout.LayoutParams) v.getLayoutParams();
        int centerX = p.leftMargin + sw / 2;
        starEdge = pw > 0 && centerX < pw / 2 ? 0 : 1;
        int maxY = Math.max(0, ph - sh);
        int top = clampInt(p.topMargin, 0, maxY);
        starYFrac = maxY > 0 ? (float) top / (float) maxY : 0f;
        try {
            getSharedPreferences(PANEL_PREFS, MODE_PRIVATE).edit()
                    .putInt("star_edge", starEdge)
                    .putFloat("star_y", starYFrac)
                    .apply();
        } catch (Exception ignored) { }
        positionStar();
    }

    /** Ek page-visit history me note karta hai — v6.1 se HAR page:
     *  http/https ke saath local file:// pages bhi (HTML apps me bhi
     *  history banti hai; available/unavailable ka koi funda nahi).
     *  Lagatar ek hi URL dobara aaye to usi entry ka title/samaya
     *  tazaa hota hai; purana (non-consecutive) repeat sabse aakhir
     *  chala jata hai. Cap 200 — purane apne aap hat-te hain. */
    private void recordHistory(String url, String title) {
        if (url == null) return;
        if (url.isEmpty() || url.startsWith("about:")) return;
        try {
            JSONArray arr = loadHistoryArray();
            long now = System.currentTimeMillis();
            if (arr.length() > 0) {
                JSONObject last = arr.getJSONObject(arr.length() - 1);
                if (url.equals(last.optString("url"))) {
                    if (title != null && !title.isEmpty()) last.put("title", title);
                    last.put("ts", now);
                    saveHistoryArray(arr);
                    return;
                }
            }
            for (int i = arr.length() - 1; i >= 0; i--) {
                if (url.equals(arr.getJSONObject(i).optString("url"))) {
                    arr.remove(i);
                    break;
                }
            }
            JSONObject e = new JSONObject();
            e.put("url", url);
            e.put("title", title == null ? "" : title);
            e.put("ts", now);
            arr.put(e);
            while (arr.length() > HISTORY_CAP) arr.remove(0);
            saveHistoryArray(arr);
        } catch (Exception ignored) { }
    }

    private JSONArray loadHistoryArray() {
        try {
            String s = getSharedPreferences(HISTORY_PREFS, MODE_PRIVATE)
                    .getString(HISTORY_KEY, "[]");
            return new JSONArray(s == null ? "[]" : s);
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    private void saveHistoryArray(JSONArray arr) {
        try {
            getSharedPreferences(HISTORY_PREFS, MODE_PRIVATE)
                    .edit().putString(HISTORY_KEY, arr.toString()).apply();
        } catch (Exception ignored) { }
    }

    // ---------------- secret control panel (⭐ star)

    private static final String DESKTOP_UA =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) "
            + "Chrome/120.0.0.0 Safari/537.36";


    private LinearLayout.LayoutParams lpWrap(int topDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(topDp);
        return p;
    }

    /** ⭐ star dabane par khulne wala full-screen control panel: upar
     *  chhote toggle buttons ki grid, neeche History / App Lock
     *  views. v6.1: SAB buttons SAB apps me
     *  (HTML + URL dono) sakriya hain — available/unavailable
     *  (dimmed) wala system poori tarah hata diya gaya hai. */
    private void showPanel() {
        if (panelOverlay != null) return;
        panelTab = 0;
        FrameLayout overlay = new FrameLayout(this);
        overlay.setBackgroundColor(0xFFFAFAFA);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(14), dp(8), dp(6), dp(8));
        TextView hTitle = new TextView(this);
        hTitle.setText("🎛️ SP Control Panel");
        hTitle.setTextSize(16);
        hTitle.setTextColor(0xFF212121);
        hTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        header.addView(hTitle, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView hClose = new TextView(this);
        hClose.setText("✖");
        hClose.setTextSize(16);
        hClose.setTextColor(0xFF212121);
        hClose.setPadding(dp(14), dp(8), dp(14), dp(8));
        hClose.setOnClickListener(v -> closePanel());
        header.addView(hClose);
        col.addView(header);

        View divider = new View(this);
        divider.setBackgroundColor(0xFFE0E0E0);
        col.addView(divider, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 1));

        panelBtnGrid = new LinearLayout(this);
        panelBtnGrid.setOrientation(LinearLayout.VERTICAL);
        panelBtnGrid.setPadding(dp(8), dp(8), dp(8), dp(4));
        col.addView(panelBtnGrid);

        View divider2 = new View(this);
        divider2.setBackgroundColor(0xFFE0E0E0);
        col.addView(divider2, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 1));

        panelContent = new FrameLayout(this);
        col.addView(panelContent, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        overlay.addView(col, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        rootLayout.addView(overlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        panelOverlay = overlay;
        showPanelTab(panelTab);
    }

    private void closePanel() {
        if (panelOverlay != null) {
            rootLayout.removeView(panelOverlay);
            panelOverlay = null;
            panelBtnGrid = null;
            panelContent = null;
            panelHistList = null;
            panelHistEmpty = null;
        }
        if (panelReloadNeeded) {
            panelReloadNeeded = false;
            try { webView.reload(); } catch (Exception ignored) { }
        }
    }

    /** Panel ka ek chhota button (11sp, compact padding). */
    private Button panelButton(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(11);
        b.setMinHeight(0);
        b.setMinWidth(0);
        b.setPadding(dp(6), dp(7), dp(6), dp(7));
        return b;
    }

    /** Toggle button ki haalat-wali sajawat: ON = gulabi bhara hua,
     *  OFF = halka grey. v6.1: har button hamesha sakriya hai —
     *  dimmed/band wala vyavhaar khatm. */
    private void stylePanelToggle(Button b, boolean on) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(8));
        if (on) {
            g.setColor(0xFFF8BBD0);
            g.setStroke(dp(1), 0xFFE91E63);
            b.setTextColor(0xFFC2185B);
            b.setTypeface(null, android.graphics.Typeface.BOLD);
        } else {
            g.setColor(0xFFEEEEEE);
            g.setStroke(dp(1), 0xFFBDBDBD);
            b.setTextColor(0xFF424242);
            b.setTypeface(null, android.graphics.Typeface.NORMAL);
        }
        b.setBackground(g);
        b.setEnabled(true);
        b.setAlpha(1f);
    }

    /** History/Lock — ye "view badalne" wale buttons
     *  hain: chuna hua = pink bhara, baaki halke neele. */
    private void stylePanelTabBtn(Button b, boolean selected) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(8));
        if (selected) {
            g.setColor(0xFFE91E63);
            b.setTextColor(0xFFFFFFFF);
            b.setTypeface(null, android.graphics.Typeface.BOLD);
        } else {
            g.setColor(0xFFE3F2FD);
            g.setStroke(dp(1), 0xFF90CAF9);
            b.setTextColor(0xFF1565C0);
            b.setTypeface(null, android.graphics.Typeface.NORMAL);
        }
        b.setBackground(g);
        b.setEnabled(true);
        b.setAlpha(1f);
    }

    /** Upar wali button-grid dobara banata hai — har toggle ke baad
     *  rang/label taaza dikhta hai. */
    private void refreshPanelButtons() {
        if (panelBtnGrid == null) return;
        panelBtnGrid.removeAllViews();
        List<Button> btns = new ArrayList<>();

        Button bNight = panelButton("🌙 Night" + (pNight ? " • ON" : ""));
        stylePanelToggle(bNight, pNight);
        bNight.setOnClickListener(v -> {
            pNight = !pNight;
            savePanelState();
            applyNightMode(); // turant, bina page refresh kiye
            refreshPanelButtons();
        });
        btns.add(bNight);

        Button bFull = panelButton("⛶ Full Screen" + (pFull ? " • ON" : ""));
        stylePanelToggle(bFull, pFull);
        bFull.setOnClickListener(v -> { toggleFullScreen(); refreshPanelButtons(); });
        btns.add(bFull);

        Button bBg = panelButton("📺 BG Play" + (pBg ? " • ON" : ""));
        stylePanelToggle(bBg, pBg);
        bBg.setOnClickListener(v -> {
            pBg = !pBg;
            savePanelState();
            updateBgService();
            refreshPanelButtons();
        });
        btns.add(bBg);

        Button bPip = panelButton("🖼️ PiP" + (pPip ? " • ON" : ""));
        stylePanelToggle(bPip, pPip);
        bPip.setOnClickListener(v -> {
            pPip = !pPip;
            savePanelState();
            refreshPanelButtons();
            if (pPip && customView != null
                    && Build.VERSION.SDK_INT >= 26) {
                closePanel();
                enterPip();
            } else if (pPip) {
                Toast.makeText(this,
                        "PiP ON",
                        Toast.LENGTH_LONG).show();
            }
        });
        btns.add(bPip);

        Button bAd = panelButton("🚫 Ad Block" + (pAd ? " • ON" : ""));
        stylePanelToggle(bAd, pAd);
        bAd.setOnClickListener(v -> {
            pAd = !pAd;
            savePanelState();
            panelReloadNeeded = true;
            refreshPanelButtons();
        });
        btns.add(bAd);

        Button bGest = panelButton("👆 Gestures" + (pGest ? " • ON" : ""));
        stylePanelToggle(bGest, pGest);
        bGest.setOnClickListener(v -> {
            pGest = !pGest;
            savePanelState();
            refreshPanelButtons();
        });
        btns.add(bGest);

        Button bDesk = panelButton("🖥️ Desktop" + (pDesk ? " • ON" : ""));
        stylePanelToggle(bDesk, pDesk);
        bDesk.setOnClickListener(v -> {
            pDesk = !pDesk;
            savePanelState();
            try {
                webView.getSettings().setUserAgentString(pDesk ? DESKTOP_UA : defaultUa);
            } catch (Exception ignored) { }
            panelReloadNeeded = true;
            refreshPanelButtons();
        });
        btns.add(bDesk);

        // v6.5.1 wake-up: ON ho to lambi neend (60s+) ke baad
        // resume par page soft reload hota hai. Default OFF hai
        // taaki typed text na ude; OFF me bhi page ko jagane wale
        // events (visibility/focus/online) hamesha jaate hain.
        Button bWake = panelButton("🔄 Refresh on resume"
                + (pWakeRefresh ? " • ON" : ""));
        stylePanelToggle(bWake, pWakeRefresh);
        bWake.setOnClickListener(v -> {
            pWakeRefresh = !pWakeRefresh;
            savePanelState();
            refreshPanelButtons();
        });
        btns.add(bWake);

        // v6.3: browser bar gaya, uski jagah panel me Reload aur
        // Home (Home purana session saaf karke shuruaati page kholta hai).
        Button bReload = panelButton("↻ Reload");
        stylePanelTabBtn(bReload, false);
        bReload.setOnClickListener(v -> {
            panelReloadNeeded = false;
            closePanel();
            hideError();
            webView.reload();
        });
        btns.add(bReload);

        Button bHome = panelButton("🏠 Home");
        stylePanelTabBtn(bHome, false);
        bHome.setOnClickListener(v -> {
            panelReloadNeeded = false;
            closePanel();
            hideError();
            clearSession();
            webView.loadUrl(homeUrl());
        });
        btns.add(bHome);

        Button tHist = panelButton("🤫 History");
        stylePanelTabBtn(tHist, panelTab == 0);
        tHist.setOnClickListener(v -> showPanelTab(0));
        btns.add(tHist);

        // 🔒 App Lock. Haalat label me dikhti hai; dabane par
        // content area me lock ka form khulta hai.
        Button tLock = panelButton("🔒 App Lock" + (pLock ? " • ON" : ""));
        stylePanelTabBtn(tLock, panelTab == 1);
        tLock.setOnClickListener(v -> { lockFormMode = 0; showPanelTab(1); });
        btns.add(tLock);

        // 3-3 ke rows (wrap-grid ka seedha tareeka)
        LinearLayout row = null;
        for (int i = 0; i < btns.size(); i++) {
            if (i % 3 == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                if (i > 0) rp.topMargin = dp(6);
                panelBtnGrid.addView(row, rp);
            }
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i % 3 > 0) bp.leftMargin = dp(6);
            row.addView(btns.get(i), bp);
        }
    }

    private void showPanelTab(int tab) {
        panelTab = tab;
        refreshPanelButtons();
        if (panelContent == null) return;
        panelContent.removeAllViews();
        View child;
        if (tab == 0) child = buildPanelHistoryView();
        else child = buildPanelLockView();
        panelContent.addView(child, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
    }

    /** Panel ke andar wali History view — purani secret history hi
     *  hai (wahi list, wahi saaf-karo button). v6.1: dono type ke
     *  apps me — HTML apps ki local pages bhi record hoti hain. */
    private View buildPanelHistoryView() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        FrameLayout middle = new FrameLayout(this);
        final ListView list = new ListView(this);
        list.setDividerHeight(1);
        middle.addView(list, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        final TextView empty = new TextView(this);
        empty.setText("No history yet.");
        empty.setTextSize(14);
        empty.setTextColor(0xFF757575);
        empty.setGravity(Gravity.CENTER);
        middle.addView(empty, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        col.addView(middle, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        Button clear = new Button(this);
        clear.setText("🗑️ Clear all history");
        clear.setAllCaps(false);
        clear.setOnClickListener(v -> {
            try {
                getSharedPreferences(HISTORY_PREFS, MODE_PRIVATE)
                        .edit().remove(HISTORY_KEY).apply();
            } catch (Exception ignored) { }
            bindHistoryList(list, empty);
        });
        col.addView(clear);

        list.setOnItemClickListener((parent, view, position, id) -> {
            try {
                JSONObject e = historyShown == null
                        ? null : historyShown.optJSONObject(position);
                if (e != null) {
                    String u = e.optString("url");
                    closePanel();
                    if (u != null && !u.isEmpty()) webView.loadUrl(u);
                }
            } catch (Exception ignored) { }
        });

        panelHistList = list;
        panelHistEmpty = empty;
        bindHistoryList(list, empty);
        return col;
    }

                    private EditText panelField(String hint) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setTextSize(13);
        e.setTextColor(0xFF212121);
        e.setHintTextColor(0xFF9E9E9E);
        GradientDrawable g = new GradientDrawable();
        g.setColor(0xFFFFFFFF);
        g.setCornerRadius(dp(8));
        g.setStroke(dp(1), 0xFFBDBDBD);
        e.setBackground(g);
        e.setPadding(dp(10), dp(8), dp(10), dp(8));
        return e;
    }

    /** Stored history ko ulta (sabse nayi pehle) karke list me bharta hai. */
    private void bindHistoryList(ListView list, TextView empty) {
        try {
            JSONArray stored = loadHistoryArray();
            historyShown = new JSONArray();
            for (int i = stored.length() - 1; i >= 0; i--) {
                JSONObject e = stored.optJSONObject(i);
                if (e != null) historyShown.put(e);
            }
            list.setAdapter(new HistoryAdapter(historyShown));
            boolean none = historyShown.length() == 0;
            empty.setVisibility(none ? View.VISIBLE : View.GONE);
            list.setVisibility(none ? View.GONE : View.VISIBLE);
        } catch (Exception ignored) { }
    }

    /** History ki ek row: pehli line title (na ho to URL), dusri line
     *  samaya + URL. */
    private class HistoryAdapter extends BaseAdapter {
        private final JSONArray data;

        HistoryAdapter(JSONArray data) {
            this.data = data;
        }

        @Override
        public int getCount() { return data.length(); }

        @Override
        public Object getItem(int position) { return data.optJSONObject(position); }

        @Override
        public long getItemId(int position) { return position; }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            LinearLayout row;
            TextView t1, t2;
            if (convertView instanceof LinearLayout) {
                row = (LinearLayout) convertView;
                t1 = (TextView) row.getChildAt(0);
                t2 = (TextView) row.getChildAt(1);
            } else {
                row = new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setPadding(dp(14), dp(9), dp(14), dp(9));
                t1 = new TextView(MainActivity.this);
                t1.setTextSize(15);
                t1.setTextColor(0xFF212121);
                t1.setMaxLines(1);
                t1.setEllipsize(TextUtils.TruncateAt.END);
                t2 = new TextView(MainActivity.this);
                t2.setTextSize(12);
                t2.setTextColor(0xFF757575);
                t2.setMaxLines(2);
                t2.setEllipsize(TextUtils.TruncateAt.END);
                row.addView(t1);
                row.addView(t2);
            }
            JSONObject e = data.optJSONObject(position);
            String url = e == null ? "" : e.optString("url");
            String ttl = e == null ? "" : e.optString("title");
            long ts = e == null ? 0 : e.optLong("ts");
            t1.setText(ttl == null || ttl.isEmpty() ? url : ttl);
            String when = ts > 0
                    ? new SimpleDateFormat("d MMM, h:mm a", Locale.ENGLISH)
                            .format(new Date(ts))
                    : "";
            t2.setText(when.isEmpty() ? url : when + "  •  " + url);
            return row;
        }
    }

    /** Asset file ko poora text padhta hai; na mile to null. */
    private String readAssetText(String name) {
        try (InputStream in = getAssets().open(name)) {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) != -1) baos.write(buf, 0, n);
            return new String(baos.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }

    /** Builder ke likhe assets/config.json ko padhta hai.
     *  File na mile ya kharab ho to defaults rehte hain: type html —
     *  bilkul purane Default template jaisa. v6 me config sirf
     *  type/url aur panel ke seed defaults (panelDefaults) deta
     *  hai.
     *  v5.3 ke flat feature keys bhi padhe jate hain — seed ke liye,
     *  aur sirf tab jab config me sach me maujood hon. */
    private void loadConfig() {
        try {
            String text = readAssetText("config.json");
            if (text == null) return;
            JSONObject cfg = new JSONObject(text);
            cfgType = cfg.optString("type", "html");
            cfgUrl = cfg.optString("url", "").trim();
            cfgSeedHasFull = cfg.has("fullscreen");
            cfgSeedFull = cfg.optBoolean("fullscreen", false);
            cfgSeedHasAd = cfg.has("adBlock");
            cfgSeedAd = cfg.optBoolean("adBlock", false);
            cfgSeedHasHist = cfg.has("history");
            cfgSeedHist = cfg.optBoolean("history", false);
            cfgSeedHasGest = cfg.has("gestures");
            cfgSeedGest = cfg.optBoolean("gestures", false);
            cfgSeedHasNight = cfg.has("darkPage");
            cfgSeedNight = cfg.optBoolean("darkPage", false);
            cfgPanelDefaults = cfg.optJSONObject("panelDefaults");
        } catch (Exception ignored) { }
    }

    // ---------------- panel state (SharedPreferences "sp_panel")

    /** Pehli baar chalne par panel ki haalat config se seed hoti hai.
     *  Order: (1) samaan defaults — DONO type me adBlock/gestures/
     *  history ON, baaki OFF (v6.1); (2) v5.3 flat keys, agar config me
     *  maujood hain to woh jeette hain (v5.3-bane apps ka vyavhaar
     *  bilkul waisa hi rehta hai); (3) v6 ka panelDefaults object;
     *  (v6.3: browser bar gaya, uski koi seed nahi.) */
    private void seedPanelIfNeeded() {
        SharedPreferences sp = getSharedPreferences(PANEL_PREFS, MODE_PRIVATE);
        if (sp.getBoolean("inited", false)) return;
        boolean night = false, full = false, bg = false, pip = false;
        boolean ad = true, gest = true, hist = true, desk = false;
        if (cfgSeedHasNight) night = cfgSeedNight;
        if (cfgSeedHasFull) full = cfgSeedFull;
        if (cfgSeedHasAd) ad = cfgSeedAd;
        if (cfgSeedHasGest) gest = cfgSeedGest;
        if (cfgSeedHasHist) hist = cfgSeedHist;
        if (cfgPanelDefaults != null) {
            night = cfgPanelDefaults.optBoolean("nightMode", night);
            full = cfgPanelDefaults.optBoolean("fullScreen", full);
            bg = cfgPanelDefaults.optBoolean("bgPlay", bg);
            pip = cfgPanelDefaults.optBoolean("pip", pip);
            ad = cfgPanelDefaults.optBoolean("adBlock", ad);
            gest = cfgPanelDefaults.optBoolean("gestures", gest);
            hist = cfgPanelDefaults.optBoolean("historyRec", hist);
            desk = cfgPanelDefaults.optBoolean("desktopMode", desk);
        }
        try {
            sp.edit()
                    .putBoolean("inited", true)
                    .putBoolean("night", night)
                    .putBoolean("full", full)
                    .putBoolean("bg", bg)
                    .putBoolean("pip", pip)
                    .putBoolean("ad", ad)
                    .putBoolean("gest", gest)
                    .putBoolean("hist", hist)
                    .putBoolean("desk", desk)
                    .putBoolean("wakeRefresh", false)
                    .putBoolean("lock", false)
                    .putString("pin_hash", "")
                    .apply();
        } catch (Exception ignored) { }
    }

    private void loadPanelState() {
        SharedPreferences sp = getSharedPreferences(PANEL_PREFS, MODE_PRIVATE);
        pNight = sp.getBoolean("night", false);
        pFull = sp.getBoolean("full", false);
        pBg = sp.getBoolean("bg", false);
        pPip = sp.getBoolean("pip", false);
        pAd = sp.getBoolean("ad", false);
        pGest = sp.getBoolean("gest", false);
        pHist = sp.getBoolean("hist", false);
        pDesk = sp.getBoolean("desk", false);
        pWakeRefresh = sp.getBoolean("wakeRefresh", false);
        // v6.2: scripts hamesha ke liye hat gaye — purani saved
        // script haalat bhi saaf kar do.
        if (sp.contains("applied") || sp.contains("user_scripts")
                || sp.contains("bar")) {
            // v6.3: browser bar bhi gaya — purani "bar" haalat saaf.
            sp.edit().remove("applied").remove("user_scripts")
                    .remove("bar").apply();
        }
        // v6.1 App Lock: purane apps me ye keys maujood hi nahi
        // hongi — defaults (OFF / khaali hash) se woh bilkul pehle
        // ki tarah chalte hain.
        pLock = sp.getBoolean("lock", false);
        pPinHash = sp.getString("pin_hash", "");
        if (pPinHash == null) pPinHash = "";
    }

    /** Panel me koi bhi badlav — turant save. */
    private void savePanelState() {
        try {
            getSharedPreferences(PANEL_PREFS, MODE_PRIVATE).edit()
                    .putBoolean("night", pNight)
                    .putBoolean("full", pFull)
                    .putBoolean("bg", pBg)
                    .putBoolean("pip", pPip)
                    .putBoolean("ad", pAd)
                    .putBoolean("gest", pGest)
                    .putBoolean("hist", pHist)
                    .putBoolean("desk", pDesk)
                    .putBoolean("wakeRefresh", pWakeRefresh)
                    .putBoolean("lock", pLock)
                    .putString("pin_hash", pPinHash == null ? "" : pPinHash)
                    .apply();
        } catch (Exception ignored) { }
    }

    // ---------------- App Lock (app level, panel se control)

    /** PIN: sirf digits, 4–6 ank. */
    private static boolean validPin(String pin) {
        if (pin == null || pin.length() < 4 || pin.length() > 6) return false;
        for (int i = 0; i < pin.length(); i++) {
            if (!Character.isDigit(pin.charAt(i))) return false;
        }
        return true;
    }

    /** PIN ka SHA-256 hash (hex) — asli PIN kabhi save nahi hota. */
    private static String sha256Hex(String text) {
        try {
            java.security.MessageDigest md =
                    java.security.MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format(Locale.ROOT, "%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private boolean pinMatches(String pin) {
        return pin != null && !pPinHash.isEmpty()
                && sha256Hex(pin).equals(pPinHash);
    }

    private EditText panelPinField(String hint) {
        EditText e = panelField(hint);
        e.setSingleLine(true);
        e.setInputType(android.text.InputType.TYPE_CLASS_NUMBER
                | android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        e.setFilters(new android.text.InputFilter[]{
                new android.text.InputFilter.LengthFilter(6)});
        return e;
    }

    /** Panel ki App Lock view (tab 1): PIN banana / lock on-off /
     *  PIN badalna — sab native views me, aur band/chalu/badlav
     *  current-PIN ki jaanch ke baad hi. lockFormMode: 0 = mukhya
     *  form, 2 = PIN badlo (current PIN sahi padne ke baad). PIN
     *  bana hi na ho to seedha banana wala form (mode 1 jaisa). */
    private View buildPanelLockView() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(12), dp(10), dp(12), dp(12));
        scroll.addView(col);

        final boolean hasPin = !pPinHash.isEmpty();
        final int mode = !hasPin ? 1 : lockFormMode;

        TextView st = new TextView(this);
        st.setTextSize(13.5f);
        st.setTextColor(0xFF424242);
        if (!hasPin) {
            st.setText("No PIN set.");
        } else if (mode == 2) {
            st.setText("Enter a new PIN:");
        } else {
            st.setText("App Lock is " + (pLock ? "ON ✅" : "OFF") + ".");
        }
        col.addView(st);

        if (mode == 1 || mode == 2) {
            final EditText pin1 = panelPinField(
                    mode == 2 ? "New PIN (4-6 digits)" : "PIN (4-6 digits)");
            col.addView(pin1, lpWrap(10));
            final EditText pin2 = panelPinField("Repeat PIN");
            col.addView(pin2, lpWrap(8));
            Button savePin = new Button(this);
            savePin.setText(mode == 2 ? "🔑 Save PIN"
                    : "🔒 Turn on App Lock");
            savePin.setAllCaps(false);
            savePin.setOnClickListener(v -> {
                String a = pin1.getText().toString().trim();
                String b = pin2.getText().toString().trim();
                if (!validPin(a)) {
                    Toast.makeText(this,
                            "PIN must be 4-6 digits",
                            Toast.LENGTH_LONG).show();
                    return;
                }
                if (!a.equals(b)) {
                    Toast.makeText(this,
                            "PINs do not match",
                            Toast.LENGTH_LONG).show();
                    return;
                }
                pPinHash = sha256Hex(a);
                pLock = true;
                lockFormMode = 0;
                savePanelState();
                refreshPanelButtons();
                showPanelTab(1);
                Toast.makeText(this, mode == 2
                        ? "🔑 PIN changed"
                        : "🔒 App Lock ON", Toast.LENGTH_SHORT).show();
            });
            col.addView(savePin, lpWrap(10));
            if (mode == 2) {
                Button cancel = new Button(this);
                cancel.setText("↩️ Cancel");
                cancel.setAllCaps(false);
                cancel.setOnClickListener(v -> {
                    lockFormMode = 0;
                    showPanelTab(1);
                });
                col.addView(cancel, lpWrap(8));
            }
            return scroll;
        }

        final EditText cur = panelPinField("Current PIN");
        col.addView(cur, lpWrap(10));
        Button toggle = new Button(this);
        toggle.setText(pLock ? "🔓 Turn off Lock" : "🔒 Turn on Lock");
        toggle.setAllCaps(false);
        toggle.setOnClickListener(v -> {
            if (!pinMatches(cur.getText().toString().trim())) {
                Toast.makeText(this, "❌ Wrong PIN",
                        Toast.LENGTH_LONG).show();
                return;
            }
            pLock = !pLock;
            savePanelState();
            refreshPanelButtons();
            showPanelTab(1);
            Toast.makeText(this, pLock ? "🔒 App Lock ON" : "🔓 App Lock OFF",
                    Toast.LENGTH_SHORT).show();
        });
        col.addView(toggle, lpWrap(10));
        Button change = new Button(this);
        change.setText("🔑 Change PIN");
        change.setAllCaps(false);
        change.setOnClickListener(v -> {
            if (!pinMatches(cur.getText().toString().trim())) {
                Toast.makeText(this, "❌ Enter current PIN first",
                        Toast.LENGTH_LONG).show();
                return;
            }
            lockFormMode = 2;
            showPanelTab(1);
        });
        col.addView(change, lpWrap(8));
        return scroll;
    }

    /** Lock screen — poora native overlay: app ka naam + PIN field
     *  + Unlock button. Jab tak sessionLocked hai, WebView
     *  INVISIBLE rehta hai, isliye web content dikh hi nahi sakta.
     *  Galat PIN par error wahi dikhta hai, screen band rehti hai. */
    private void showLockScreen() {
        if (lockOverlay != null) return;
        FrameLayout ov = new FrameLayout(this);
        ov.setBackgroundColor(0xFF121212);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER);
        col.setPadding(dp(32), dp(32), dp(32), dp(32));

        TextView lockIcon = new TextView(this);
        lockIcon.setText("🔒");
        lockIcon.setTextSize(44);
        lockIcon.setGravity(Gravity.CENTER);
        col.addView(lockIcon);

        TextView name = new TextView(this);
        try {
            name.setText(getApplicationInfo().loadLabel(getPackageManager()).toString());
        } catch (Exception e) {
            name.setText("App");
        }
        name.setTextSize(20);
        name.setTextColor(0xFFFFFFFF);
        name.setTypeface(null, android.graphics.Typeface.BOLD);
        name.setGravity(Gravity.CENTER);
        col.addView(name, lpWrap(8));

        TextView sub = new TextView(this);
        sub.setText("Enter PIN");
        sub.setTextSize(13);
        sub.setTextColor(0xFFBDBDBD);
        sub.setGravity(Gravity.CENTER);
        col.addView(sub, lpWrap(4));

        final EditText pinIn = new EditText(this);
        pinIn.setHint("PIN");
        pinIn.setHintTextColor(0xFF9E9E9E);
        pinIn.setTextColor(0xFFFFFFFF);
        pinIn.setTextSize(18);
        pinIn.setGravity(Gravity.CENTER);
        pinIn.setSingleLine(true);
        pinIn.setInputType(android.text.InputType.TYPE_CLASS_NUMBER
                | android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        pinIn.setFilters(new android.text.InputFilter[]{
                new android.text.InputFilter.LengthFilter(6)});
        GradientDrawable pg = new GradientDrawable();
        pg.setColor(0xFF1E1E1E);
        pg.setCornerRadius(dp(10));
        pg.setStroke(dp(1), 0xFF616161);
        pinIn.setBackground(pg);
        pinIn.setPadding(dp(14), dp(12), dp(14), dp(12));
        col.addView(pinIn, lpWrap(16));

        final TextView err = new TextView(this);
        err.setTextSize(13);
        err.setTextColor(0xFFEF9A9A);
        err.setGravity(Gravity.CENTER);
        err.setVisibility(View.GONE);
        col.addView(err, lpWrap(8));

        Button unlock = new Button(this);
        unlock.setText("🔓 Unlock");
        unlock.setAllCaps(false);
        unlock.setOnClickListener(v -> {
            if (pinMatches(pinIn.getText().toString().trim())) {
                unlockApp();
            } else {
                err.setText("❌ Wrong PIN. Try again.");
                err.setVisibility(View.VISIBLE);
                pinIn.setText("");
            }
        });
        col.addView(unlock, lpWrap(12));

        ov.addView(col, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        rootLayout.addView(ov, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        lockOverlay = ov;
    }

    private void unlockApp() {
        sessionLocked = false;
        backgroundAt = 0;
        if (lockOverlay != null) {
            rootLayout.removeView(lockOverlay);
            lockOverlay = null;
        }
        if (webView != null) webView.setVisibility(View.VISIBLE);
    }

    /** Full Screen toggle: immersive + screen-on turant lagta/hattata hai. */
    private void toggleFullScreen() {
        pFull = !pFull;
        savePanelState();
        if (pFull) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            applyImmersive();
        } else {
            if (customView == null) {
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            }
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        }
    }

    /** BG Play ka keep-alive service panel state ke hisaab se chalta
     *  hai (wahi WebAppService jo SpWebOS.keepAlive bridge chalata hai). */
    private void updateBgService() {
        try {
            Intent svc = new Intent(this, WebAppService.class);
            if (pBg) {
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(svc);
                else startService(svc);
                bgServiceOn = true;
            } else if (bgServiceOn) {
                stopService(svc);
                bgServiceOn = false;
            }
        } catch (Exception ignored) { }
    }

    /** PiP me jaana — sirf API 26+ par, aur callers pehle khud bhi
     *  SDK check karte hain (purane Android par ye method chhoo bhi
     *  nahi hota, taaki PiP wali classes load hi na hon). */
    private void enterPip() {
        if (Build.VERSION.SDK_INT < 26) return;
        try {
            PictureInPictureParams.Builder b = new PictureInPictureParams.Builder();
            b.setAspectRatio(new Rational(16, 9));
            enterPictureInPictureMode(b.build());
        } catch (Exception ignored) { }
    }

    @Override
    public void onUserLeaveHint() {
        super.onUserLeaveHint();
        // Home dabate hi (video fullscreen ho to) PiP khul jata hai.
        if (pPip && customView != null && Build.VERSION.SDK_INT >= 26) {
            enterPip();
        }
    }

    @Override
    public void onPictureInPictureModeChanged(boolean isInPictureInPictureMode) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode);
        inPip = isInPictureInPictureMode;
    }

    // ---------------- Feature: ad block (v5.3)

    /** Mashhoor ad/tracker networks ke hosts. Host barabar ho YA
     *  inka subdomain ho, tabhi block — page ka apna main-frame
     *  document waise bhi kabhi nahi rukta. */
    private static final String[] AD_HOSTS = {
            "doubleclick.net", "googlesyndication.com", "googleadservices.com",
            "google-analytics.com", "googletagmanager.com", "googletagservices.com",
            "ads.yahoo.com", "adnxs.com", "taboola.com", "outbrain.com",
            "popads.net", "popcash.net", "adcash.com", "mgid.com", "revcontent.com",
            "zedo.com", "adsterra.com", "propellerads.com", "exoclick.com",
            "juicyads.com", "trafficjunky.com", "adskeeper.co.uk", "ad-maven.com",
            "hilltopads.com", "clickadu.com", "adexnetworks.com",
            "smartadserver.com", "criteo.com", "rubiconproject.com", "pubmatic.com",
            "openx.net", "casalemedia.com", "advertising.com", "adsrvr.org",
            "moatads.com", "scorecardresearch.com", "quantserve.com",
            "inmobi.com", "vungle.com", "applovin.com", "unityads.unity3d.com",
            "adcolony.com", "chartboost.com", "mopub.com", "smaato.net",
            "bidvertiser.com", "evadav.com", "pushground.com", "notix.io",
            "push.house", "exdynsrv.com", "tsyndicate.com", "a-ads.com"
    };

    private static boolean isAdHost(String host) {
        if (host == null || host.isEmpty()) return false;
        String h = host.toLowerCase(Locale.ROOT);
        for (String d : AD_HOSTS) {
            if (h.equals(d) || h.endsWith("." + d)) return true;
        }
        return false;
    }

    /** 1x1 transparent GIF (43 bytes) — blocked image requests ke
     *  liye valid jawab, taaki page ke layout/player na atkein. */
    private static final byte[] TINY_GIF = new byte[]{
            0x47, 0x49, 0x46, 0x38, 0x39, 0x61, 0x01, 0x00, 0x01, 0x00,
            (byte) 0x80, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
            0x21, (byte) 0xF9, 0x04, 0x01, 0x00, 0x00, 0x00, 0x00, 0x2C,
            0x00, 0x00, 0x00, 0x00, 0x01, 0x00, 0x01, 0x00, 0x00, 0x02,
            0x02, 0x44, 0x01, 0x00, 0x3B
    };

    /** Blocked ad request ka typed khaali jawab: .js ke liye khaali
     *  JS, tasveeron ke liye 1x1 GIF, .css ke liye khaali CSS, baaki
     *  ke liye khaali text. Bare empty body (purana tareeka) se kuchh
     *  players/loaders atak jate the — ye usi ka ilaaj hai. */
    private static WebResourceResponse emptyAdResponse(String path) {
        String p = path == null ? "" : path.toLowerCase(Locale.ROOT);
        if (p.endsWith(".js")) {
            return new WebResourceResponse("application/javascript", "UTF-8",
                    new ByteArrayInputStream(new byte[0]));
        }
        if (p.endsWith(".gif") || p.endsWith(".png") || p.endsWith(".jpg")
                || p.endsWith(".jpeg") || p.endsWith(".webp") || p.endsWith(".svg")) {
            return new WebResourceResponse("image/gif", null,
                    new ByteArrayInputStream(TINY_GIF));
        }
        if (p.endsWith(".css")) {
            return new WebResourceResponse("text/css", "UTF-8",
                    new ByteArrayInputStream(new byte[0]));
        }
        return new WebResourceResponse("text/plain", "UTF-8",
                new ByteArrayInputStream(new byte[0]));
    }

    // ---------------- Feature: night mode (v6.2)

                                /** Fullscreen template: system bars chhupakar immersive mode. */
    private void applyImmersive() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        // Dialog / permission prompt ke baad bars wapas aa jate hain —
        // fullscreen template me focus milte hi immersive dobara lagao.
        if (hasFocus && pFull) applyImmersive();
    }

    /**
     * JavaScript API available to the page as window.SpWebOS:
     *   SpWebOS.notify(title, body)                    -> notification abhi
     *   SpWebOS.scheduleNotify(seconds, title, body)   -> notification kuch der baad
     *                                                     (app band ho tab bhi aayega)
     *   SpWebOS.keepAlive(true/false)                  -> background foreground-service
     *   SpWebOS.toast(text)                            -> chhota sa toast
     */
    public class SpWebOsBridge {

        @JavascriptInterface
        public void notify(String title, String body) {
            NotifyHelper.post(MainActivity.this,
                    (int) (System.currentTimeMillis() % Integer.MAX_VALUE), title, body);
        }

        @JavascriptInterface
        public void scheduleNotify(double delaySeconds, String title, String body) {
            long when = System.currentTimeMillis() + (long) (delaySeconds * 1000);
            NotifyHelper.schedule(MainActivity.this, when, title, body);
        }

        @JavascriptInterface
        public void keepAlive(boolean on) {
            Intent svc = new Intent(MainActivity.this, WebAppService.class);
            if (on) {
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(svc);
                else startService(svc);
            } else {
                stopService(svc);
            }
        }

        /** blob: download ka doosra hissa — page se aaya base64
         *  Downloads folder me file ban jata hai. */
        @JavascriptInterface
        public void saveDownload(String fileName, String mimeType, String base64) {
            if (base64 == null) {
                runOnUiThread(() -> Toast.makeText(MainActivity.this,
                        "❌ Download failed: file data is missing",
                        Toast.LENGTH_LONG).show());
                return;
            }
            // 32 MB se badi file base64 me bridge se lane par Go
            // phone ki memory bhar sakti hai — saaf mana karo.
            if (base64.length() > 45000000) {
                runOnUiThread(() -> Toast.makeText(MainActivity.this,
                        "❌ File too large (over 32 MB)",
                        Toast.LENGTH_LONG).show());
                return;
            }
            try {
                byte[] bytes = android.util.Base64.decode(
                        base64, android.util.Base64.DEFAULT);
                runOnUiThread(() -> {
                    try {
                        saveBytesToDownloads(fileName, mimeType, bytes);
                    } catch (Exception e) {
                        Toast.makeText(MainActivity.this,
                                "❌ Could not save download: " + e,
                                Toast.LENGTH_LONG).show();
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(MainActivity.this,
                        "❌ Download failed: " + e,
                        Toast.LENGTH_LONG).show());
            }
        }

        @JavascriptInterface
        public void toast(String text) {
            // LENGTH_LONG: download fail ki exact wajah user padh
            // kar bata sake, chhota toast aankh se nikal jata tha.
            runOnUiThread(() -> Toast.makeText(MainActivity.this, text, Toast.LENGTH_LONG).show());
        }
    }

    private boolean allGranted(List<String> perms) {
        for (String p : perms) {
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) return false;
        }
        return true;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_WEB_PERMS && pendingWebRequest != null) {
            PermissionRequest req = pendingWebRequest;
            pendingWebRequest = null;
            List<String> granted = new ArrayList<>();
            for (String res : req.getResources()) {
                String need = null;
                if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(res)) need = Manifest.permission.CAMERA;
                else if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(res)) need = Manifest.permission.RECORD_AUDIO;
                if (need == null) {
                    granted.add(res);
                } else if (checkSelfPermission(need) == PackageManager.PERMISSION_GRANTED) {
                    granted.add(res);
                }
            }
            if (granted.isEmpty()) req.deny();
            else req.grant(granted.toArray(new String[0]));
        } else if (requestCode == REQ_GEO_PERMS && pendingGeoCallback != null) {
            boolean ok = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                    == PackageManager.PERMISSION_GRANTED
                    || checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
                    == PackageManager.PERMISSION_GRANTED;
            pendingGeoCallback.invoke(pendingGeoOrigin, ok, false);
            pendingGeoCallback = null;
            pendingGeoOrigin = null;
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_FILE_CHOOSER) {
            ValueCallback<Uri[]> cb = filePathCallback;
            filePathCallback = null;
            if (cb != null) {
                Uri[] results = null;
                if (resultCode == RESULT_OK && data != null) {
                    // Saare chune hue Uri jama karo: ClipData (multiple),
                    // akela data Uri, warna WebView ka parseResult.
                    List<Uri> uris = new ArrayList<>();
                    ClipData clip = data.getClipData();
                    if (clip != null) {
                        for (int i = 0; i < clip.getItemCount(); i++) {
                            Uri u = clip.getItemAt(i).getUri();
                            if (u != null && !uris.contains(u)) uris.add(u);
                        }
                    }
                    if (uris.isEmpty() && data.getData() != null) {
                        uris.add(data.getData());
                    }
                    if (uris.isEmpty()) {
                        Uri[] parsed = WebChromeClient.FileChooserParams
                                .parseResult(resultCode, data);
                        if (parsed != null) {
                            for (Uri u : parsed) {
                                if (u != null && !uris.contains(u)) uris.add(u);
                            }
                        }
                    }
                    // Upload ke beech process mare to bhi permission
                    // bachi rahe (jahan system de).
                    for (Uri u : uris) {
                        try {
                            getContentResolver().takePersistableUriPermission(u,
                                    Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        } catch (Exception ignored) { }
                    }
                    if (!uris.isEmpty()) results = uris.toArray(new Uri[0]);
                }
                cb.onReceiveValue(results);
            }
        }
    }

    private void exitFullscreen() {
        if (customView == null) return;
        // customView webFrame me joda gaya tha — usi parent se hatao
        // (pehle rootLayout se hatane ki koshish hoti thi, view wahi
        // atka reh jata tha).
        View cv = customView;
        customView = null;
        ViewGroup parent = cv.getParent() instanceof ViewGroup
                ? (ViewGroup) cv.getParent() : null;
        if (parent != null) parent.removeView(cv);
        webView.setVisibility(sessionLocked ? View.INVISIBLE : View.VISIBLE);
        // Panel ka Full Screen ON ho to screen-on hamesha rehna chahiye.
        if (!pFull) {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
        if (customViewCallback != null) {
            customViewCallback.onCustomViewHidden();
            customViewCallback = null;
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        pausedAt = System.currentTimeMillis();
        // v6.3: session + cookies save — app mare to bhi wahi page,
        // history, scroll aur login wapas milein.
        saveSession();
        flushCookies();
        // BG Play OFF: aam browser ki tarah WebView pause ho jata hai
        // (media ruk jata hai). ON: WebView ko pause NAHI karte aur
        // keep-alive service process ko zinda rakhta hai — media
        // background me bajta rehta hai (best effort: OS/OEM battery
        // manager bhaari dabav me app band kar sakta hai).
        if (!pBg) {
            try { webView.onPause(); } catch (Exception ignored) { }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        // v6.1 App Lock: background se wapas aaye aur grace (10
        // second) beet gaya ho to lock screen phir se — jhat se
        // wapas aane (notification shade waghera) par baar-baar PIN
        // nahi mangta.
        if (pLock && !sessionLocked && backgroundAt > 0
                && System.currentTimeMillis() - backgroundAt > 10000) {
            sessionLocked = true;
            if (webView != null) webView.setVisibility(View.INVISIBLE);
            showLockScreen();
        }
        backgroundAt = 0;
        try { webView.onResume(); } catch (Exception ignored) { }
        if (pFull) applyImmersive();
        // v6.5.1 wake-up fix: lambi neend (background/screen-off)
        // ke baad live site (Muse chat jaisi) ka connection stale
        // ho jata tha — thinking ruk jati thi, approval card
        // refresh/tab-change par hi dikhta tha. Page ko jagao
        // (visibility/focus/online/pageshow) taaki site reconnect
        // kar sake. Refresh on resume ON ho aur BG Play OFF ho to
        // soft reload bhi; BG Play ON walo ka media nahi rukta.
        if (pausedAt > 0
                && System.currentTimeMillis() - pausedAt > 60000
                && webView != null && !sessionLocked) {
            wakePage();
            if (pWakeRefresh && !pBg && customView == null) {
                try { webView.reload(); } catch (Exception ignored) { }
            }
        }
        pausedAt = 0;
    }

    /** Page ko jagane wale events — refresh NAHI hota, typed
     *  text aur scroll bache rehte hain. */
    private void wakePage() {
        try {
            webView.evaluateJavascript(
                    "(function(){try{"
                    + "document.dispatchEvent(new Event('visibilitychange'));"
                    + "window.dispatchEvent(new Event('focus'));"
                    + "window.dispatchEvent(new Event('online'));"
                    + "window.dispatchEvent(new Event('pageshow'));"
                    + "}catch(e){}})();", null);
        } catch (Exception ignored) { }
    }

    @Override
    protected void onStop() {
        super.onStop();
        saveSession();
        flushCookies();
        // PiP band karke (X dabakar) app chhode to fullscreen video
        // saaf band ho. PiP ke andar rehte hue activity onStop par
        // aati hi nahi, isliye ye PiP ko nahi kaat-ta.
        if (customView != null && !inPip) exitFullscreen();
        // v6.1 App Lock: background jaate hi waqt note karo — wapas
        // aane par grace (10s) se zyada der ho gayi ho to phir lock.
        if (pLock && !sessionLocked) {
            backgroundAt = System.currentTimeMillis();
        }
    }

    @Override
    public void onBackPressed() {
        if (lockOverlay != null) {
            return; // v6.1: Lock screen par Back kaam nahi karta
        }
        if (errorOverlay != null && errorOverlay.getVisibility() == View.VISIBLE) {
            hideError();
        } else if (panelOverlay != null) {
            closePanel();
        } else if (customView != null) {
            exitFullscreen();
        } else if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }
}
