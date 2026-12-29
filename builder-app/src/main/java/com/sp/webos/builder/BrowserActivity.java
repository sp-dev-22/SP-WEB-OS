package com.sp.webos.builder;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.app.role.RoleManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.Base64;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.GeolocationPermissions;
import android.webkit.JavascriptInterface;
import android.webkit.MimeTypeMap;
import android.webkit.PermissionRequest;
import android.webkit.SslErrorHandler;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebStorage;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * SP Browser (v6.3) — SP WEB OS builder APK ke andar doosri activity.
 * Poora browser ek hi file me: tabs (session restore ke saath),
 * address/search bar, neeli progress line, history, bookmarks,
 * downloads (http/https/blob/data), find in page, desktop/night/ad-block
 * toggles, file upload, fullscreen video, default-browser role.
 *
 * Suraksha: file access band (setAllowFileAccess(false)), content access
 * sirf upload ke liye chalu, mixed content compatibility mode, SSL error
 * par user se poochha jata hai, safe browsing chalu. Page ko sirf ek
 * tang JS bridge milta hai — SpBrowserDl (blob download save + toast);
 * iske alawa koi general-purpose bridge yahan NAHI hai.
 *
 * UI English me hai, demo data kuch nahi — khaali haalat imaandaari se
 * dikhti hai ("No history yet" jaisi).
 */
public class BrowserActivity extends Activity {

    private static final String PREFS = "sp_browser";
    private static final int MAX_TABS = 10;
    private static final int HISTORY_CAP = 200;
    private static final int DOWNLOADS_CAP = 100;

    private static final int REQ_FILE_CHOOSER = 2001;
    private static final int REQ_WEB_PERMS = 2002;
    private static final int REQ_GEO_PERMS = 2003;
    private static final int REQ_NOTIFY_PERM = 2004;
    private static final int REQ_ROLE = 2006;
    private static final int REQ_STORAGE = 2007;

    // v6.5.1: taaza desktop Chrome UA. Sirf UA kaafi nahi tha —
    // WhatsApp Web jaise site chhoti screen width (innerWidth) aur
    // navigator signals (platform/touch/userAgentData.mobile) dekh
    // kar bhi mobile landing par rok dete the. Isliye desktop mode
    // me page ko ~980 CSS px chaudi layout width par fit kiya jata
    // hai (initial scale chhota) aur desktop signals inject hote
    // hain — dekho setDesktopMode() + injectDesktopSignals().
    private static final String DESKTOP_UA =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) "
            + "Chrome/131.0.0.0 Safari/537.36";
    private static final int DESKTOP_LAYOUT_WIDTH = 980;
    // Zoom ke kadam (percent). Menu ke + / - inhi par chalte hain.
    private static final int[] ZOOM_STEPS =
            {50, 75, 90, 100, 110, 125, 150, 175, 200};
    private static final int ZOOM_MIN = 50;
    private static final int ZOOM_MAX = 200;
    // Wake-up: itni der background ke baad resume par page jagao.
    private static final long WAKE_AFTER_MS = 60000;

    private static final int ACCENT = 0xFF1E88E5; // neeli progress line / active tab

    /** Ek tab ki haalat. url khaali = new tab page. pendingUrl woh
     *  URL hai jo session restore ke baad abhi load nahi hua
     *  (sirf active tab turant load hota hai, baaki switch par). */
    private static class Tab {
        WebView web;
        String url = "";
        String title = "";
        String pendingUrl;
        int pendingScroll;
        int scrollY;
        boolean loading;
        int progress;
        String errorUrl;
        String errorMsg;
        // User/app dwara shuru ki gayi navigation (address bar, back/
        // forward, retry, session restore) — redirect block ise na roke.
        String expectedNavUrl;
        long expectedNavUntil;
        // v6.5.1: is tab ka apna zoom (percent). Naya tab default
        // zoom se shuru hota hai; session me save rehta hai.
        int zoom = 100;
        // Desktop mode badla par tab peeche tha — switch par reload.
        boolean desktopDirty;
        // Tab peeche kab gaya (wake-up ke liye) aur pinch-zoom kab
        // se ginna hai (page load ke fit-scale ko zoom na samjho).
        long pausedAt;
        long zoomCaptureAfter;
    }

    private SharedPreferences prefs;
    private boolean desktopMode;
    private int defaultZoom = 100;
    private long backgroundAt;
    // Backup import ke baad recreate par purana session imported
    // session ko overwrite na kare, isliye ek baar save roko.
    private boolean suppressSessionSave;
    private boolean nightMode;
    private boolean adBlock = true;
    private boolean showTabBar = true;
    private boolean redirectBlock = true;
    private long lastBlockedToastAt;
    private String defaultUa = "";

    private final List<Tab> tabs = new ArrayList<>();
    private int activeIndex = 0;

    // ---- UI ----
    private FrameLayout root;
    private LinearLayout column;
    private FrameLayout webFrame;
    private HorizontalScrollView tabScroll;
    private LinearLayout tabStrip;
    private EditText addressBox;
    private Button btnReload;
    private ProgressBar progressBar;
    private LinearLayout findBar;
    private EditText findBox;
    private TextView findCount;
    private Button btnBack;
    private Button btnForward;
    private Button btnTabs;
    private ScrollView ntpView;
    private LinearLayout ntpColumn;
    private EditText ntpSearchBox;
    private LinearLayout errorOverlay;
    private TextView errorText;
    private FrameLayout sheetOverlay;

    /** Night mode me rang badalne wale chrome views. */
    private final List<View> chromeBars = new ArrayList<>();
    private final List<Button> chromeButtons = new ArrayList<>();
    private final List<EditText> chromeFields = new ArrayList<>();

    // ---- WebView sahayak haalat ----
    private ValueCallback<Uri[]> filePathCallback;
    private PermissionRequest pendingWebRequest;
    private GeolocationPermissions.Callback pendingGeoCallback;
    private String pendingGeoOrigin;
    private View customView;
    private WebChromeClient.CustomViewCallback customViewCallback;
    private Runnable pendingStorageAction;
    private final SpBrowserDlBridge dlBridge = new SpBrowserDlBridge();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        desktopMode = prefs.getBoolean("desktop", false);
        defaultZoom = clampZoom(prefs.getInt("defaultZoom", 100));
        nightMode = prefs.getBoolean("night", false);
        adBlock = prefs.getBoolean("adblock", true);
        showTabBar = prefs.getBoolean("showTabBar", true);
        redirectBlock = prefs.getBoolean("redirectBlock", true);
        defaultUa = WebSettings.getDefaultUserAgent(this).replace("; wv", "");

        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);

        buildUi();
        restoreSession();
        applyChromeTheme();
        handleViewIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleViewIntent(intent);
    }

    /** Bahar se aaya link (default browser / VIEW intent) kholo:
     *  active tab new-tab-page hai to usi me, warna naye tab me. */
    private void handleViewIntent(Intent intent) {
        if (intent == null) return;
        String url = null;
        Uri data = intent.getData();
        if (data != null) {
            String scheme = data.getScheme();
            if ("http".equals(scheme) || "https".equals(scheme)) {
                url = data.toString();
            }
        }
        if (url == null) {
            String query = intent.getStringExtra("query");
            if (query != null && !query.trim().isEmpty()
                    && (Intent.ACTION_WEB_SEARCH.equals(intent.getAction())
                        || Intent.ACTION_SEARCH.equals(intent.getAction()))) {
                url = "https://www.google.com/search?q=" + Uri.encode(query.trim());
            }
        }
        if (url == null) return;
        Tab active = activeTab();
        if (active != null && isNewTab(active)) {
            navigate(active, url);
        } else {
            Tab t = createTab(url);
            if (t != null) {
                switchTab(tabs.indexOf(t));
            } else if (active != null) {
                navigate(active, url); // tab limit: usi tab me kholo
            }
        }
        saveSession();
    }

    // ================= UI banana =================

    private void buildUi() {
        root = new FrameLayout(this);
        column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        root.addView(column, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        // ---- Tab strip: chips + naya tab ----
        tabStrip = new LinearLayout(this);
        tabStrip.setOrientation(LinearLayout.HORIZONTAL);
        tabStrip.setGravity(Gravity.CENTER_VERTICAL);
        tabStrip.setPadding(dp(6), dp(6), dp(6), dp(2));
        tabScroll = new HorizontalScrollView(this);
        tabScroll.setHorizontalScrollBarEnabled(false);
        tabScroll.addView(tabStrip, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        chromeBars.add(tabScroll);
        tabScroll.setVisibility(showTabBar ? View.VISIBLE : View.GONE);
        column.addView(tabScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        // ---- Address / search bar ----
        LinearLayout addressBar = new LinearLayout(this);
        addressBar.setOrientation(LinearLayout.HORIZONTAL);
        addressBar.setGravity(Gravity.CENTER_VERTICAL);
        addressBar.setPadding(dp(6), dp(4), dp(6), dp(6));
        chromeBars.add(addressBar);

        addressBox = new EditText(this);
        addressBox.setSingleLine(true);
        addressBox.setTextSize(14);
        addressBox.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_URI);
        addressBox.setImeOptions(EditorInfo.IME_ACTION_GO);
        addressBox.setPadding(dp(14), dp(9), dp(14), dp(9));
        chromeFields.add(addressBox);
        addressBox.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_GO
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                        && event.getAction() == KeyEvent.ACTION_DOWN)) {
                goToAddress();
                return true;
            }
            return false;
        });
        addressBox.setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus) {
                addressBox.selectAll();
            } else {
                updateAddressText();
            }
        });
        addressBar.addView(addressBox, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button btnNewTab = barButton("+");
        btnNewTab.setTextSize(20);
        btnNewTab.setPadding(0, 0, 0, 0);
        btnNewTab.setGravity(Gravity.CENTER);
        btnNewTab.setContentDescription("New tab");
        btnNewTab.setOnClickListener(v -> openNewTab(true));
        addressBar.addView(btnNewTab, compactBarLp());

        btnReload = barButton("↻");
        btnReload.setTextSize(18);
        btnReload.setPadding(0, 0, 0, 0);
        btnReload.setGravity(Gravity.CENTER);
        btnReload.setContentDescription("Reload or stop");
        btnReload.setOnClickListener(v -> {
            Tab t = activeTab();
            if (t == null || isNewTab(t)) return;
            if (t.loading) t.web.stopLoading();
            else t.web.reload();
        });
        addressBar.addView(btnReload, compactBarLp());
        column.addView(addressBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        // ---- Patli neeli progress line ----
        progressBar = new ProgressBar(this, null,
                android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setProgressTintList(ColorStateList.valueOf(ACCENT));
        progressBar.setProgressBackgroundTintList(
                ColorStateList.valueOf(Color.TRANSPARENT));
        progressBar.setVisibility(View.GONE);
        column.addView(progressBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(3)));

        // ---- Find in page bar (chhupa hua) ----
        findBar = buildFindBar();
        findBar.setVisibility(View.GONE);
        column.addView(findBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        // ---- Web frame: active WebView + new tab page + error ----
        webFrame = new FrameLayout(this);
        column.addView(webFrame, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        ntpView = new ScrollView(this);
        ntpView.setFillViewport(true);
        ntpColumn = new LinearLayout(this);
        ntpColumn.setOrientation(LinearLayout.VERTICAL);
        ntpColumn.setPadding(dp(24), dp(48), dp(24), dp(24));
        ntpView.addView(ntpColumn, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        webFrame.addView(ntpView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        errorOverlay = buildErrorOverlay();
        errorOverlay.setVisibility(View.GONE);
        webFrame.addView(errorOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        // ---- Bottom bar: back / forward / tabs / bookmarks / menu ----
        LinearLayout bottomBar = new LinearLayout(this);
        bottomBar.setOrientation(LinearLayout.HORIZONTAL);
        bottomBar.setGravity(Gravity.CENTER_VERTICAL);
        bottomBar.setPadding(dp(4), dp(4), dp(4), dp(4));
        chromeBars.add(bottomBar);

        btnBack = barButton("‹ Back");
        btnBack.setOnClickListener(v -> {
            Tab t = activeTab();
            if (t != null && t.web.canGoBack()) {
                markExpectedHistoryNav(t, -1);
                t.web.goBack();
            }
        });
        bottomBar.addView(btnBack, bottomLp());

        btnForward = barButton("Forward ›");
        btnForward.setOnClickListener(v -> {
            Tab t = activeTab();
            if (t != null && t.web.canGoForward()) {
                markExpectedHistoryNav(t, 1);
                t.web.goForward();
            }
        });
        bottomBar.addView(btnForward, bottomLp());

        btnTabs = barButton("Tabs (1)");
        btnTabs.setOnClickListener(v -> showTabsSheet());
        bottomBar.addView(btnTabs, bottomLp());

        Button btnBookmarks = barButton("Bookmarks");
        btnBookmarks.setOnClickListener(v -> showBookmarksSheet());
        bottomBar.addView(btnBookmarks, bottomLp());

        Button btnMenu = barButton("Menu");
        btnMenu.setOnClickListener(v -> showMenuSheet());
        bottomBar.addView(btnMenu, bottomLp());

        for (Button b : new Button[]{btnBack, btnForward, btnTabs,
                btnBookmarks, btnMenu}) {
            b.setTextSize(12);
            b.setPadding(dp(2), dp(9), dp(2), dp(9));
        }

        column.addView(bottomBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        setContentView(root);
    }

    /** Address bar ke + aur refresh: dono compact, barabar size. */
    private LinearLayout.LayoutParams compactBarLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(40), dp(40));
        lp.leftMargin = dp(6);
        return lp;
    }

    private LinearLayout.LayoutParams bottomLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = dp(2);
        lp.rightMargin = dp(2);
        return lp;
    }

    private LinearLayout buildFindBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(6), dp(4), dp(6), dp(4));
        chromeBars.add(bar);

        findBox = new EditText(this);
        findBox.setSingleLine(true);
        findBox.setTextSize(14);
        findBox.setInputType(InputType.TYPE_CLASS_TEXT);
        findBox.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        findBox.setPadding(dp(12), dp(8), dp(12), dp(8));
        chromeFields.add(findBox);
        findBox.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override
            public void afterTextChanged(Editable s) {
                runFind(s == null ? "" : s.toString());
            }
        });
        findBox.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                        && event.getAction() == KeyEvent.ACTION_DOWN)) {
                Tab t = activeTab();
                if (t != null) t.web.findNext(true);
                return true;
            }
            return false;
        });
        bar.addView(findBox, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        findCount = new TextView(this);
        findCount.setText("0/0");
        findCount.setTextSize(13);
        findCount.setPadding(dp(8), 0, dp(4), 0);
        bar.addView(findCount);

        Button prev = barButton("‹");
        prev.setContentDescription("Previous match");
        prev.setOnClickListener(v -> {
            Tab t = activeTab();
            if (t != null) t.web.findNext(false);
        });
        bar.addView(prev);

        Button next = barButton("›");
        next.setContentDescription("Next match");
        next.setOnClickListener(v -> {
            Tab t = activeTab();
            if (t != null) t.web.findNext(true);
        });
        bar.addView(next);

        Button close = barButton("✕");
        close.setContentDescription("Close find");
        close.setOnClickListener(v -> closeFind());
        bar.addView(close);
        return bar;
    }

    private LinearLayout buildErrorOverlay() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER);
        col.setPadding(dp(28), dp(28), dp(28), dp(28));

        TextView title = new TextView(this);
        title.setText("Page could not load");
        title.setTextSize(18);
        title.setTypeface(null, Typeface.BOLD);
        title.setGravity(Gravity.CENTER);
        col.addView(title);

        errorText = new TextView(this);
        errorText.setTextSize(13);
        errorText.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams textLp = wrapLp();
        textLp.topMargin = dp(10);
        col.addView(errorText, textLp);

        Button retry = accentButton("Retry");
        retry.setOnClickListener(v -> {
            Tab t = activeTab();
            if (t == null) return;
            String url = t.errorUrl != null ? t.errorUrl : t.url;
            t.errorUrl = null;
            t.errorMsg = null;
            updateChrome();
            if (url != null && !url.isEmpty()) {
                markExpectedNav(t, url);
                t.web.loadUrl(url);
            }
            else t.web.reload();
        });
        LinearLayout.LayoutParams retryLp = wrapLp();
        retryLp.topMargin = dp(18);
        col.addView(retry, retryLp);

        Button home = barButton("New tab page");
        home.setOnClickListener(v -> {
            Tab t = activeTab();
            if (t != null) resetTabToNewTab(t);
        });
        LinearLayout.LayoutParams homeLp = wrapLp();
        homeLp.topMargin = dp(10);
        col.addView(home, homeLp);
        return col;
    }

    private LinearLayout.LayoutParams wrapLp() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    // ================= Rang / theme =================

    private int barColor() { return nightMode ? 0xFF1C1C1E : 0xFFFAFAFA; }
    private int pageColor() { return nightMode ? 0xFF121212 : 0xFFFFFFFF; }
    private int textColor() { return nightMode ? 0xFFEEEEEE : 0xFF212121; }
    private int mutedColor() { return nightMode ? 0xFF9E9E9E : 0xFF616161; }
    private int fieldColor() { return nightMode ? 0xFF2C2C2E : 0xFFFFFFFF; }
    private int buttonColor() { return nightMode ? 0xFF2C2C2E : 0xFFEEEEEE; }
    private int borderColor() { return nightMode ? 0xFF424242 : 0xFFBDBDBD; }

    private GradientDrawable rounded(int color, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private Button barButton(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(14);
        b.setMinHeight(0);
        b.setMinWidth(0);
        b.setPadding(dp(10), dp(8), dp(10), dp(8));
        chromeButtons.add(b);
        styleChromeButton(b);
        return b;
    }

    private void styleChromeButton(Button b) {
        b.setTextColor(textColor());
        b.setBackground(rounded(buttonColor(), 8));
    }

    private Button accentButton(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(14);
        b.setMinHeight(0);
        b.setMinWidth(0);
        b.setPadding(dp(16), dp(9), dp(16), dp(9));
        b.setTextColor(0xFFFFFFFF);
        b.setBackground(rounded(ACCENT, 8));
        return b;
    }

    /** Night mode ke hisaab se poori chrome ka rang. Web page ka
     *  dark applyNightToWebView() karta hai. */
    private void applyChromeTheme() {
        root.setBackgroundColor(pageColor());
        column.setBackgroundColor(barColor());
        for (View bar : chromeBars) bar.setBackgroundColor(barColor());
        for (Button b : chromeButtons) styleChromeButton(b);
        for (EditText f : chromeFields) {
            f.setTextColor(textColor());
            f.setHintTextColor(mutedColor());
            GradientDrawable g = rounded(fieldColor(), 16);
            g.setStroke(dp(1), borderColor());
            f.setBackground(g);
        }
        if (findCount != null) findCount.setTextColor(mutedColor());
        if (ntpView != null) ntpView.setBackgroundColor(pageColor());
        if (errorOverlay != null) {
            errorOverlay.setBackgroundColor(pageColor());
            for (int i = 0; i < errorOverlay.getChildCount(); i++) {
                View child = errorOverlay.getChildAt(i);
                if (child instanceof TextView && !(child instanceof Button)) {
                    ((TextView) child).setTextColor(textColor());
                }
            }
            if (errorText != null) errorText.setTextColor(mutedColor());
        }
        rebuildTabStrip();
        Tab t = activeTab();
        if (t != null && isNewTab(t)) refreshNewTabPage();
        updateChrome();
    }

    // ================= Tabs =================

    private Tab activeTab() {
        if (tabs.isEmpty()) return null;
        int i = Math.max(0, Math.min(activeIndex, tabs.size() - 1));
        return tabs.get(i);
    }

    private boolean isNewTab(Tab t) {
        return t == null || t.url == null || t.url.isEmpty();
    }

    /** Naya tab banao (load switchTab par hoga). Limit paar ho to
     *  null + toast. url khaali = new tab page. */
    private Tab createTab(String url) {
        if (tabs.size() >= MAX_TABS) {
            toast("Tab limit reached (" + MAX_TABS + "). Close a tab first.");
            return null;
        }
        final Tab t = new Tab();
        t.zoom = defaultZoom;
        t.web = buildWebView(t);
        if (url != null && !url.isEmpty()) {
            t.url = url;
            t.pendingUrl = url;
        }
        tabs.add(t);
        return t;
    }

    private void openNewTab(boolean focusSearch) {
        Tab t = createTab("");
        if (t == null) return;
        switchTab(tabs.indexOf(t));
        saveSession();
        if (focusSearch && ntpSearchBox != null) {
            ntpSearchBox.requestFocus();
            showKeyboard(ntpSearchBox);
        }
    }

    private void switchTab(int index) {
        if (tabs.isEmpty()) return;
        // Tab switch par address bar focus/select na ho, keyboard band rahe.
        // (View hatne par focus apne aap address bar par ja sakta hai,
        // isliye switch ke baad post me bhi saaf karo. openNewTab(true)
        // iske baad search box ko khud focus karta hai.)
        clearChromeFocusAndKeyboard();
        int target = Math.max(0, Math.min(index, tabs.size() - 1));
        Tab old = activeTab();
        if (old != null && old.web.getParent() != null) {
            old.scrollY = old.web.getScrollY();
            old.pausedAt = System.currentTimeMillis();
            webFrame.removeView(old.web);
            try { old.web.onPause(); } catch (Exception ignored) { }
        }
        activeIndex = target;
        Tab t = tabs.get(target);
        if (t.web.getParent() != null) {
            ((ViewGroup) t.web.getParent()).removeView(t.web);
        }
        webFrame.addView(t.web, 0, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        try { t.web.onResume(); } catch (Exception ignored) { }
        if (t.desktopDirty && t.pendingUrl == null && !isNewTab(t)) {
            // Desktop mode peeche wale tab par badla tha — ab naye
            // mode (UA + layout width) ke saath reload karo.
            t.desktopDirty = false;
            applyTabScale(t);
            t.web.reload();
        } else if (t.pausedAt > 0
                && System.currentTimeMillis() - t.pausedAt > WAKE_AFTER_MS
                && t.pendingUrl == null && !isNewTab(t)) {
            // Lambi der peeche raha tab: live site ka connection
            // stale ho sakta hai — page ko jagao (refresh nahi).
            wakePage(t.web);
        }
        t.pausedAt = 0;
        if (t.pendingUrl != null) {
            String url = t.pendingUrl;
            t.pendingUrl = null;
            markExpectedNav(t, url);
            t.web.loadUrl(url);
        }
        closeFind();
        if (isNewTab(t)) refreshNewTabPage();
        rebuildTabStrip();
        updateChrome();
        if (addressBox != null) {
            // Sirf address bar: openNewTab(true) ne search box focus
            // kiya ho to wo na kate.
            addressBox.post(() -> {
                if (addressBox.hasFocus()) {
                    addressBox.clearFocus();
                    hideKeyboard(addressBox);
                }
            });
        }
        // Active chip dikhai de, isliye strip ko wahan scroll karo.
        if (showTabBar && target < tabStrip.getChildCount()) {
            final View chip = tabStrip.getChildAt(target);
            tabScroll.post(() -> tabScroll.smoothScrollTo(chip.getLeft(), 0));
        }
    }

    /** Address/find/search box ka focus saaf karo aur keyboard band karo.
     *  Page ke input ka focus bhi tab switch par nahi rehna chahiye. */
    private void clearChromeFocusAndKeyboard() {
        try {
            View focused = getCurrentFocus();
            if (focused != null) focused.clearFocus();
            if (addressBox != null && addressBox.hasFocus()) {
                addressBox.clearFocus();
            }
            InputMethodManager imm = (InputMethodManager)
                    getSystemService(INPUT_METHOD_SERVICE);
            View tokenView = root != null ? root : addressBox;
            if (imm != null && tokenView != null
                    && tokenView.getWindowToken() != null) {
                imm.hideSoftInputFromWindow(tokenView.getWindowToken(), 0);
            }
        } catch (Exception ignored) { }
    }

    private void closeTab(int index) {
        if (index < 0 || index >= tabs.size()) return;
        if (tabs.size() == 1) {
            // Aakhiri tab band = new tab page par wapas.
            resetTabToNewTab(tabs.get(0));
            saveSession();
            return;
        }
        Tab removed = tabs.remove(index);
        if (removed.web.getParent() != null) {
            ((ViewGroup) removed.web.getParent()).removeView(removed.web);
        }
        try { removed.web.destroy(); } catch (Exception ignored) { }
        if (index < activeIndex) activeIndex--;
        if (activeIndex >= tabs.size()) activeIndex = tabs.size() - 1;
        switchTab(activeIndex);
        saveSession();
    }

    private void resetTabToNewTab(Tab t) {
        t.url = "";
        t.title = "";
        t.pendingUrl = null;
        t.pendingScroll = 0;
        t.scrollY = 0;
        t.loading = false;
        t.progress = 0;
        t.errorUrl = null;
        t.errorMsg = null;
        t.zoom = defaultZoom;
        t.desktopDirty = false;
        applyTabScale(t);
        try {
            t.web.stopLoading();
            markExpectedNav(t, "about:blank");
            t.web.loadUrl("about:blank");
            t.web.clearHistory();
        } catch (Exception ignored) { }
        refreshNewTabPage();
        rebuildTabStrip();
        updateChrome();
    }

    private String tabLabel(Tab t) {
        if (isNewTab(t) || "about:blank".equals(t.url)) return "New tab";
        if (t.title != null && !t.title.trim().isEmpty()) return t.title.trim();
        String host = hostOf(t.url);
        return host.isEmpty() ? t.url : host;
    }

    private void rebuildTabStrip() {
        if (tabStrip == null) return;
        tabStrip.removeAllViews();
        for (int i = 0; i < tabs.size(); i++) {
            final int index = i;
            Tab t = tabs.get(i);
            boolean active = i == activeIndex;

            LinearLayout chip = new LinearLayout(this);
            chip.setOrientation(LinearLayout.HORIZONTAL);
            chip.setGravity(Gravity.CENTER_VERTICAL);
            chip.setPadding(dp(10), dp(5), dp(4), dp(5));
            GradientDrawable bg = rounded(
                    active ? ACCENT : buttonColor(), 14);
            if (!active) bg.setStroke(dp(1), borderColor());
            chip.setBackground(bg);

            TextView label = new TextView(this);
            String text = tabLabel(t);
            if (text.length() > 18) text = text.substring(0, 18) + "…";
            label.setText(text);
            label.setTextSize(13);
            label.setSingleLine(true);
            label.setTextColor(active ? 0xFFFFFFFF : textColor());
            chip.addView(label);

            TextView close = new TextView(this);
            close.setText("✕");
            close.setTextSize(13);
            close.setTextColor(active ? 0xFFFFFFFF : mutedColor());
            close.setPadding(dp(8), dp(2), dp(6), dp(2));
            close.setContentDescription("Close tab");
            close.setOnClickListener(v -> closeTab(index));
            chip.addView(close);

            chip.setOnClickListener(v -> {
                if (index != activeIndex) {
                    switchTab(index);
                    saveSession();
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = dp(6);
            tabStrip.addView(chip, lp);
        }
        TextView plus = new TextView(this);
        plus.setText("＋");
        plus.setTextSize(18);
        plus.setTextColor(textColor());
        plus.setPadding(dp(8), dp(2), dp(8), dp(2));
        plus.setContentDescription("New tab");
        plus.setOnClickListener(v -> openNewTab(true));
        tabStrip.addView(plus);
    }

    // ================= Session restore =================

    private void restoreSession() {
        try {
            String raw = prefs.getString("session", "");
            if (raw != null && !raw.isEmpty()) {
                JSONObject obj = new JSONObject(raw);
                JSONArray arr = obj.optJSONArray("tabs");
                if (arr != null) {
                    for (int i = 0; i < arr.length() && tabs.size() < MAX_TABS; i++) {
                        JSONObject e = arr.optJSONObject(i);
                        if (e == null) continue;
                        String url = e.optString("url", "");
                        Tab t = createTab(url);
                        if (t == null) break;
                        t.title = e.optString("title", "");
                        t.zoom = clampZoom(e.optInt("zoom", defaultZoom));
                        applyTabScale(t);
                        t.pendingScroll = e.optInt("scroll", 0);
                        t.scrollY = t.pendingScroll;
                    }
                }
                activeIndex = obj.optInt("active", 0);
            }
        } catch (Exception ignored) { }
        if (tabs.isEmpty()) {
            createTab("");
            activeIndex = 0;
        }
        if (activeIndex < 0 || activeIndex >= tabs.size()) activeIndex = 0;
        switchTab(activeIndex);
    }

    private void saveSession() {
        if (suppressSessionSave) return;
        try {
            Tab active = activeTab();
            if (active != null && active.web.getParent() != null) {
                active.scrollY = active.web.getScrollY();
            }
            JSONArray arr = new JSONArray();
            for (Tab t : tabs) {
                JSONObject e = new JSONObject();
                String url = t.pendingUrl != null ? t.pendingUrl : t.url;
                e.put("url", url == null ? "" : url);
                e.put("title", t.title == null ? "" : t.title);
                e.put("scroll", t.scrollY);
                e.put("zoom", t.zoom);
                arr.put(e);
            }
            JSONObject obj = new JSONObject();
            obj.put("tabs", arr);
            obj.put("active", activeIndex);
            prefs.edit().putString("session", obj.toString()).apply();
        } catch (Exception ignored) { }
    }

    // ================= WebView banana =================

    private WebView buildWebView(final Tab t) {
        WebView web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setGeolocationEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        // Browser suraksha: local file access band, content access
        // sirf upload (content:// Uri) ke liye chalu.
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
        s.setLoadsImagesAutomatically(true);
        s.setDefaultTextEncodingName("UTF-8");
        // v6.5.1 zoom: page scale (Chrome jaisa), text-only nahi.
        // Asli scale applyTabScale() lagata hai (desktop fit ke
        // saath); yahan shuruaati haalat de do taaki pehla load
        // sahi scale par ho.
        s.setTextZoom(100);
        web.setInitialScale(effectiveScalePercent(t));
        if (Build.VERSION.SDK_INT >= 26) s.setSafeBrowsingEnabled(true);
        s.setUserAgentString(desktopMode ? DESKTOP_UA : defaultUa);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        applyNightToSettings(s);
        web.setBackgroundColor(pageColor());

        web.addJavascriptInterface(dlBridge, "SpBrowserDl");
        web.setDownloadListener((url, userAgent, contentDisposition,
                mimeType, contentLength) ->
                startDownload(t, url, userAgent, contentDisposition, mimeType));
        web.setFindListener((activeMatchOrdinal, numberOfMatches, isDoneCounting) -> {
            if (t == activeTab() && findCount != null) {
                int current = numberOfMatches == 0 ? 0 : activeMatchOrdinal + 1;
                findCount.setText(current + "/" + numberOfMatches);
            }
        });
        web.setWebViewClient(buildWebViewClient(t));
        web.setWebChromeClient(buildWebChromeClient(t));
        return web;
    }

    private WebViewClient buildWebViewClient(final Tab t) {
        return new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view,
                                                    WebResourceRequest request) {
                if (request == null || request.getUrl() == null) return true;
                String url = request.getUrl().toString();
                String lower = url.toLowerCase(Locale.ROOT);
                if (lower.startsWith("http://") || lower.startsWith("https://")
                        || lower.startsWith("about:") || lower.startsWith("blob:")
                        || lower.startsWith("data:")) {
                    // Redirect block: bina user tap (hasGesture=false) ke
                    // cross-site main-frame navigation roko. isRedirect()
                    // sirf server 3xx chain par true hota hai jab ye
                    // callback aata hai; JS/meta-refresh redirect par wo
                    // false rehta hai, isliye faisla gesture + cross-site
                    // par hai, sirf isRedirect par nahi. Server 3xx
                    // chain (isRedirect=true: shortlink, login, payment
                    // return) jaan-bujh kar chhodi gayi hai — WebView
                    // use khud follow karta hai, todne se sahi flows
                    // tootenge. Rukta hai JS/meta-refresh wala bina-tap
                    // cross-site redirect.
                    if (redirectBlock && request.isForMainFrame()
                            && !request.hasGesture()
                            && !request.isRedirect()
                            && (lower.startsWith("http://")
                                || lower.startsWith("https://"))
                            && !isExpectedNav(t, url)
                            && isCrossSiteRedirect(view, url)) {
                        blockedToast("Redirect blocked: "
                                + hostOf(url));
                        return true;
                    }
                    return false; // isi WebView me khule
                }
                // tel:, mailto:, sms:, geo:, intent:, market: -> Android ko do,
                // lekin bina tap ke auto intent/popup spam roko.
                if (redirectBlock && !request.hasGesture()
                        && !request.isRedirect()
                        && !isExpectedNav(t, url)
                        && hasLoadedPage(view)) {
                    String scheme = request.getUrl().getScheme();
                    blockedToast("Redirect blocked: "
                            + (scheme == null ? "link" : scheme));
                    return true;
                }
                try {
                    if (lower.startsWith("intent:")) {
                        Intent intent = Intent.parseUri(url, Intent.URI_INTENT_SCHEME);
                        try {
                            startActivity(intent);
                        } catch (Exception e) {
                            String fb = intent.getStringExtra("browser_fallback_url");
                            if (fb != null && !fb.isEmpty()) {
                                markExpectedNav(t, fb);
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
            public WebResourceResponse shouldInterceptRequest(
                    WebView view, WebResourceRequest request) {
                // Ad block: ad/tracker host ki sub-resource roko.
                // Main-frame document kabhi nahi rukta, aur video ki
                // asal media (googlevideo) bhi nahi.
                if (adBlock && request != null && !request.isForMainFrame()) {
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
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                super.onPageStarted(view, url, favicon);
                if (desktopMode) injectDesktopSignals(view);
                if (url != null && !"about:blank".equals(url)) {
                    t.url = url;
                    t.errorUrl = null;
                    t.errorMsg = null;
                }
                if (url != null && url.equals(t.expectedNavUrl)) {
                    t.expectedNavUrl = null;
                }
                t.loading = true;
                t.progress = 0;
                if (t == activeTab()) updateChrome();
            }

            @Override
            public void doUpdateVisitedHistory(WebView view, String url,
                                               boolean isReload) {
                super.doUpdateVisitedHistory(view, url, isReload);
                if (url != null && !"about:blank".equals(url)) {
                    t.url = url;
                    if (!isReload) recordHistory(url, view.getTitle());
                }
                if (t == activeTab()) updateChrome();
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                t.expectedNavUrl = null;
                t.loading = false;
                t.progress = 100;
                if (url != null && !"about:blank".equals(url)) {
                    t.url = url;
                    String title = view.getTitle();
                    if (title != null && !title.isEmpty()) t.title = title;
                    recordHistory(url, t.title);
                }
                injectDownloadShim(view);
                if (desktopMode) injectDesktopSignals(view);
                // Load ke fit-scale ko pinch zoom na ginno — thodi
                // der baad se scale badlav tab ke zoom me save hoga.
                t.zoomCaptureAfter = System.currentTimeMillis() + 1500;
                if (nightMode && Build.VERSION.SDK_INT < 29) {
                    applyNightCss(view, true);
                }
                try { CookieManager.getInstance().flush(); } catch (Exception ignored) { }
                if (t.pendingScroll > 0) {
                    final int y = t.pendingScroll;
                    t.pendingScroll = 0;
                    view.post(() -> view.scrollTo(0, y));
                }
                rebuildTabStrip();
                if (t == activeTab()) updateChrome();
                saveSession();
            }

            @Override
            public void onScaleChanged(WebView view, float oldScale,
                                       float newScale) {
                super.onScaleChanged(view, oldScale, newScale);
                // Pinch zoom ko tab ke zoom me yaad rakho (session
                // ke saath bachega). Desktop fit-scale ke hisaab se
                // relative percent nikalo, taaki menu ka % sahi rahe.
                if (t.loading || newScale <= 0
                        || System.currentTimeMillis() < t.zoomCaptureAfter) {
                    return;
                }
                int base = desktopMode ? desktopFitPercent() : 100;
                float density = getResources()
                        .getDisplayMetrics().density;
                if (density <= 0) density = 1f;
                int z = clampZoom(Math.round(
                        newScale * 10000f / (base * density)));
                if (z != t.zoom) {
                    t.zoom = z;
                    saveSession();
                }
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request,
                                        WebResourceError error) {
                super.onReceivedError(view, request, error);
                if (request != null && request.isForMainFrame()
                        && request.getUrl() != null
                        && !"about:blank".equals(request.getUrl().toString())) {
                    t.loading = false;
                    t.errorUrl = request.getUrl().toString();
                    t.errorMsg = error == null ? ""
                            : String.valueOf(error.getDescription());
                    if (t == activeTab()) updateChrome();
                }
            }

            @Override
            public void onReceivedHttpError(WebView view, WebResourceRequest request,
                                            WebResourceResponse errorResponse) {
                super.onReceivedHttpError(view, request, errorResponse);
                if (request != null && request.isForMainFrame()
                        && errorResponse != null
                        && errorResponse.getStatusCode() >= 400
                        && t == activeTab()) {
                    toast("Server reply: HTTP " + errorResponse.getStatusCode());
                }
            }

            @Override
            public void onReceivedSslError(WebView view, SslErrorHandler handler,
                                           SslError error) {
                // Andha proceed NAHI: user ko batao, faisla usi ka.
                String what = "has a certificate problem";
                if (error != null) {
                    switch (error.getPrimaryError()) {
                        case SslError.SSL_EXPIRED:
                            what = "has an expired certificate"; break;
                        case SslError.SSL_IDMISMATCH:
                            what = "has a certificate that does not match the site name"; break;
                        case SslError.SSL_NOTYETVALID:
                            what = "has a certificate that is not valid yet"; break;
                        case SslError.SSL_UNTRUSTED:
                            what = "has an untrusted certificate"; break;
                        default: break;
                    }
                }
                String host = "";
                try {
                    if (error != null) host = Uri.parse(error.getUrl()).getHost();
                } catch (Exception ignored) { }
                new AlertDialog.Builder(BrowserActivity.this)
                        .setTitle("Security warning")
                        .setMessage((host == null || host.isEmpty() ? "This website" : host)
                                + " " + what + ".\n\nGoing ahead can be risky "
                                + "(never do this on password or banking sites). "
                                + "Open it anyway?")
                        .setPositiveButton("Open anyway", (d, w) -> handler.proceed())
                        .setNegativeButton("Cancel", (d, w) -> handler.cancel())
                        .setOnCancelListener(d -> handler.cancel())
                        .show();
            }
        };
    }

    private WebChromeClient buildWebChromeClient(final Tab t) {
        return new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                super.onProgressChanged(view, newProgress);
                t.progress = newProgress;
                if (newProgress >= 100) t.loading = false;
                if (t == activeTab()) updateProgress();
            }

            @Override
            public void onReceivedTitle(WebView view, String title) {
                super.onReceivedTitle(view, title);
                if (title != null && !title.isEmpty()
                        && !title.equals(t.title)) {
                    t.title = title;
                    rebuildTabStrip();
                }
            }

            @Override
            public boolean onCreateWindow(WebView view, boolean isDialog,
                                          boolean isUserGesture,
                                          android.os.Message resultMsg) {
                // Bina user tap ke popup spam roko (redirect block ON ho to).
                if (redirectBlock && !isUserGesture) {
                    WebView.HitTestResult hit0 = view.getHitTestResult();
                    String hitUrl = hit0 == null ? null : hit0.getExtra();
                    String host = hitUrl == null ? "" : hostOf(hitUrl);
                    blockedToast(host.isEmpty()
                            ? "Popup blocked"
                            : "Popup blocked: " + host);
                    return false;
                }
                // target=_blank / window.open = naya tab.
                WebView.HitTestResult hit = view.getHitTestResult();
                String url = hit == null ? null : hit.getExtra();
                if (url != null && (url.startsWith("http://")
                        || url.startsWith("https://"))) {
                    Tab nt = createTab(url);
                    if (nt != null) {
                        switchTab(tabs.indexOf(nt));
                        saveSession();
                        return true;
                    }
                    markExpectedNav(t, url);
                    view.loadUrl(url); // tab limit: usi tab me
                    return true;
                }
                Tab nt = createTab("about:blank");
                if (nt == null) return false;
                nt.pendingUrl = null; // asal URL transport se aayega
                switchTab(tabs.indexOf(nt));
                WebView.WebViewTransport transport =
                        (WebView.WebViewTransport) resultMsg.obj;
                transport.setWebView(nt.web);
                resultMsg.sendToTarget();
                saveSession();
                return true;
            }

            @Override
            public boolean onShowFileChooser(WebView view,
                                             ValueCallback<Uri[]> callback,
                                             FileChooserParams params) {
                return handleFileChooser(callback, params);
            }

            @Override
            public void onPermissionRequest(PermissionRequest request) {
                List<String> androidPerms = new ArrayList<>();
                boolean directGrant = false;
                for (String res : request.getResources()) {
                    if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(res)) {
                        androidPerms.add(Manifest.permission.CAMERA);
                    } else if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(res)) {
                        androidPerms.add(Manifest.permission.RECORD_AUDIO);
                    } else {
                        directGrant = true; // protected media / midi jaisa
                    }
                }
                if (androidPerms.isEmpty() || allGranted(androidPerms)) {
                    request.grant(request.getResources());
                    return;
                }
                if (pendingWebRequest != null) {
                    if (!directGrant) request.deny();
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

            @Override
            public void onShowCustomView(View view, CustomViewCallback callback) {
                if (customView != null) {
                    callback.onCustomViewHidden();
                    return;
                }
                customView = view;
                customViewCallback = callback;
                view.setBackgroundColor(Color.BLACK);
                column.setVisibility(View.GONE);
                root.addView(view, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));
                getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            }

            @Override
            public void onHideCustomView() {
                exitFullscreen();
            }
        };
    }

    private void exitFullscreen() {
        if (customView == null) return;
        root.removeView(customView);
        customView = null;
        column.setVisibility(View.VISIBLE);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (customViewCallback != null) {
            customViewCallback.onCustomViewHidden();
            customViewCallback = null;
        }
    }

    // ================= Navigation / chrome haalat =================

    /** Likha hua text URL hai ya search? URL lagta hai to wahi,
     *  warna Google search. Scheme na ho to https:// jod do. */
    private String normalizeInput(String text) {
        String trimmed = text == null ? "" : text.trim();
        if (trimmed.isEmpty()) return "";
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.startsWith("http://") || lower.startsWith("https://")) {
            return trimmed;
        }
        if (!trimmed.contains(" ") && trimmed.contains(".")
                && !trimmed.startsWith(".") && !trimmed.endsWith(".")) {
            return "https://" + trimmed;
        }
        return "https://www.google.com/search?q=" + Uri.encode(trimmed);
    }

    private void navigate(Tab t, String url) {
        if (t == null || url == null || url.isEmpty()) return;
        t.url = url;
        t.title = "";
        t.pendingUrl = null;
        t.pendingScroll = 0;
        t.errorUrl = null;
        t.errorMsg = null;
        t.loading = true;
        markExpectedNav(t, url);
        t.web.loadUrl(url);
        rebuildTabStrip();
        updateChrome();
    }

    private void goToAddress() {
        Tab t = activeTab();
        if (t == null) return;
        String url = normalizeInput(addressBox.getText().toString());
        if (url.isEmpty()) return;
        hideKeyboard(addressBox);
        addressBox.clearFocus();
        navigate(t, url);
        saveSession();
    }

    private void updateAddressText() {
        if (addressBox == null || addressBox.hasFocus()) return;
        Tab t = activeTab();
        String url = t == null ? "" : t.url;
        if (url == null || "about:blank".equals(url)) url = "";
        if (!url.equals(addressBox.getText().toString())) {
            addressBox.setText(url);
        }
    }

    private void updateProgress() {
        Tab t = activeTab();
        if (t == null || progressBar == null) return;
        progressBar.setProgress(t.progress);
        progressBar.setVisibility(
                t.loading && t.progress < 100 ? View.VISIBLE : View.GONE);
        if (btnReload != null) btnReload.setText(t.loading ? "✕" : "↻");
    }

    private void updateChrome() {
        Tab t = activeTab();
        if (t == null) return;
        boolean canBack = t.web.canGoBack();
        boolean canForward = t.web.canGoForward();
        btnBack.setEnabled(canBack);
        btnBack.setAlpha(canBack ? 1f : 0.35f);
        btnForward.setEnabled(canForward);
        btnForward.setAlpha(canForward ? 1f : 0.35f);
        btnTabs.setText("Tabs (" + tabs.size() + ")");
        updateAddressText();
        updateProgress();
        ntpView.setVisibility(isNewTab(t) ? View.VISIBLE : View.GONE);
        if (t.errorUrl != null && !isNewTab(t)) {
            errorText.setText(t.errorUrl
                    + (t.errorMsg == null || t.errorMsg.isEmpty()
                        ? "" : "\n\n" + t.errorMsg)
                    + "\n\nCheck your internet connection and tap Retry.");
            errorOverlay.setVisibility(View.VISIBLE);
            errorOverlay.bringToFront();
        } else {
            errorOverlay.setVisibility(View.GONE);
        }
    }

    // ================= New tab page =================

    /** Logo/naam + search box, aur bookmarks hon to unki list.
     *  Demo data kuch nahi. */
    private void refreshNewTabPage() {
        if (ntpColumn == null) return;
        ntpColumn.removeAllViews();
        ntpView.setBackgroundColor(pageColor());

        TextView logo = new TextView(this);
        logo.setText("SP Browser");
        logo.setTextSize(34);
        logo.setTypeface(null, Typeface.BOLD);
        logo.setTextColor(ACCENT);
        logo.setGravity(Gravity.CENTER);
        ntpColumn.addView(logo, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout searchRow = new LinearLayout(this);
        searchRow.setOrientation(LinearLayout.HORIZONTAL);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams searchLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        searchLp.topMargin = dp(28);

        ntpSearchBox = new EditText(this);
        ntpSearchBox.setSingleLine(true);
        ntpSearchBox.setTextSize(15);
        ntpSearchBox.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_URI);
        ntpSearchBox.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        ntpSearchBox.setPadding(dp(14), dp(10), dp(14), dp(10));
        ntpSearchBox.setTextColor(textColor());
        ntpSearchBox.setHintTextColor(mutedColor());
        GradientDrawable fieldBg = rounded(fieldColor(), 20);
        fieldBg.setStroke(dp(1), borderColor());
        ntpSearchBox.setBackground(fieldBg);
        final EditText searchBox = ntpSearchBox;
        searchBox.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                        && event.getAction() == KeyEvent.ACTION_DOWN)) {
                submitNewTabSearch(searchBox);
                return true;
            }
            return false;
        });
        searchRow.addView(searchBox, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button searchBtn = accentButton("Search");
        searchBtn.setOnClickListener(v -> submitNewTabSearch(searchBox));
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        btnLp.leftMargin = dp(8);
        searchRow.addView(searchBtn, btnLp);
        ntpColumn.addView(searchRow, searchLp);

        JSONArray bookmarks = loadArray("bookmarks");
        if (bookmarks.length() > 0) {
            TextView heading = new TextView(this);
            heading.setText("Bookmarks");
            heading.setTextSize(16);
            heading.setTypeface(null, Typeface.BOLD);
            heading.setTextColor(textColor());
            LinearLayout.LayoutParams headLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            headLp.topMargin = dp(32);
            headLp.bottomMargin = dp(6);
            ntpColumn.addView(heading, headLp);
            for (int i = bookmarks.length() - 1; i >= 0; i--) {
                JSONObject e = bookmarks.optJSONObject(i);
                if (e == null) continue;
                final String url = e.optString("url", "");
                if (url.isEmpty()) continue;
                ntpColumn.addView(listRow(
                        displayTitle(e.optString("title", ""), url), url,
                        null, () -> {
                            Tab t = activeTab();
                            if (t != null) navigate(t, url);
                        }, null));
            }
        }
    }

    private void submitNewTabSearch(EditText box) {
        String url = normalizeInput(box.getText().toString());
        if (url.isEmpty()) return;
        hideKeyboard(box);
        Tab t = activeTab();
        if (t != null) navigate(t, url);
        saveSession();
    }

    // ================= Find in page =================

    private void openFind() {
        Tab t = activeTab();
        if (t == null || isNewTab(t)) {
            toast("Open a page first");
            return;
        }
        findBar.setVisibility(View.VISIBLE);
        findBox.requestFocus();
        findBox.selectAll();
        showKeyboard(findBox);
        runFind(findBox.getText().toString());
    }

    private void runFind(String query) {
        Tab t = activeTab();
        if (t == null) return;
        if (query == null || query.isEmpty()) {
            t.web.clearMatches();
            findCount.setText("0/0");
            return;
        }
        t.web.findAllAsync(query);
    }

    private void closeFind() {
        if (findBar == null || findBar.getVisibility() != View.VISIBLE) return;
        findBar.setVisibility(View.GONE);
        Tab t = activeTab();
        if (t != null) t.web.clearMatches();
        hideKeyboard(findBox);
    }

    // ================= Sheets (menu / lists) =================

    /** Neeche se khulne wala panel. Bahar tap ya Back = band. */
    private void showSheet(String title, View content) {
        closeSheet();
        sheetOverlay = new FrameLayout(this);
        sheetOverlay.setBackgroundColor(0x66000000);
        sheetOverlay.setOnClickListener(v -> closeSheet());

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(pageColor());
        panel.setOnClickListener(v -> { });

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(16), dp(10), dp(8), dp(6));
        TextView titleView = new TextView(this);
        titleView.setText(title);
        titleView.setTextSize(17);
        titleView.setTypeface(null, Typeface.BOLD);
        titleView.setTextColor(textColor());
        header.addView(titleView, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView close = new TextView(this);
        close.setText("✕");
        close.setTextSize(18);
        close.setTextColor(mutedColor());
        close.setPadding(dp(12), dp(6), dp(12), dp(6));
        close.setContentDescription("Close");
        close.setOnClickListener(v -> closeSheet());
        header.addView(close);
        panel.addView(header);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(content, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        panel.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        int height = (int) (getResources().getDisplayMetrics().heightPixels * 0.78f);
        FrameLayout.LayoutParams panelLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, height);
        panelLp.gravity = Gravity.BOTTOM;
        sheetOverlay.addView(panel, panelLp);
        root.addView(sheetOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void closeSheet() {
        if (sheetOverlay != null) {
            root.removeView(sheetOverlay);
            sheetOverlay = null;
        }
    }

    private LinearLayout sheetColumn() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(8), dp(4), dp(8), dp(16));
        return col;
    }

    /** Menu ki ek patti (poori chaudi button). */
    private Button menuRow(String label, Runnable action) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(15);
        b.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        b.setMinHeight(0);
        b.setPadding(dp(14), dp(12), dp(14), dp(12));
        b.setTextColor(textColor());
        b.setBackground(rounded(buttonColor(), 10));
        b.setOnClickListener(v -> action.run());
        return b;
    }

    private void addMenuRow(LinearLayout col, String label, Runnable action) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(6);
        col.addView(menuRow(label, action), lp);
    }

    private String onOff(boolean on) {
        return on ? "ON" : "OFF";
    }

    /** List ki ek patti: title, neeche chhoti detail, chaaho to
     *  daahine ek chhota action button (✕ jaisa). */
    private View listRow(String title, String detail, String actionLabel,
                         Runnable onTap, Runnable onAction) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(12), dp(10), dp(8), dp(10));
        row.setBackground(rounded(buttonColor(), 10));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView titleView = new TextView(this);
        titleView.setText(title);
        titleView.setTextSize(15);
        titleView.setTextColor(textColor());
        titleView.setSingleLine(true);
        titleView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(titleView);
        if (detail != null && !detail.isEmpty()) {
            TextView detailView = new TextView(this);
            detailView.setText(detail);
            detailView.setTextSize(12);
            detailView.setTextColor(mutedColor());
            detailView.setSingleLine(true);
            detailView.setEllipsize(android.text.TextUtils.TruncateAt.END);
            texts.addView(detailView);
        }
        row.addView(texts, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (actionLabel != null && onAction != null) {
            TextView action = new TextView(this);
            action.setText(actionLabel);
            action.setTextSize(16);
            action.setTextColor(mutedColor());
            action.setPadding(dp(12), dp(8), dp(12), dp(8));
            action.setOnClickListener(v -> onAction.run());
            row.addView(action);
        }
        if (onTap != null) row.setOnClickListener(v -> onTap.run());

        LinearLayout wrapper = new LinearLayout(this);
        wrapper.setOrientation(LinearLayout.VERTICAL);
        wrapper.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(6);
        wrapper.addView(row, lp);
        return wrapper;
    }

    private TextView emptyText(String message) {
        TextView tv = new TextView(this);
        tv.setText(message);
        tv.setTextSize(15);
        tv.setTextColor(mutedColor());
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(16), dp(36), dp(16), dp(36));
        tv.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        return tv;
    }

    // ================= Menu =================

    private void showMenuSheet() {
        LinearLayout col = sheetColumn();
        Tab t = activeTab();
        boolean hasPage = t != null && !isNewTab(t)
                && !"about:blank".equals(t.url);

        addMenuRow(col, "New tab", () -> {
            closeSheet();
            openNewTab(true);
        });
        if (hasPage) {
            boolean bookmarked = isBookmarked(t.url);
            addMenuRow(col, bookmarked ? "Remove bookmark" : "Add bookmark", () -> {
                toggleBookmark();
                closeSheet();
            });
        }
        addMenuRow(col, "History", this::showHistorySheet);
        addMenuRow(col, "Bookmarks", this::showBookmarksSheet);
        addMenuRow(col, "Downloads", this::showDownloadsSheet);
        addMenuRow(col, "Export backup", () -> {
            closeSheet();
            BackupManager.showExportDialog(this);
        });
        addMenuRow(col, "Import backup", () -> {
            closeSheet();
            BackupManager.showImportPicker(this);
        });
        addMenuRow(col, "Find in page", () -> {
            closeSheet();
            openFind();
        });
        if (hasPage) {
            addZoomRow(col, "Zoom", t.zoom,
                    () -> { stepTabZoom(t, -1); showMenuSheet(); },
                    () -> { stepTabZoom(t, 1); showMenuSheet(); },
                    () -> { setTabZoom(t, 100); showMenuSheet(); });
        }
        addMenuRow(col, "Desktop mode: " + onOff(desktopMode), () -> {
            setDesktopMode(!desktopMode);
            showMenuSheet();
        });
        addMenuRow(col, "Night mode: " + onOff(nightMode), () -> {
            setNightMode(!nightMode);
            showMenuSheet();
        });
        addMenuRow(col, "Ad block: " + onOff(adBlock), () -> {
            setAdBlock(!adBlock);
            showMenuSheet();
        });
        if (hasPage) {
            addMenuRow(col, "Copy link", () -> {
                copyLink();
                closeSheet();
            });
            addMenuRow(col, "Share", () -> {
                closeSheet();
                sharePage();
            });
        }
        addMenuRow(col, "Set as default browser", () -> {
            closeSheet();
            requestDefaultBrowser();
        });
        addMenuRow(col, "Clear browsing data", () -> {
            closeSheet();
            showClearDataDialog();
        });
        addMenuRow(col, "Settings", this::showSettingsSheet);
        showSheet("Menu", col);
    }

    private void showSettingsSheet() {
        LinearLayout col = sheetColumn();
        addZoomRow(col, "Default zoom (new tabs)", defaultZoom,
                () -> { stepDefaultZoom(-1); showSettingsSheet(); },
                () -> { stepDefaultZoom(1); showSettingsSheet(); },
                () -> { setDefaultZoom(100); showSettingsSheet(); });
        addMenuRow(col, "Desktop mode: " + onOff(desktopMode), () -> {
            setDesktopMode(!desktopMode);
            showSettingsSheet();
        });
        addMenuRow(col, "Night mode: " + onOff(nightMode), () -> {
            setNightMode(!nightMode);
            showSettingsSheet();
        });
        addMenuRow(col, "Ad block: " + onOff(adBlock), () -> {
            setAdBlock(!adBlock);
            showSettingsSheet();
        });
        addMenuRow(col, "Tab bar: " + onOff(showTabBar), () -> {
            setShowTabBar(!showTabBar);
            showSettingsSheet();
        });
        addMenuRow(col, "Block redirects: " + onOff(redirectBlock), () -> {
            setRedirectBlock(!redirectBlock);
            showSettingsSheet();
        });

        addMenuRow(col, isDefaultBrowser()
                ? "Default browser: SP Browser"
                : "Set as default browser", () -> {
            closeSheet();
            requestDefaultBrowser();
        });
        addMenuRow(col, "Clear browsing data", () -> {
            closeSheet();
            showClearDataDialog();
        });

        TextView about = new TextView(this);
        about.setText("SP Browser — part of SP WEB OS");
        about.setTextSize(13);
        about.setTextColor(mutedColor());
        about.setGravity(Gravity.CENTER);
        about.setPadding(dp(14), dp(20), dp(14), dp(4));
        about.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        col.addView(about);
        showSheet("Settings", col);
    }

    // ================= Tabs sheet =================

    private void showTabsSheet() {
        LinearLayout col = sheetColumn();
        addMenuRow(col, "＋ New tab", () -> {
            closeSheet();
            openNewTab(true);
        });
        for (int i = 0; i < tabs.size(); i++) {
            final int index = i;
            Tab t = tabs.get(i);
            String detail = isNewTab(t) ? "" : t.url;
            if (i == activeIndex) {
                detail = detail.isEmpty() ? "Current tab" : detail + "  ·  current";
            }
            col.addView(listRow(tabLabel(t), detail, "✕",
                    () -> {
                        closeSheet();
                        if (index != activeIndex) {
                            switchTab(index);
                            saveSession();
                        }
                    },
                    () -> {
                        closeTab(index);
                        if (sheetOverlay != null) showTabsSheet();
                    }));
        }
        showSheet("Tabs (" + tabs.size() + ")", col);
    }

    // ================= History =================

    private void recordHistory(String url, String title) {
        if (url == null || url.isEmpty()) return;
        String lower = url.toLowerCase(Locale.ROOT);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return;
        try {
            JSONArray arr = loadArray("history");
            long now = System.currentTimeMillis();
            if (arr.length() > 0) {
                JSONObject last = arr.getJSONObject(arr.length() - 1);
                if (url.equals(last.optString("url"))) {
                    if (title != null && !title.isEmpty()) last.put("title", title);
                    last.put("ts", now);
                    saveArray("history", arr);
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
            saveArray("history", arr);
        } catch (Exception ignored) { }
    }

    private void showHistorySheet() {
        LinearLayout col = sheetColumn();
        JSONArray arr = loadArray("history");
        if (arr.length() == 0) {
            col.addView(emptyText("No history yet"));
        } else {
            addMenuRow(col, "Clear history", () -> {
                saveArray("history", new JSONArray());
                toast("History cleared");
                showHistorySheet();
            });
            for (int i = arr.length() - 1; i >= 0; i--) {
                JSONObject e = arr.optJSONObject(i);
                if (e == null) continue;
                final String url = e.optString("url", "");
                if (url.isEmpty()) continue;
                col.addView(listRow(
                        displayTitle(e.optString("title", ""), url),
                        url + "  ·  " + formatTime(e.optLong("ts", 0)),
                        null,
                        () -> {
                            closeSheet();
                            Tab t = activeTab();
                            if (t != null) navigate(t, url);
                        },
                        null));
            }
        }
        showSheet("History", col);
    }

    // ================= Bookmarks =================

    private boolean isBookmarked(String url) {
        if (url == null || url.isEmpty()) return false;
        JSONArray arr = loadArray("bookmarks");
        for (int i = 0; i < arr.length(); i++) {
            JSONObject e = arr.optJSONObject(i);
            if (e != null && url.equals(e.optString("url"))) return true;
        }
        return false;
    }

    private void toggleBookmark() {
        Tab t = activeTab();
        if (t == null || isNewTab(t)) return;
        JSONArray arr = loadArray("bookmarks");
        for (int i = 0; i < arr.length(); i++) {
            JSONObject e = arr.optJSONObject(i);
            if (e != null && t.url.equals(e.optString("url"))) {
                arr.remove(i);
                saveArray("bookmarks", arr);
                toast("Bookmark removed");
                if (isNewTab(activeTab())) refreshNewTabPage();
                return;
            }
        }
        try {
            JSONObject e = new JSONObject();
            e.put("url", t.url);
            e.put("title", t.title == null ? "" : t.title);
            e.put("ts", System.currentTimeMillis());
            arr.put(e);
            saveArray("bookmarks", arr);
            toast("Bookmark added");
        } catch (Exception ignored) { }
    }

    private void showBookmarksSheet() {
        LinearLayout col = sheetColumn();
        JSONArray arr = loadArray("bookmarks");
        if (arr.length() == 0) {
            col.addView(emptyText("No bookmarks yet"));
        } else {
            for (int i = arr.length() - 1; i >= 0; i--) {
                JSONObject e = arr.optJSONObject(i);
                if (e == null) continue;
                final String url = e.optString("url", "");
                if (url.isEmpty()) continue;
                col.addView(listRow(
                        displayTitle(e.optString("title", ""), url), url, "✕",
                        () -> {
                            closeSheet();
                            Tab t = activeTab();
                            if (t != null) navigate(t, url);
                        },
                        () -> {
                            JSONArray fresh = loadArray("bookmarks");
                            for (int j = 0; j < fresh.length(); j++) {
                                JSONObject be = fresh.optJSONObject(j);
                                if (be != null && url.equals(be.optString("url"))) {
                                    fresh.remove(j);
                                    break;
                                }
                            }
                            saveArray("bookmarks", fresh);
                            toast("Bookmark removed");
                            showBookmarksSheet();
                        }));
            }
        }
        showSheet("Bookmarks", col);
    }

    // ================= Zoom (v6.5.1) =================

    private static int clampZoom(int z) {
        return Math.max(ZOOM_MIN, Math.min(ZOOM_MAX, z));
    }

    /** Desktop mode me page ~980 CSS px chauda layout le, isliye
     *  fit scale screen width ke hisaab se chhota rakho. Phone par
     *  ~360 CSS px screen => ~37% scale => innerWidth ~980. */
    private int desktopFitPercent() {
        float density = getResources().getDisplayMetrics().density;
        float cssWidth = density > 0
                ? getResources().getDisplayMetrics().widthPixels / density
                : 360f;
        int fit = Math.round(cssWidth * 100f / DESKTOP_LAYOUT_WIDTH);
        return Math.max(25, Math.min(60, fit));
    }

    /** Tab par lagne wala asal page scale (percent).
     *  setInitialScale density ko nahi ginata, isliye CSS-percent
     *  ko density se guna karna padta hai — warna 100% zoom par
     *  bhi page aadha (tablet jaisa) dikhega. Mobile me tab ka
     *  zoom, desktop me fit-scale x zoom, dono density ke saath. */
    private int effectiveScalePercent(Tab t) {
        int z = clampZoom(t.zoom);
        float density = getResources().getDisplayMetrics().density;
        if (density <= 0) density = 1f;
        // Mobile + 100% = purana default vyavhaar (overview fit)
        // bilkul waisa hi rahe, isliye initial scale 0 (default).
        if (!desktopMode && z == 100) return 0;
        float cssPercent = desktopMode
                ? desktopFitPercent() * z / 100f : z;
        return Math.max(10, Math.min(600,
                Math.round(cssPercent * density)));
    }

    /** Agle load ke liye initial scale pakka karo. */
    private void applyTabScale(Tab t) {
        try { t.web.setInitialScale(effectiveScalePercent(t)); }
        catch (Exception ignored) { }
    }

    /** Chalte page par zoom badlo (zoomBy) + agle load ka scale. */
    private void setTabZoom(Tab t, int percent) {
        int target = clampZoom(percent);
        if (target == t.zoom) return;
        float factor = (float) target / (float) t.zoom;
        t.zoom = target;
        // zoomBy se onScaleChanged bhi chalega; use pinch samajh
        // kar dobara na ginne ke liye capture thodi der roko.
        t.zoomCaptureAfter = System.currentTimeMillis() + 800;
        try { t.web.zoomBy(factor); } catch (Exception ignored) { }
        applyTabScale(t);
        saveSession();
    }

    private void stepTabZoom(Tab t, int dir) {
        setTabZoom(t, nextZoomStep(t.zoom, dir));
    }

    private void setDefaultZoom(int percent) {
        defaultZoom = clampZoom(percent);
        prefs.edit().putInt("defaultZoom", defaultZoom).apply();
        toast("Default zoom " + defaultZoom + "% (new tabs)");
    }

    private void stepDefaultZoom(int dir) {
        setDefaultZoom(nextZoomStep(defaultZoom, dir));
    }

    private static int nextZoomStep(int current, int dir) {
        if (dir > 0) {
            for (int step : ZOOM_STEPS) if (step > current) return step;
            return ZOOM_MAX;
        }
        for (int i = ZOOM_STEPS.length - 1; i >= 0; i--) {
            if (ZOOM_STEPS[i] < current) return ZOOM_STEPS[i];
        }
        return ZOOM_MIN;
    }

    /** Zoom wali patti: label + maujooda %, phir - / + / Reset. */
    private void addZoomRow(LinearLayout col, String label, int percent,
                            Runnable onMinus, Runnable onPlus,
                            Runnable onReset) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(8), dp(8), dp(8));
        row.setBackground(rounded(buttonColor(), 10));

        TextView text = new TextView(this);
        text.setText(label + ": " + percent + "%");
        text.setTextSize(15);
        text.setTextColor(textColor());
        row.addView(text, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        row.addView(zoomButton("−", "Zoom out", onMinus));
        row.addView(zoomButton("+", "Zoom in", onPlus));
        Button reset = zoomButton("Reset", "Reset zoom", onReset);
        reset.setTextSize(13);
        row.addView(reset);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(6);
        col.addView(row, lp);
    }

    private Button zoomButton(String label, String description,
                              Runnable action) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(16);
        b.setMinWidth(0);
        b.setMinHeight(0);
        b.setPadding(dp(14), dp(6), dp(14), dp(6));
        b.setTextColor(textColor());
        b.setBackground(rounded(fieldColor(), 8));
        b.setContentDescription(description);
        b.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(6);
        b.setLayoutParams(lp);
        return b;
    }

    /** Desktop signals: kuch site UA ke saath-saath ye bhi padhti
     *  hain aur mobile samajh kar landing page dikha deti hain.
     *  Sirf desktop mode me, har koshish alag try me — koi signal
     *  na badle to bhi page tootta nahi. */
    private void injectDesktopSignals(WebView view) {
        try {
            view.evaluateJavascript(
                    "(function(){try{"
                    + "var def=function(o,k,v){try{Object.defineProperty(o,k,"
                    + "{get:function(){return v;},configurable:true});}catch(e){}};"
                    + "def(navigator,'platform','Linux x86_64');"
                    + "def(navigator,'maxTouchPoints',0);"
                    + "try{delete window.ontouchstart;}catch(e){}"
                    + "var brands=[{brand:'Chromium',version:'131'},"
                    + "{brand:'Google Chrome',version:'131'},"
                    + "{brand:'Not_A Brand',version:'24'}];"
                    + "var uaData={brands:brands,mobile:false,"
                    + "platform:'Linux',"
                    + "getHighEntropyValues:function(hints){"
                    + "return Promise.resolve({architecture:'x86',"
                    + "bitness:'64',brands:brands,fullVersionList:brands,"
                    + "mobile:false,model:'',platform:'Linux',"
                    + "platformVersion:'6.8.0',uaFullVersion:'131.0.0.0',"
                    + "wow64:false});},"
                    + "toJSON:function(){return{brands:brands,mobile:false,"
                    + "platform:'Linux'};}};"
                    + "def(navigator,'userAgentData',uaData);"
                    + "}catch(e){}})();", null);
        } catch (Exception ignored) { }
    }

    /** Lambi neend ke baad page ko jagao: live site (chat jaisi)
     *  ka connection stale ho jata hai aur naya content refresh
     *  par hi dikhta hai. Ye events site ko reconnect ka mauka
     *  dete hain — page refresh NAHI hota, typed text bacha rehta
     *  hai. */
    private void wakePage(WebView view) {
        if (view == null) return;
        try {
            view.evaluateJavascript(
                    "(function(){try{"
                    + "document.dispatchEvent(new Event('visibilitychange'));"
                    + "window.dispatchEvent(new Event('focus'));"
                    + "window.dispatchEvent(new Event('online'));"
                    + "window.dispatchEvent(new Event('pageshow'));"
                    + "}catch(e){}})();", null);
        } catch (Exception ignored) { }
    }

    // ================= Toggles =================

    private void setDesktopMode(boolean on) {
        desktopMode = on;
        prefs.edit().putBoolean("desktop", on).apply();
        Tab active = activeTab();
        for (Tab t : tabs) {
            t.web.getSettings().setUserAgentString(
                    on ? DESKTOP_UA : defaultUa);
            // Wide viewport + overview: desktop layout width fit
            // ho; mobile par bhi yahi purana vyavhaar tha.
            t.web.getSettings().setUseWideViewPort(true);
            t.web.getSettings().setLoadWithOverviewMode(true);
            applyTabScale(t);
            if (t != active && !isNewTab(t) && t.pendingUrl == null) {
                // Peeche wala tab abhi reload nahi — switch par
                // naye mode me reload hoga (switchTab dekho).
                t.desktopDirty = true;
            }
        }
        if (active != null && !isNewTab(active)) {
            active.desktopDirty = false;
            active.web.reload();
        }
        toast("Desktop mode " + onOff(on));
    }

    private void setNightMode(boolean on) {
        nightMode = on;
        prefs.edit().putBoolean("night", on).apply();
        for (Tab t : tabs) {
            applyNightToSettings(t.web.getSettings());
            t.web.setBackgroundColor(pageColor());
            if (Build.VERSION.SDK_INT < 29 && !isNewTab(t)) {
                applyNightCss(t.web, on);
            }
        }
        applyChromeTheme();
        toast("Night mode " + onOff(on));
    }

    private void setAdBlock(boolean on) {
        adBlock = on;
        prefs.edit().putBoolean("adblock", on).apply();
        Tab t = activeTab();
        if (t != null && !isNewTab(t)) t.web.reload();
        toast("Ad block " + onOff(on));
    }

    private void setShowTabBar(boolean on) {
        showTabBar = on;
        prefs.edit().putBoolean("showTabBar", on).apply();
        if (tabScroll != null) {
            tabScroll.setVisibility(on ? View.VISIBLE : View.GONE);
        }
        toast("Tab bar " + onOff(on));
    }

    private void setRedirectBlock(boolean on) {
        redirectBlock = on;
        prefs.edit().putBoolean("redirectBlock", on).apply();
        toast("Block redirects " + onOff(on));
    }

    /** Android 10+ par WebView ka apna force-dark; purane par CSS
     *  filter wala rasta (page finish par lagta hai). */
    private void applyNightToSettings(WebSettings s) {
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                s.setAlgorithmicDarkeningAllowed(nightMode);
            }
            if (Build.VERSION.SDK_INT >= 29) {
                s.setForceDark(nightMode
                        ? WebSettings.FORCE_DARK_ON
                        : WebSettings.FORCE_DARK_OFF);
            }
        } catch (Exception ignored) { }
    }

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

    private void copyLink() {
        Tab t = activeTab();
        if (t == null || isNewTab(t)) return;
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("link", t.url));
            toast("Link copied");
        }
    }

    private void sharePage() {
        Tab t = activeTab();
        if (t == null || isNewTab(t)) return;
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        if (t.title != null && !t.title.isEmpty()) {
            send.putExtra(Intent.EXTRA_SUBJECT, t.title);
        }
        send.putExtra(Intent.EXTRA_TEXT, t.url);
        try {
            startActivity(Intent.createChooser(send, "Share link"));
        } catch (Exception e) {
            toast("No app found to share with");
        }
    }

    // ================= Downloads =================

    private void showDownloadsSheet() {
        refreshDownloadStatuses();
        LinearLayout col = sheetColumn();
        JSONArray arr = loadArray("downloads");
        if (arr.length() == 0) {
            col.addView(emptyText("No downloads yet"));
        } else {
            addMenuRow(col, "Clear list", () -> {
                saveArray("downloads", new JSONArray());
                toast("Download list cleared");
                showDownloadsSheet();
            });
            for (int i = arr.length() - 1; i >= 0; i--) {
                JSONObject e = arr.optJSONObject(i);
                if (e == null) continue;
                final long dmId = e.optLong("dmId", -1);
                final String name = e.optString("name", "download");
                final String mime = e.optString("mime", "");
                final String location = e.optString("location", "Downloads");
                String detail = e.optString("status", "")
                        + "  ·  " + formatTime(e.optLong("ts", 0));
                col.addView(listRow(name, detail, null,
                        () -> openDownload(dmId, name, mime, location), null));
            }
        }
        showSheet("Downloads", col);
    }

    private void openDownload(long dmId, String name, String mime,
                              String location) {
        if (dmId > 0) {
            try {
                DownloadManager dm = (DownloadManager)
                        getSystemService(DOWNLOAD_SERVICE);
                Uri uri = dm == null ? null : dm.getUriForDownloadedFile(dmId);
                if (uri != null) {
                    String type = mime;
                    if (type == null || type.isEmpty()) {
                        type = dm.getMimeTypeForDownloadedFile(dmId);
                    }
                    Intent view = new Intent(Intent.ACTION_VIEW);
                    view.setDataAndType(uri,
                            type == null || type.isEmpty() ? "*/*" : type);
                    view.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(view);
                    return;
                }
            } catch (Exception ignored) { }
            toast("File not found — it may have been moved or deleted");
        } else {
            toast(name + " is in " + location);
        }
    }

    private void recordDownload(String name, String url, String status,
                                long dmId, String mime, String location) {
        try {
            JSONArray arr = loadArray("downloads");
            JSONObject e = new JSONObject();
            e.put("name", name);
            e.put("url", url == null ? "" : url);
            e.put("status", status);
            e.put("dmId", dmId);
            e.put("mime", mime == null ? "" : mime);
            e.put("location", location == null ? "Downloads" : location);
            e.put("ts", System.currentTimeMillis());
            arr.put(e);
            while (arr.length() > DOWNLOADS_CAP) arr.remove(0);
            saveArray("downloads", arr);
        } catch (Exception ignored) { }
    }

    /** DownloadManager wali entries ki haalat taza karo. */
    private void refreshDownloadStatuses() {
        try {
            JSONArray arr = loadArray("downloads");
            DownloadManager dm = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
            if (dm == null) return;
            boolean changed = false;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject e = arr.optJSONObject(i);
                if (e == null) continue;
                long dmId = e.optLong("dmId", -1);
                if (dmId <= 0 || !"Downloading".equals(e.optString("status"))) {
                    continue;
                }
                Cursor cursor = null;
                try {
                    cursor = dm.query(new DownloadManager.Query()
                            .setFilterById(dmId));
                    if (cursor != null && cursor.moveToFirst()) {
                        int status = cursor.getInt(cursor.getColumnIndexOrThrow(
                                DownloadManager.COLUMN_STATUS));
                        String next = null;
                        if (status == DownloadManager.STATUS_SUCCESSFUL) {
                            next = "Saved to Downloads";
                        } else if (status == DownloadManager.STATUS_FAILED) {
                            next = "Failed";
                        }
                        if (next != null) {
                            e.put("status", next);
                            changed = true;
                        }
                    } else {
                        e.put("status", "Failed");
                        changed = true;
                    }
                } catch (Exception ignored) {
                } finally {
                    if (cursor != null) cursor.close();
                }
            }
            if (changed) saveArray("downloads", arr);
        } catch (Exception ignored) { }
    }

    /** Download shuru karo: http/https = DownloadManager (cookie/UA/
     *  referer ke saath, public Downloads folder), blob: = page se
     *  padhkar bridge se save, data: = seedha decode. */
    private void startDownload(Tab source, String url, String userAgent,
                               String contentDisposition, String mimeType) {
        if (url == null || url.isEmpty()) {
            toast("Download link is empty");
            return;
        }
        String lower = url.toLowerCase(Locale.ROOT);
        String fileName = safeFileName(
                URLUtil.guessFileName(url, contentDisposition, mimeType), mimeType);
        try {
            if (lower.startsWith("http://") || lower.startsWith("https://")) {
                if (Build.VERSION.SDK_INT < 29 && !storageGranted()) {
                    pendingStorageAction = () -> enqueueHttpDownload(
                            source, url, userAgent, fileName, mimeType);
                    requestPermissions(new String[]{
                            Manifest.permission.WRITE_EXTERNAL_STORAGE},
                            REQ_STORAGE);
                    return;
                }
                enqueueHttpDownload(source, url, userAgent, fileName, mimeType);
            } else if (lower.startsWith("blob:")) {
                downloadBlob(source, url, fileName, mimeType);
            } else if (lower.startsWith("data:")) {
                downloadDataUrl(url, fileName, mimeType);
            } else {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                } catch (Exception e) {
                    toast("This type of download is not supported here");
                }
            }
        } catch (Exception e) {
            toast("Download failed: " + e.getMessage());
        }
    }

    private void enqueueHttpDownload(Tab source, String url, String userAgent,
                                     String fileName, String mimeType) {
        try {
            DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url));
            if (mimeType != null && !mimeType.isEmpty()) req.setMimeType(mimeType);
            if (userAgent != null) req.addRequestHeader("User-Agent", userAgent);
            String cookie = CookieManager.getInstance().getCookie(url);
            if (cookie != null) req.addRequestHeader("Cookie", cookie);
            String referer = source == null ? null : source.url;
            if (referer != null && referer.startsWith("http")) {
                req.addRequestHeader("Referer", referer);
            }
            req.setTitle(fileName);
            req.setDescription("SP Browser download");
            req.setNotificationVisibility(
                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            req.setDestinationInExternalPublicDir(
                    Environment.DIRECTORY_DOWNLOADS, fileName);
            req.setAllowedOverMetered(true);
            req.setAllowedOverRoaming(true);
            DownloadManager dm = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
            if (dm == null) throw new Exception("DownloadManager not available");
            long id = dm.enqueue(req);
            recordDownload(fileName, url, "Downloading", id, mimeType, "Downloads");
            toast("Download started: " + fileName);
            maybeRequestNotifyPermission();
        } catch (Exception e) {
            toast("Download failed: " + e.getMessage());
            recordDownload(fileName, url, "Failed", -1, mimeType, "Downloads");
        }
    }

    private void maybeRequestNotifyPermission() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED
                && !prefs.getBoolean("notifyAsked", false)) {
            prefs.edit().putBoolean("notifyAsked", true).apply();
            requestPermissions(new String[]{
                    Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIFY_PERM);
        }
    }

    /** blob: URL sirf page ke andar zinda hota hai — page se hi
     *  fetch karke base64 me bridge ko bhejo, wahan file banti hai. */
    private void downloadBlob(Tab source, String url, String fileName,
                              String mimeType) {
        toast("Preparing download: " + fileName);
        WebView view = source != null ? source.web : activeTab().web;
        String js = "(function(){try{"
                + "if(window.__spSaveBlob){window.__spSaveBlob("
                + JSONObject.quote(url) + "," + JSONObject.quote(fileName) + ","
                + JSONObject.quote(mimeType == null ? "" : mimeType) + ");return;}"
                + "fetch(" + JSONObject.quote(url) + ").then(function(r){"
                + "if(!r.ok)throw new Error('HTTP '+r.status);return r.blob();})"
                + ".then(function(b){window.__spBlobToBridge&&window.__spBlobToBridge(b,"
                + JSONObject.quote(fileName) + ");})"
                + ".catch(function(e){SpBrowserDl.toast('Download failed: '+e);});"
                + "}catch(e){SpBrowserDl.toast('Download failed: '+e);}})();";
        view.evaluateJavascript(js, null);
    }

    /** Download shim: kuch sites attachment ko fetch karke blob
     *  banate hain, phir <a download> click karke blob URL turant
     *  revoke kar dete hain, ya showSaveFilePicker mangte hain jo
     *  WebView me hota hi nahi. Shim blob yaad rakhta hai, blob/data
     *  download click ko bridge se save karta hai, showSaveFilePicker
     *  ka fallback deta hai, aur window.open(blob:/data:) ko download
     *  bana deta hai. Guard flag se ek page par ek hi baar lagta hai. */
    private void injectDownloadShim(WebView view) {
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
            + "if(b.size>33554432){SpBrowserDl.toast('File is too large (over 32 MB) — use the direct link');return;}"
            + "var fr=new FileReader();"
            + "fr.onload=function(){var s=String(fr.result);var i=s.indexOf(',');"
            + "SpBrowserDl.saveDownload(name||'download',b.type||'',i>=0?s.substring(i+1):'');};"
            + "fr.onerror=function(){SpBrowserDl.toast('Download failed: file could not be read');};"
            + "fr.readAsDataURL(b);}catch(e){SpBrowserDl.toast('Download failed: '+e);}};"
            + "window.__spSaveBlob=function(u,name,mime){"
            + "var b=reg[u];if(b){window.__spBlobToBridge(b,name);return;}"
            + "fetch(u).then(function(r){if(!r.ok)throw new Error('HTTP '+r.status);return r.blob();})"
            + ".then(function(b2){window.__spBlobToBridge(b2,name);})"
            + ".catch(function(e){SpBrowserDl.toast('Download failed: '+e);});};"
            + "document.addEventListener('click',function(ev){try{"
            + "var a=ev.target&&ev.target.closest?ev.target.closest('a[download]'):null;"
            + "if(!a)return;var href=a.href||'';"
            + "if(href.indexOf('blob:')===0){ev.preventDefault();ev.stopPropagation();"
            + "window.__spSaveBlob(href,a.getAttribute('download')||'download','');}"
            + "else if(href.indexOf('data:')===0){ev.preventDefault();ev.stopPropagation();"
            + "fetch(href).then(function(r){return r.blob();})"
            + ".then(function(b){window.__spBlobToBridge(b,a.getAttribute('download')||'download');})"
            + ".catch(function(e){SpBrowserDl.toast('Download failed: '+e);});}"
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
            + "SpBrowserDl.toast('Download failed: '+e);}"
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

    private void downloadDataUrl(String url, String fileName, String mimeType) {
        try {
            int comma = url.indexOf(',');
            if (comma < 0) throw new Exception("Bad data link");
            String meta = url.substring(5, comma).toLowerCase(Locale.ROOT);
            String data = url.substring(comma + 1);
            String mime = mimeType;
            if (mime == null || mime.isEmpty()) {
                mime = meta.split(";")[0];
                if (mime.isEmpty()) mime = "application/octet-stream";
            }
            byte[] bytes;
            if (meta.contains(";base64")) {
                bytes = Base64.decode(data, Base64.DEFAULT);
            } else {
                bytes = URLDecoder.decode(data, "UTF-8")
                        .getBytes(StandardCharsets.UTF_8);
            }
            saveBytes(fileName, mime, bytes);
        } catch (Exception e) {
            toast("Download failed: " + e.getMessage());
            recordDownload(fileName, "", "Failed", -1, mimeType, "Downloads");
        }
    }

    /** Bytes hamesha public Downloads me save karo
     *  (API 29+ MediaStore, purane par public folder). */
    private void saveBytes(String fileName, String mimeType, byte[] bytes) {
        if (Build.VERSION.SDK_INT < 29 && !storageGranted()) {
            pendingStorageAction = () -> saveBytes(fileName, mimeType, bytes);
            requestPermissions(new String[]{
                    Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_STORAGE);
            return;
        }
        String name = safeFileName(fileName, mimeType);
        String mime = (mimeType == null || mimeType.isEmpty())
                ? "application/octet-stream" : mimeType;
        try {
            saveBytesToDownloads(name, mime, bytes);
            recordDownload(name, "", "Saved", -1, mime, "Downloads");
            toast("Saved: " + name + " (Downloads folder)");
        } catch (Exception e) {
            recordDownload(name, "", "Failed", -1, mime, "Downloads");
            toast("Download could not be saved: " + e.getMessage());
        }
    }

    private void saveBytesToDownloads(String name, String mime, byte[] bytes)
            throws Exception {
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Downloads.DISPLAY_NAME, name);
            cv.put(MediaStore.Downloads.MIME_TYPE, mime);
            cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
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
                        ? name.substring(0, dot) + " (" + n + ")" + name.substring(dot)
                        : name + " (" + n + ")";
                out = new File(dir, alt);
                n++;
            }
            try (OutputStream os = new FileOutputStream(out)) {
                os.write(bytes);
            }
        }
    }

    private static String safeFileName(String name, String mimeType) {
        String n = name == null ? "" : name.trim();
        n = n.replaceAll("[\\\\/:*?\"<>|]", "_");
        if (n.isEmpty() || n.equals(".") || n.equals("..")) n = "download";
        if (!n.contains(".") && mimeType != null) {
            String ext = MimeTypeMap.getSingleton()
                    .getExtensionFromMimeType(mimeType);
            if (ext != null && !ext.isEmpty()) n = n + "." + ext;
        }
        if (n.length() > 120) n = n.substring(0, 120);
        return n;
    }

    /** Page ko milne wala ekmatra tang bridge: blob download save
     *  aur toast. Iske alawa page ko koi power nahi. */
    public class SpBrowserDlBridge {

        @JavascriptInterface
        public void saveDownload(String fileName, String mimeType, String base64) {
            if (base64 != null && base64.length() > 45000000) {
                runOnUiThread(() -> toast(
                        "File is too large (over 32 MB) — use the direct link"));
                return;
            }
            try {
                byte[] bytes = Base64.decode(
                        base64 == null ? "" : base64, Base64.DEFAULT);
                runOnUiThread(() -> saveBytes(fileName, mimeType, bytes));
            } catch (Exception e) {
                runOnUiThread(() -> toast("Download failed: " + e.getMessage()));
            }
        }

        @JavascriptInterface
        public void toast(String text) {
            runOnUiThread(() -> BrowserActivity.this.toast(text));
        }
    }

    // ================= Default browser =================

    private boolean isDefaultBrowser() {
        try {
            Intent probe = new Intent(Intent.ACTION_VIEW,
                    Uri.parse("https://example.com"));
            probe.addCategory(Intent.CATEGORY_BROWSABLE);
            ResolveInfo info = getPackageManager().resolveActivity(
                    probe, PackageManager.MATCH_DEFAULT_ONLY);
            return info != null && info.activityInfo != null
                    && getPackageName().equals(info.activityInfo.packageName);
        } catch (Exception e) {
            return false;
        }
    }

    private void requestDefaultBrowser() {
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                RoleManager rm = getSystemService(RoleManager.class);
                if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_BROWSER)) {
                    if (rm.isRoleHeld(RoleManager.ROLE_BROWSER)) {
                        toast("SP Browser is already the default browser");
                        return;
                    }
                    startActivityForResult(
                            rm.createRequestRoleIntent(RoleManager.ROLE_BROWSER),
                            REQ_ROLE);
                    return;
                }
            } catch (Exception ignored) { }
        }
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS));
        } catch (Exception e) {
            try {
                startActivity(new Intent(Settings.ACTION_HOME_SETTINGS));
            } catch (Exception e2) {
                toast("Could not open default apps settings");
            }
        }
    }

    // ================= Clear browsing data =================

    private void showClearDataDialog() {
        String[] items = {
                "Clear history",
                "Clear cookies and cache",
                "Clear bookmarks",
                "Clear download list",
                "Clear everything"
        };
        new AlertDialog.Builder(this)
                .setTitle("Clear browsing data")
                .setItems(items, (dialog, which) -> {
                    switch (which) {
                        case 0:
                            saveArray("history", new JSONArray());
                            toast("History cleared");
                            break;
                        case 1:
                            clearCookiesAndCache();
                            toast("Cookies and cache cleared");
                            break;
                        case 2:
                            saveArray("bookmarks", new JSONArray());
                            Tab t = activeTab();
                            if (t != null && isNewTab(t)) refreshNewTabPage();
                            toast("Bookmarks cleared");
                            break;
                        case 3:
                            saveArray("downloads", new JSONArray());
                            toast("Download list cleared");
                            break;
                        case 4:
                            saveArray("history", new JSONArray());
                            saveArray("bookmarks", new JSONArray());
                            saveArray("downloads", new JSONArray());
                            clearCookiesAndCache();
                            Tab active = activeTab();
                            if (active != null && isNewTab(active)) {
                                refreshNewTabPage();
                            }
                            toast("Browsing data cleared");
                            break;
                        default:
                            break;
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void clearCookiesAndCache() {
        try {
            CookieManager cm = CookieManager.getInstance();
            cm.removeAllCookies(null);
            cm.flush();
        } catch (Exception ignored) { }
        try { WebStorage.getInstance().deleteAllData(); } catch (Exception ignored) { }
        for (Tab t : tabs) {
            try { t.web.clearCache(true); } catch (Exception ignored) { }
        }
    }

    // ================= File upload =================

    /** <input type="file">: seedha ACTION_OPEN_DOCUMENT, multiple
     *  chalu, accept types saaf karke. Callback hamesha ek hi baar,
     *  cancel par null. */
    private boolean handleFileChooser(ValueCallback<Uri[]> callback,
                                      WebChromeClient.FileChooserParams params) {
        if (filePathCallback != null) filePathCallback.onReceiveValue(null);
        filePathCallback = callback;
        boolean multiple = params.getMode()
                == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE;
        try {
            if (params.isCaptureEnabled()) {
                startActivityForResult(params.createIntent(), REQ_FILE_CHOOSER);
                return true;
            }
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, multiple);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            List<String> mimes = new ArrayList<>();
            String[] accept = params.getAcceptTypes();
            if (accept != null) {
                for (String a : accept) {
                    if (a == null) continue;
                    for (String part : a.split(",")) {
                        String type = part.trim().toLowerCase(Locale.ROOT);
                        if (type.isEmpty()) continue;
                        if (type.startsWith(".")) {
                            String m = MimeTypeMap.getSingleton()
                                    .getMimeTypeFromExtension(type.substring(1));
                            if (m != null) type = m;
                            else continue;
                        }
                        if (type.contains("/") && !mimes.contains(type)) {
                            mimes.add(type);
                        }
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
            toast("File picker could not open: " + e.getMessage());
        }
        return true;
    }

    // ================= Permission / activity results =================

    private boolean allGranted(List<String> perms) {
        for (String p : perms) {
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) {
                return false;
            }
        }
        return true;
    }

    private boolean storageGranted() {
        return checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_WEB_PERMS && pendingWebRequest != null) {
            PermissionRequest req = pendingWebRequest;
            pendingWebRequest = null;
            List<String> granted = new ArrayList<>();
            for (String res : req.getResources()) {
                String need = null;
                if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(res)) {
                    need = Manifest.permission.CAMERA;
                } else if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(res)) {
                    need = Manifest.permission.RECORD_AUDIO;
                }
                if (need == null
                        || checkSelfPermission(need)
                            == PackageManager.PERMISSION_GRANTED) {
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
        } else if (requestCode == REQ_STORAGE) {
            Runnable action = pendingStorageAction;
            pendingStorageAction = null;
            if (storageGranted() && action != null) {
                action.run();
            } else {
                toast("Storage permission is needed for downloads on this Android version");
            }
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (BackupManager.handleResult(this, requestCode, resultCode, data,
                () -> {
                    suppressSessionSave = true;
                    recreate();
                })) {
            return;
        }
        if (requestCode == REQ_FILE_CHOOSER) {
            ValueCallback<Uri[]> cb = filePathCallback;
            filePathCallback = null;
            if (cb != null) {
                Uri[] results = null;
                if (resultCode == RESULT_OK && data != null) {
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
        } else if (requestCode == REQ_ROLE) {
            toast(isDefaultBrowser()
                    ? "SP Browser is now the default browser"
                    : "SP Browser is not the default browser yet");
        }
    }

    // ================= Lifecycle =================

    @Override
    protected void onPause() {
        super.onPause();
        backgroundAt = System.currentTimeMillis();
        saveSession();
        try { CookieManager.getInstance().flush(); } catch (Exception ignored) { }
        Tab t = activeTab();
        if (t != null) {
            try { t.web.onPause(); } catch (Exception ignored) { }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        Tab t = activeTab();
        if (t != null) {
            try { t.web.onResume(); } catch (Exception ignored) { }
            if (isNewTab(t)) {
                refreshNewTabPage();
            } else if (backgroundAt > 0
                    && System.currentTimeMillis() - backgroundAt
                            > WAKE_AFTER_MS) {
                // v6.5.1 wake-up: lambi neend ke baad live page
                // ko jagao, taaki naya content bina refresh dikhe.
                wakePage(t.web);
            }
        }
        backgroundAt = 0;
        updateChrome();
    }

    @Override
    protected void onDestroy() {
        saveSession();
        for (Tab t : tabs) {
            try {
                if (t.web.getParent() != null) {
                    ((ViewGroup) t.web.getParent()).removeView(t.web);
                }
                t.web.destroy();
            } catch (Exception ignored) { }
        }
        tabs.clear();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (sheetOverlay != null) {
            closeSheet();
        } else if (customView != null) {
            exitFullscreen();
        } else if (findBar != null && findBar.getVisibility() == View.VISIBLE) {
            closeFind();
        } else if (addressBox != null && addressBox.hasFocus()) {
            addressBox.clearFocus();
            hideKeyboard(addressBox);
            updateAddressText();
        } else {
            Tab t = activeTab();
            if (t != null && t.web.canGoBack()) {
                markExpectedHistoryNav(t, -1);
                t.web.goBack();
            } else {
                super.onBackPressed();
            }
        }
    }

    // ================= Chhote sahayak =================

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    private void showKeyboard(View view) {
        view.post(() -> {
            try {
                InputMethodManager imm = (InputMethodManager)
                        getSystemService(INPUT_METHOD_SERVICE);
                if (imm != null) {
                    imm.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT);
                }
            } catch (Exception ignored) { }
        });
    }

    private void hideKeyboard(View view) {
        try {
            InputMethodManager imm = (InputMethodManager)
                    getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.hideSoftInputFromWindow(view.getWindowToken(), 0);
            }
        } catch (Exception ignored) { }
    }

    private String hostOf(String url) {
        try {
            String host = Uri.parse(url).getHost();
            return host == null ? "" : host;
        } catch (Exception e) {
            return "";
        }
    }

    private String displayTitle(String title, String url) {
        if (title != null && !title.trim().isEmpty()) return title.trim();
        String host = hostOf(url);
        return host.isEmpty() ? url : host;
    }

    private String formatTime(long ts) {
        if (ts <= 0) return "";
        return new SimpleDateFormat("d MMM yyyy, h:mm a", Locale.ENGLISH)
                .format(new Date(ts));
    }

    private JSONArray loadArray(String key) {
        try {
            String s = prefs.getString(key, "[]");
            return new JSONArray(s == null ? "[]" : s);
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    private void saveArray(String key, JSONArray arr) {
        try {
            prefs.edit().putString(key, arr.toString()).apply();
        } catch (Exception ignored) { }
    }

    // ================= Redirect block =================

    /** User/app ki shuru ki navigation yaad rakho taaki redirect
     *  block use na roke (address bar, history, bookmark, back/
     *  forward, retry, session restore, intent fallback). */
    private void markExpectedNav(Tab t, String url) {
        if (t == null || url == null) return;
        t.expectedNavUrl = url;
        t.expectedNavUntil = System.currentTimeMillis() + 15000;
    }

    private void markExpectedHistoryNav(Tab t, int delta) {
        try {
            android.webkit.WebBackForwardList list =
                    t.web.copyBackForwardList();
            int idx = list.getCurrentIndex() + delta;
            if (idx >= 0 && idx < list.getSize()) {
                markExpectedNav(t, list.getItemAtIndex(idx).getUrl());
            }
        } catch (Exception ignored) { }
    }

    private boolean isExpectedNav(Tab t, String url) {
        return t != null && url != null
                && url.equals(t.expectedNavUrl)
                && System.currentTimeMillis() <= t.expectedNavUntil;
    }

    private boolean hasLoadedPage(WebView view) {
        String current = view == null ? null : view.getUrl();
        return current != null && (current.startsWith("http://")
                || current.startsWith("https://"));
    }

    /** Kya ye bina-tap navigation doosri site par le ja raha hai?
     *  Same registrable domain, same family (Google/YouTube jaisi),
     *  aur jaane-pehchane login/payment hosts cross-site nahi maane
     *  jate — login se wapas aana bhi nahi rukta. Pehla page load
     *  (current page khaali/about:blank) kabhi nahi rukta. */
    private boolean isCrossSiteRedirect(WebView view, String targetUrl) {
        String current = view == null ? null : view.getUrl();
        if (current == null || (!current.startsWith("http://")
                && !current.startsWith("https://"))) {
            return false;
        }
        String fromHost = hostOf(current).toLowerCase(Locale.ROOT);
        String toHost = hostOf(targetUrl).toLowerCase(Locale.ROOT);
        if (fromHost.isEmpty() || toHost.isEmpty()) return false;
        if (fromHost.equals(toHost)) return false;
        String fromDomain = registrableDomain(fromHost);
        String toDomain = registrableDomain(toHost);
        if (fromDomain.equals(toDomain)) return false;
        int fromFamily = familyOf(fromDomain);
        if (fromFamily > 0 && fromFamily == familyOf(toDomain)) return false;
        if (isTrustedAuthOrPaymentHost(fromHost)
                || isTrustedAuthOrPaymentHost(toHost)) {
            return false;
        }
        return true;
    }

    /** eTLD+1 ka halka andaaza: aam taur par aakhiri 2 hisse,
     *  co.in / co.uk jaisi do-hisse wali suffix par aakhiri 3. */
    private static String registrableDomain(String host) {
        if (host == null || host.isEmpty()) return "";
        String[] parts = host.split("\\.");
        if (parts.length <= 2) return host;
        // IP address: poora host hi pehchan hai.
        boolean ip = true;
        for (String part : parts) {
            if (part.isEmpty()) { ip = false; break; }
            for (int i = 0; i < part.length(); i++) {
                if (!Character.isDigit(part.charAt(i))) { ip = false; break; }
            }
            if (!ip) break;
        }
        if (ip) return host;
        String tld = parts[parts.length - 1];
        String sld = parts[parts.length - 2];
        if (tld.length() == 2 && isSecondLevelSuffix(sld)) {
            return parts[parts.length - 3] + "." + sld + "." + tld;
        }
        return sld + "." + tld;
    }

    private static boolean isSecondLevelSuffix(String sld) {
        switch (sld) {
            case "co": case "com": case "org": case "net": case "ac":
            case "gov": case "edu": case "mil": case "ind": case "firm":
            case "gen": case "res": case "nic": case "sch": case "nhs":
            case "police": case "mod": case "me": case "ltd": case "plc":
            case "ne": case "or": case "gr": case "go": case "ad": case "ed":
                return true;
            default:
                return false;
        }
    }

    /** Ek hi parivaar ki sites: inke beech redirect aam baat hai. */
    private static int familyOf(String domain) {
        switch (domain) {
            case "google.com": case "google.co.in": case "google.co.uk":
            case "youtube.com": case "googleusercontent.com":
            case "gstatic.com": case "googleapis.com":
                return 1;
            case "microsoft.com": case "live.com":
            case "microsoftonline.com": case "office.com":
            case "outlook.com": case "bing.com": case "windows.net":
                return 2;
            case "apple.com": case "icloud.com":
                return 3;
            case "facebook.com": case "instagram.com": case "meta.com":
            case "fb.com": case "messenger.com":
                return 4;
            case "amazon.in": case "amazon.com": case "amazon.co.uk":
            case "amazon.de": case "amazon.co.jp":
                return 5;
            case "twitter.com": case "x.com":
                return 6;
            default:
                return 0;
        }
    }

    /** Jaane-pehchane login/payment hosts (host ya uska subdomain).
     *  In par jaana aur in se wapas aana redirect block se bahar hai. */
    private static final String[] TRUSTED_AUTH_PAYMENT_HOSTS = {
            "accounts.google.com", "accounts.youtube.com",
            "login.microsoftonline.com", "login.live.com",
            "appleid.apple.com", "okta.com", "auth0.com",
            "onelogin.com", "facebook.com", "github.com",
            "gitlab.com", "bitbucket.org", "linkedin.com",
            "razorpay.com", "paytm.com", "paytmpayments.com",
            "phonepe.com", "cashfree.com", "payu.in", "paypal.com",
            "stripe.com", "ccavenue.com", "billdesk.com"
    };

    private static boolean isTrustedAuthOrPaymentHost(String host) {
        if (host == null || host.isEmpty()) return false;
        for (String trusted : TRUSTED_AUTH_PAYMENT_HOSTS) {
            if (host.equals(trusted) || host.endsWith("." + trusted)) {
                return true;
            }
        }
        return false;
    }

    /** Blocked toast, lekin spam na bane: 3 second me ek hi. */
    private void blockedToast(String message) {
        long now = System.currentTimeMillis();
        if (now - lastBlockedToastAt < 3000) return;
        lastBlockedToastAt = now;
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    // ================= Ad block =================

    /** Mashhoor ad/tracker networks ke hosts (template se liye).
     *  Host barabar ho YA inka subdomain ho, tabhi block. */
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

    /** 1x1 transparent GIF — blocked image requests ke liye valid
     *  jawab, taaki page ka layout/player na atke. */
    private static final byte[] TINY_GIF = new byte[]{
            0x47, 0x49, 0x46, 0x38, 0x39, 0x61, 0x01, 0x00, 0x01, 0x00,
            (byte) 0x80, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
            0x21, (byte) 0xF9, 0x04, 0x01, 0x00, 0x00, 0x00, 0x00, 0x2C,
            0x00, 0x00, 0x00, 0x00, 0x01, 0x00, 0x01, 0x00, 0x00, 0x02,
            0x02, 0x44, 0x01, 0x00, 0x3B
    };

    /** Blocked ad request ka typed khaali jawab: .js ke liye khaali
     *  JS, tasveeron ke liye 1x1 GIF, .css ke liye khaali CSS,
     *  baaki ke liye khaali text. */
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
}
