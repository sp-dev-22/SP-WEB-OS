package com.sp.webos.builder;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.app.RecoverableSecurityException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.UriPermission;
import android.content.pm.PackageInstaller;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.Window;
import android.view.WindowManager;
import android.view.View;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.json.JSONObject;

/**
 * SP WEB OS — single-file HTML ko phone par hi APK banane wala app.
 * Flow: HTML file chuno ya code paste karo -> app ka naam do (optional)
 * -> type + features chuno -> "APK Banao" -> "Install Karo".
 * v5.1 policy: app ke andar kuch save NAHI hota. Har build ki files
 * (HTML, APK, icon) Downloads/SP WEB OS/<AppName>/ me jati hain —
 * Settings ke Auto Save toggles ke hisaab se.
 * Alag naam = alag package id = kai apps ek saath phone par reh sakte hain.
 *
 * v5 UI: neeche 4 tabs — Home (build flow), HTMLs, APKs (dono
 * Downloads-based), Settings (toggles + Help Center). Minimal pink design.
 */
public class MainActivity extends Activity {

    private static final int REQ_PICK_HTML = 42;
    private static final int REQ_WRITE_PERM = 77;
    private static final int REQ_APK_DELETE = 101;
    private static final int REQ_PICK_SAVE_FOLDER = 102;
    private static final String INSTALL_ACTION = "com.sp.webos.INSTALL_RESULT";

    // Minimal pink-accent palette. PINK brand accent dono theme me same
    // rehta hai; baaki rang instance fields hain taaki onCreate me dark-mode
    // ki values bhari ja saken (neeche loadTheme dekho). Default = light.
    private static final int PINK = 0xFFE91E63;
    private static final int PINK_DARK = 0xFFC2185B;
    private static final int RED = 0xFFD32F2F;

    private static final String PREFS_NAME = "sp_web_os_prefs";
    private static final String PREF_DARK_MODE = "dark_mode";
    private static final String PREF_AUTO_SAVE_HTML = "auto_save_html";
    private static final String PREF_AUTO_SAVE_APK = "auto_save_apk";
    private static final String PREF_AUTO_SAVE_ICON = "auto_save_icon";
    // v6.3: user ka chuna auto-save folder (SAF tree Uri); na ho to
    // default Downloads/SP WEB OS.
    private static final String PREF_SAVE_FOLDER_URI = "save_folder_uri";
    // Type (v5.3 se): choice prefs me yaad rehti hai aur har build me
    // assets/config.json bankar generated app me jaati hai.
    private static final String PREF_APP_TYPE = "app_type";

    private boolean darkMode;
    private int DARK_TEXT = 0xFF212121;   // mukhya text
    private int GREY_TEXT = 0xFF616161;   // halka text / meta
    private int FAINT_TEXT = 0xFF9E9E9E;  // hint text
    private int PAGE_BG = 0xFFFAFAFA;     // page background
    private int CARD_BG = 0xFFFFFFFF;     // cards / rows / inputs / tab bar
    private int BORDER = 0xFFE0E0E0;      // borders / divider
    private int PINK_TEXT = PINK_DARK;    // headings + pink text (dark me PINK)

    /** Saved dark-mode preference padhta hai aur agar ON ho to palette ki
     *  dark values bhar deta hai. onCreate me UI banne se pehle call hota hai. */
    private void loadTheme() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        darkMode = prefs.getBoolean(PREF_DARK_MODE, false);
        if (darkMode) {
            DARK_TEXT = 0xFFF5F5F5;
            GREY_TEXT = 0xFFB0B0B0;
            FAINT_TEXT = 0xFF8A8A8A;
            PAGE_BG = 0xFF121212;
            CARD_BG = 0xFF1E1E1E;
            BORDER = 0xFF333333;
            PINK_TEXT = PINK; // gehre bg par C2185B dhundhla padta hai
        }
    }

    /** Status bar ka rang theme se milata hai + window background, taaki
     *  dark mode me kahin safed jhalak na dikhe. Dono theme me status bar
     *  gehra rang (pink / kala) hai, isliye icons safed hi rahenge —
     *  LIGHT_STATUS_BAR flag (kaale icons wala) band rakha jata hai. */
    private void applyWindowTheme() {
        Window w = getWindow();
        w.setStatusBarColor(darkMode ? PAGE_BG : PINK);
        w.setBackgroundDrawable(new ColorDrawable(PAGE_BG));
        View decor = w.getDecorView();
        decor.setSystemUiVisibility(
                decor.getSystemUiVisibility() & ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
    }

    private TextView status;
    private TextView packagePreview;
    private EditText codeBox;
    private EditText nameBox;
    private EditText urlBox;
    private Button[] typeBtns;
    private String appType = "html";
    // Full-screen overlay pages (features list) — Icon Maker wale
    // contentFrame pattern par hi.
    private View overlayPage;
    private Button installBtn;
    private Button shortcutBtn;
    private TextView shortcutNote;
    private ImageView iconPreview;
    private TextView iconStatus;
    private byte[] pickedHtml;
    private String pickedName;
    private File builtApk;
    private String builtLabel;
    private String builtPackage;

    // Activity ka content frame (charon tab isi ke andar rehte hain).
    // Icon Maker page bhi isi frame par overlay hokar khulta hai (v5.3.1).
    private FrameLayout contentFrame;

    // Icon Maker page (v5.3.1): khula ho to page + uska WebView in
    // fields me rehte hain, band ho to dono null.
    private View iconMakerPage;
    private WebView iconMakerWebView;

    // Tabs: Home / HTMLs / APKs / Shortcuts / Settings
    private static final int TAB_HOME = 0;
    private static final int TAB_HTML = 1;
    private static final int TAB_APK = 2;
    private static final int TAB_SHORTCUTS = 3;
    private static final int TAB_SETTINGS = 4;
    private ScrollView[] tabViews;
    private Button[] tabBtns;
    private int currentTab = TAB_HOME;

    // HTMLs tab
    private EditText htmlSearch;
    private TextView htmlHeader;
    private LinearLayout htmlList;

    // APKs tab
    private EditText apkSearch;
    private TextView apkHeader;
    private LinearLayout apkList;

    // Shortcuts tab (v6.4 Login Sync)
    private LinearLayout shortcutList;

    // Settings: chuna hua auto-save folder dikhane wala text
    private TextView saveFolderValue;

    // ---------------------------------------------------------- chhote helpers

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable roundedBg(int fill, int radiusDp, int strokeColor) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radiusDp));
        if (strokeColor != 0) g.setStroke(dp(1), strokeColor);
        return g;
    }

    /** Upar margin ke saath full-width layout params. */
    private LinearLayout.LayoutParams lp(int topMarginDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(topMarginDp);
        return p;
    }

    private void stylePrimary(Button b) {
        b.setBackground(roundedBg(PINK, 10, 0));
        b.setTextColor(0xFFFFFFFF);
        b.setAllCaps(false);
        b.setTextSize(15);
        b.setPadding(dp(12), dp(10), dp(12), dp(10));
    }

    private void styleOutline(Button b) {
        b.setBackground(roundedBg(CARD_BG, 10, PINK));
        b.setTextColor(PINK_TEXT);
        b.setAllCaps(false);
        b.setTextSize(14);
        b.setPadding(dp(12), dp(10), dp(12), dp(10));
    }

    /** List rows ke chhote action buttons. */
    private void styleSmall(Button b) {
        b.setBackground(roundedBg(CARD_BG, 8, BORDER));
        b.setTextColor(DARK_TEXT);
        b.setAllCaps(false);
        b.setTextSize(12);
        b.setMinHeight(0);
        b.setMinWidth(0);
        b.setPadding(dp(10), dp(7), dp(10), dp(7));
    }

    private void styleField(EditText e) {
        e.setBackground(roundedBg(CARD_BG, 10, BORDER));
        e.setPadding(dp(12), dp(10), dp(12), dp(10));
        e.setTextColor(DARK_TEXT);
        e.setHintTextColor(FAINT_TEXT);
        e.setTextSize(14);
    }

    private TextView heading(String text, float sizeSp) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(sizeSp);
        t.setTextColor(PINK_TEXT);
        t.setTypeface(null, Typeface.BOLD);
        return t;
    }

    private TextView bodyText(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(13);
        t.setTextColor(GREY_TEXT);
        t.setLineSpacing(0, 1.25f);
        return t;
    }

    private static String fmtSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0);
        return String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0));
    }

    private static String fmtDate(long ms) {
        return new SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.ENGLISH).format(new Date(ms));
    }

    // ---------------------------------------------------------- onCreate / tabs

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        loadTheme();
        applyWindowTheme();
        // v6.2: libraries/scripts hamesha ke liye hat gaye — unki
        // purani saved pasand bhi saaf kar do.
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                .remove("lib_three").remove("lib_chart").remove("lib_katex")
                .remove("auto_save_scripts").remove("sel_scripts")
                .remove("manual_js").remove("manual_css").apply();

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(PAGE_BG);

        FrameLayout content = new FrameLayout(this);
        contentFrame = content;
        root.addView(content, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        ScrollView homeScroll = new ScrollView(this);
        homeScroll.addView(buildHomeTab());
        content.addView(homeScroll);

        ScrollView htmlScroll = new ScrollView(this);
        htmlScroll.addView(buildHtmlTab());
        content.addView(htmlScroll);

        ScrollView apkScroll = new ScrollView(this);
        apkScroll.addView(buildApkTab());
        content.addView(apkScroll);

        ScrollView shortcutScroll = new ScrollView(this);
        shortcutScroll.addView(buildShortcutsTab());
        content.addView(shortcutScroll);

        ScrollView settingsScroll = new ScrollView(this);
        settingsScroll.addView(buildSettingsTab());
        content.addView(settingsScroll);

        tabViews = new ScrollView[]{homeScroll, htmlScroll, apkScroll,
                shortcutScroll, settingsScroll};

        // Tab bar ke upar patli si border line
        View divider = new View(this);
        divider.setBackgroundColor(BORDER);
        root.addView(divider, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(1)));

        LinearLayout tabBar = new LinearLayout(this);
        tabBar.setOrientation(LinearLayout.HORIZONTAL);
        tabBar.setBackgroundColor(CARD_BG);
        tabBar.setPadding(dp(6), dp(6), dp(6), dp(6));
        root.addView(tabBar);

        String[] labels = {"🏠 Home", "📄 HTMLs", "📦 APKs", "🔗 Shortcuts", "⚙️ Settings"};
        tabBtns = new Button[labels.length];
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            Button b = new Button(this);
            b.setText(labels[i]);
            b.setAllCaps(false);
            b.setTextSize(11);
            b.setMinHeight(0);
            b.setMinWidth(0);
            b.setPadding(dp(4), dp(9), dp(4), dp(9));
            b.setOnClickListener(v -> showTab(idx));
            tabBar.addView(b, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            tabBtns[i] = b;
        }

        setContentView(root);
        int startTab = TAB_HOME;
        if (savedInstanceState != null) {
            // Dark-mode toggle par recreate() hota hai — wahi tab par wapas aao.
            startTab = savedInstanceState.getInt("sp_tab", TAB_HOME);
            if (startTab < 0 || startTab >= tabViews.length) startTab = TAB_HOME;
        }
        showTab(startTab);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt("sp_tab", currentTab);
    }

    /** Android Back button: Icon Maker page khula ho to pehle wahi band
     *  hota hai; warna default behaviour. (Is app me iske alawa koi
     *  custom Back handling hai hi nahi — Help Center waghera apne
     *  Dialog hain, un par Android khud Back sambhalta hai.) */
    @Override
    public void onBackPressed() {
        if (overlayPage != null) {
            closeOverlayPage();
            return;
        }
        if (iconMakerPage != null) {
            closeIconMaker();
            return;
        }
        super.onBackPressed();
    }

    private void showTab(int idx) {
        // Koi overlay page (Icon Maker / Features list) khula ho to
        // tab badalne se pehle use band karo, warna
        // page naye tab ke upar chipka reh jayega.
        if (overlayPage != null) closeOverlayPage();
        if (iconMakerPage != null) closeIconMaker();
        currentTab = idx;
        for (int i = 0; i < tabViews.length; i++) {
            tabViews[i].setVisibility(i == idx ? View.VISIBLE : View.GONE);
            boolean sel = i == idx;
            tabBtns[i].setBackground(roundedBg(sel ? PINK : 0x00000000, 12, 0));
            tabBtns[i].setTextColor(sel ? 0xFFFFFFFF : GREY_TEXT);
            tabBtns[i].setTypeface(null, sel ? Typeface.BOLD : Typeface.NORMAL);
        }
        if (idx == TAB_HTML) refreshHtmlList();
        if (idx == TAB_APK) refreshApkList();
        if (idx == TAB_SHORTCUTS) refreshShortcutList();
        if (idx == TAB_SETTINGS) refreshSaveFolderRow();
    }

    /** Ek tab ke content ka base column (padding ke saath). */
    private LinearLayout tabColumn() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(16), dp(16), dp(16), dp(20));
        return col;
    }

    // ---------------------------------------------------------- Home tab (build flow)

    private LinearLayout buildHomeTab() {
        LinearLayout root = tabColumn();

        TextView title = new TextView(this);
        title.setText("SP WEB OS");
        title.setTextSize(26);
        title.setTextColor(PINK);
        title.setTypeface(null, Typeface.BOLD);
        title.setGravity(Gravity.CENTER_HORIZONTAL);
        root.addView(title);

        TextView sub = bodyText("Single-file HTML → APK, right on your phone.");
        sub.setGravity(Gravity.CENTER_HORIZONTAL);
        root.addView(sub, lp(2));

        Button pickBtn = new Button(this);
        pickBtn.setText("📄 Choose HTML File");
        stylePrimary(pickBtn);
        pickBtn.setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"text/html", "text/plain"});
            startActivityForResult(i, REQ_PICK_HTML);
        });
        root.addView(pickBtn, lp(14));

        codeBox = new EditText(this);
        codeBox.setHint("...or paste HTML code here");
        codeBox.setMinLines(8);
        codeBox.setGravity(Gravity.TOP);
        codeBox.setTextSize(13);
        styleField(codeBox);
        root.addView(codeBox, lp(10));

        nameBox = new EditText(this);
        nameBox.setHint("App name (optional)");
        nameBox.setSingleLine(true);
        styleField(nameBox);
        root.addView(nameBox, lp(8));

        packagePreview = new TextView(this);
        packagePreview.setTextSize(12);
        packagePreview.setTextColor(GREY_TEXT);
        root.addView(packagePreview, lp(6));

        TextWatcher previewWatcher = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {
                updatePackagePreview();
            }
            @Override public void afterTextChanged(Editable s) { }
        };
        codeBox.addTextChangedListener(previewWatcher);
        nameBox.addTextChangedListener(previewWatcher);
        updatePackagePreview();

        // ---- Type + Features (v5.3): ek hi template; type aur features
        // config.json me jaakar generated app ka vyavhaar tay karte hain.
        root.addView(heading("🧩 App Type", 15), lp(12));
        LinearLayout typeRow = new LinearLayout(this);
        typeRow.setOrientation(LinearLayout.HORIZONTAL);
        typeBtns = new Button[2];
        final String[] typeVals = {"html", "url"};
        String[] typeLabels = {"📄 HTML App", "🌐 URL App"};
        for (int i = 0; i < 2; i++) {
            final String t = typeVals[i];
            Button b = new Button(this);
            b.setText(typeLabels[i]);
            styleSmall(b);
            b.setTextSize(13);
            b.setOnClickListener(v -> selectType(t));
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) tp.leftMargin = dp(6);
            typeRow.addView(b, tp);
            typeBtns[i] = b;
        }
        root.addView(typeRow, lp(6));

        urlBox = new EditText(this);
        urlBox.setHint("Website URL — e.g. https://example.com");
        urlBox.setSingleLine(true);
        urlBox.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        styleField(urlBox);
        urlBox.setVisibility(View.GONE);
        root.addView(urlBox, lp(8));

        // ---- Builder ke kaam sirf do hain — APK banana aur
        // naam/title/file-naam se package id set karna. Features
        // HAR generated app ke andar pehle se hote hain aur app ke
        // ⭐ star wale Control Panel se LIVE on/off hote hain.
        root.addView(bodyText("⭐ Features are inside each built app — "
                + "tap its ⭐ Control Panel to change them live."), lp(10));

        String savedType = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .getString(PREF_APP_TYPE, "html");
        selectType("url".equals(savedType) ? "url" : "html");

        Button iconBtn = new Button(this);
        iconBtn.setText("🎨 Make App Icon");
        styleOutline(iconBtn);
        iconBtn.setOnClickListener(v -> openIconMaker());
        root.addView(iconBtn, lp(12));

        LinearLayout iconRow = new LinearLayout(this);
        iconRow.setOrientation(LinearLayout.HORIZONTAL);
        iconRow.setGravity(Gravity.CENTER_VERTICAL);
        iconPreview = new ImageView(this);
        int iconPx = dp(52);
        iconRow.addView(iconPreview, new LinearLayout.LayoutParams(iconPx, iconPx));
        iconStatus = new TextView(this);
        iconStatus.setTextSize(12);
        iconStatus.setTextColor(GREY_TEXT);
        iconStatus.setPadding(dp(10), 0, 0, 0);
        iconRow.addView(iconStatus);
        root.addView(iconRow, lp(8));
        refreshIconPreview();

        Button buildBtn = new Button(this);
        buildBtn.setText("🚀 Build APK (separate ID)");
        stylePrimary(buildBtn);
        buildBtn.setOnClickListener(v -> build());
        root.addView(buildBtn, lp(14));

        // v6.4 Login Sync Shortcut: URL app ke liye doosra rasta.
        // Shortcut isi APK me khulta hai, isliye login SP Browser
        // ke saath sync rehta hai. Alag ID chahiye to APK banao.
        shortcutBtn = new Button(this);
        shortcutBtn.setText("🔗 Create Shortcut (login sync)");
        styleOutline(shortcutBtn);
        shortcutBtn.setOnClickListener(v -> createShortcutFromHome());
        root.addView(shortcutBtn, lp(8));

        shortcutNote = bodyText("Shortcut: same login as SP Browser. "
                + "APK: separate app, separate login.");
        root.addView(shortcutNote, lp(6));

        installBtn = new Button(this);
        installBtn.setText("📲 Install Built APK");
        styleOutline(installBtn);
        installBtn.setEnabled(false);
        installBtn.setOnClickListener(v -> install());
        root.addView(installBtn, lp(8));

        status = new TextView(this);
        status.setText("Ready. Choose an HTML file or paste code, then build the APK.");
        status.setTextSize(13);
        status.setTextColor(DARK_TEXT);
        root.addView(status, lp(12));

        return root;
    }


    // ------------------------------------------------- Shortcuts tab (v6.4)

    /** Home se shortcut banao: URL type + naam + URL chahiye. */
    private void createShortcutFromHome() {
        if (!"url".equals(appType)) {
            Toast.makeText(this, "Shortcuts are for URL apps only.",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        String url = ShortcutStore.normalizeUrl(
                urlBox.getText().toString());
        if (url.isEmpty() || !url.contains(".")) {
            Toast.makeText(this, "Enter a website URL first.",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        String name = typedName();
        if (name.isEmpty()) name = ShortcutStore.hostOf(url);
        ShortcutStore.Item it = new ShortcutStore.Item();
        it.id = ShortcutStore.newId();
        it.name = name;
        it.url = url;
        ShortcutStore.upsert(this, it);
        setStatus("Shortcut created: " + name
                + ". Pin it to the home screen from the Shortcuts tab.");
        // Favicon aane par pin request (icon sahi lagega).
        ShortcutStore.fetchFaviconAsync(getApplicationContext(), it, () ->
                runOnUiThread(() -> {
                    ShortcutStore.requestPin(this, it);
                    refreshShortcutList();
                }));
        showTab(TAB_SHORTCUTS);
    }

    private LinearLayout buildShortcutsTab() {
        LinearLayout root = tabColumn();
        root.addView(heading("🔗 Shortcuts", 20));
        root.addView(bodyText("Login sync shortcuts: same login as "
                + "SP Browser. For a separate ID, build an APK instead."),
                lp(6));
        shortcutList = new LinearLayout(this);
        shortcutList.setOrientation(LinearLayout.VERTICAL);
        root.addView(shortcutList, lp(10));
        refreshShortcutList();
        return root;
    }

    private void refreshShortcutList() {
        if (shortcutList == null) return;
        shortcutList.removeAllViews();
        List<ShortcutStore.Item> items = ShortcutStore.load(this);
        if (items.isEmpty()) {
            shortcutList.addView(bodyText("No shortcuts yet. "
                    + "Create one from Home (URL App) or from "
                    + "SP Browser menu: Add shortcut."));
            return;
        }
        for (final ShortcutStore.Item it : items) {
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(roundedBg(CARD_BG, 12, BORDER));
            card.setPadding(dp(14), dp(12), dp(14), dp(12));

            LinearLayout top = new LinearLayout(this);
            top.setOrientation(LinearLayout.HORIZONTAL);
            top.setGravity(Gravity.CENTER_VERTICAL);
            ImageView icon = new ImageView(this);
            try {
                java.io.File f = ShortcutStore.iconFile(this, it.id);
                if (f.exists()) {
                    Bitmap bmp = BitmapFactory.decodeFile(f.getAbsolutePath());
                    if (bmp != null) icon.setImageBitmap(bmp);
                }
            } catch (Exception ignored) { }
            top.addView(icon, new LinearLayout.LayoutParams(dp(40), dp(40)));
            LinearLayout texts = new LinearLayout(this);
            texts.setOrientation(LinearLayout.VERTICAL);
            texts.setPadding(dp(12), 0, 0, 0);
            TextView name = new TextView(this);
            name.setText(it.name);
            name.setTextSize(16);
            name.setTextColor(DARK_TEXT);
            name.setTypeface(null, Typeface.BOLD);
            texts.addView(name);
            TextView url = new TextView(this);
            url.setText(it.url);
            url.setTextSize(12);
            url.setTextColor(GREY_TEXT);
            url.setSingleLine(true);
            texts.addView(url);
            top.addView(texts);
            card.addView(top);

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(0, dp(10), 0, 0);
            Button open = new Button(this);
            open.setText("Open");
            styleSmall(open);
            open.setOnClickListener(v -> {
                try {
                    startActivity(ShortcutStore.openIntent(this, it));
                } catch (Exception e) {
                    Toast.makeText(this, "Could not open: " + e.getMessage(),
                            Toast.LENGTH_SHORT).show();
                }
            });
            row.addView(open);
            Button pin = new Button(this);
            pin.setText("Pin");
            styleSmall(pin);
            pin.setOnClickListener(v -> ShortcutStore.requestPin(this, it));
            LinearLayout.LayoutParams pinLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            pinLp.leftMargin = dp(8);
            row.addView(pin, pinLp);
            Button edit = new Button(this);
            edit.setText("Edit");
            styleSmall(edit);
            edit.setOnClickListener(v -> editShortcut(it));
            LinearLayout.LayoutParams editLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            editLp.leftMargin = dp(8);
            row.addView(edit, editLp);
            Button del = new Button(this);
            del.setText("Delete");
            styleSmall(del);
            del.setTextColor(RED);
            del.setOnClickListener(v -> new AlertDialog.Builder(this)
                    .setTitle("Delete shortcut?")
                    .setMessage(it.name + " will be removed from this list. "
                            + "If its icon is on your home screen, remove "
                            + "that icon yourself.")
                    .setPositiveButton("Delete", (d, w) -> {
                        ShortcutStore.delete(this, it.id);
                        refreshShortcutList();
                    })
                    .setNegativeButton("Cancel", null)
                    .show());
            LinearLayout.LayoutParams delLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            delLp.leftMargin = dp(8);
            row.addView(del, delLp);
            card.addView(row);

            shortcutList.addView(card, lp(10));
        }
    }

    /** Shortcut edit: naam, URL aur per-shortcut settings. */
    private void editShortcut(final ShortcutStore.Item it) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(20), dp(10), dp(20), dp(10));

        final EditText nameBox2 = new EditText(this);
        nameBox2.setHint("Name");
        nameBox2.setSingleLine(true);
        nameBox2.setText(it.name);
        styleField(nameBox2);
        col.addView(nameBox2);

        final EditText urlBox2 = new EditText(this);
        urlBox2.setHint("Website URL");
        urlBox2.setSingleLine(true);
        urlBox2.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_URI);
        urlBox2.setText(it.url);
        styleField(urlBox2);
        col.addView(urlBox2, lp(8));

        final Switch swGest = new Switch(this);
        swGest.setText("Gestures");
        swGest.setTextColor(DARK_TEXT);
        swGest.setChecked(it.gestures);
        swGest.setPadding(0, dp(8), 0, dp(4));
        col.addView(swGest);
        final Switch swBg = new Switch(this);
        swBg.setText("BG Play");
        swBg.setTextColor(DARK_TEXT);
        swBg.setChecked(it.bgPlay);
        swBg.setPadding(0, dp(4), 0, dp(4));
        col.addView(swBg);
        final Switch swDesk = new Switch(this);
        swDesk.setText("Desktop mode");
        swDesk.setTextColor(DARK_TEXT);
        swDesk.setChecked(it.desktop);
        swDesk.setPadding(0, dp(4), 0, dp(4));
        col.addView(swDesk);

        new AlertDialog.Builder(this)
                .setTitle("Edit shortcut")
                .setView(col)
                .setPositiveButton("Save", (d, w) -> {
                    String name = nameBox2.getText().toString().trim();
                    String url = ShortcutStore.normalizeUrl(
                            urlBox2.getText().toString());
                    if (name.isEmpty() || url.isEmpty()) {
                        Toast.makeText(this, "Name and URL are required.",
                                Toast.LENGTH_SHORT).show();
                        return;
                    }
                    it.name = name;
                    it.url = url;
                    it.gestures = swGest.isChecked();
                    it.bgPlay = swBg.isChecked();
                    it.desktop = swDesk.isChecked();
                    ShortcutStore.upsert(this, it);
                    refreshShortcutList();
                    Toast.makeText(this, "Saved. Pin again to update "
                            + "the home-screen icon.",
                            Toast.LENGTH_LONG).show();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    // ---------------------------------------------------------- Settings tab

    private LinearLayout buildSettingsTab() {
        LinearLayout root = tabColumn();
        root.addView(heading("⚙️ Settings", 20));

        String version = "6.4.0";
        try {
            version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception ignored) { }
        root.addView(bodyText("SP WEB OS  •  Version " + version), lp(8));
        root.addView(bodyText("🌐 SP Browser is included as a second app icon."), lp(4));

        root.addView(heading("🌙 Dark Mode", 16), lp(16));
        Switch darkSwitch = new Switch(this);
        darkSwitch.setText(darkMode ? "Dark Mode: ON" : "Dark Mode: OFF");
        darkSwitch.setTextSize(15);
        darkSwitch.setTextColor(DARK_TEXT);
        darkSwitch.setChecked(darkMode);
        darkSwitch.setPadding(0, dp(6), 0, dp(6));
        darkSwitch.setOnCheckedChangeListener((btn, checked) -> {
            getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                    .putBoolean(PREF_DARK_MODE, checked).apply();
            recreate(); // poora UI naye theme ke saath dobara banta hai
        });
        root.addView(darkSwitch, lp(4));

        root.addView(heading("💾 Auto Save", 16), lp(16));
        addSaveToggle(root, "Auto Save HTMLs", PREF_AUTO_SAVE_HTML);
        addSaveToggle(root, "Auto Save APKs", PREF_AUTO_SAVE_APK);
        addSaveToggle(root, "Auto Save Icons", PREF_AUTO_SAVE_ICON);

        root.addView(heading("📁 Auto-save folder", 15), lp(14));
        saveFolderValue = bodyText("Downloads/SP WEB OS");
        root.addView(saveFolderValue, lp(4));
        refreshSaveFolderRow();
        LinearLayout folderBtns = new LinearLayout(this);
        folderBtns.setOrientation(LinearLayout.HORIZONTAL);
        Button chooseBtn = new Button(this);
        chooseBtn.setText("Choose");
        styleSmall(chooseBtn);
        chooseBtn.setTextColor(PINK_TEXT);
        chooseBtn.setOnClickListener(v -> chooseSaveFolder());
        folderBtns.addView(chooseBtn);
        Button resetBtn = new Button(this);
        resetBtn.setText("Reset");
        styleSmall(resetBtn);
        resetBtn.setOnClickListener(v -> resetSaveFolder());
        LinearLayout.LayoutParams resetLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        resetLp.leftMargin = dp(8);
        folderBtns.addView(resetBtn, resetLp);
        root.addView(folderBtns, lp(6));

        Button featBtn = new Button(this);
        featBtn.setText("📋 All Features List");
        stylePrimary(featBtn);
        featBtn.setOnClickListener(v -> openFeaturesList());
        root.addView(featBtn, lp(16));

        Button helpBtn = new Button(this);
        helpBtn.setText("❓ Help Center");
        stylePrimary(helpBtn);
        helpBtn.setOnClickListener(v -> openHelpCenter());
        root.addView(helpBtn, lp(16));

        Button gotoApks = new Button(this);
        gotoApks.setText("📦 View Built APKs");
        styleOutline(gotoApks);
        gotoApks.setOnClickListener(v -> showTab(TAB_APK));
        root.addView(gotoApks, lp(16));

        Button gotoHtmls = new Button(this);
        gotoHtmls.setText("📄 View Saved HTML");
        styleOutline(gotoHtmls);
        gotoHtmls.setOnClickListener(v -> showTab(TAB_HTML));
        root.addView(gotoHtmls, lp(8));

        return root;
    }

    /** Settings ka ek Auto Save toggle (SharedPreferences, default ON). */
    private void addSaveToggle(LinearLayout root, final String label, final String prefKey) {
        final Switch sw = new Switch(this);
        boolean on = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .getBoolean(prefKey, true);
        sw.setText(label + ": " + (on ? "ON" : "OFF"));
        sw.setTextSize(15);
        sw.setTextColor(DARK_TEXT);
        sw.setChecked(on);
        sw.setPadding(0, dp(4), 0, dp(4));
        sw.setOnCheckedChangeListener((btn, checked) -> {
            getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                    .putBoolean(prefKey, checked).apply();
            sw.setText(label + ": " + (checked ? "ON" : "OFF"));
        });
        root.addView(sw, lp(2));
    }

    // ------------------------------------------------- auto-save folder (SAF)

    /** Chuna hua auto-save folder (tree Uri), ya null = default
     *  Downloads/SP WEB OS. Permission revoke ho gayi ho to pref saaf
     *  karke null — har jagah default par fallback ho jata hai. */
    private Uri chosenSaveFolderUri() {
        try {
            String saved = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                    .getString(PREF_SAVE_FOLDER_URI, null);
            if (saved == null || saved.isEmpty()) return null;
            Uri tree = Uri.parse(saved);
            for (UriPermission perm : getContentResolver().getPersistedUriPermissions()) {
                if (perm.getUri().equals(tree)
                        && perm.isReadPermission() && perm.isWritePermission()) {
                    return tree;
                }
            }
            getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                    .remove(PREF_SAVE_FOLDER_URI).apply();
        } catch (Exception ignored) { }
        return null;
    }

    /** Settings/status me dikhane wala folder naam. */
    private String chosenSaveFolderLabel() {
        Uri tree = chosenSaveFolderUri();
        if (tree == null) return "Downloads/SP WEB OS";
        Cursor c = null;
        try {
            Uri doc = DocumentsContract.buildDocumentUriUsingTree(tree,
                    DocumentsContract.getTreeDocumentId(tree));
            c = getContentResolver().query(doc,
                    new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME},
                    null, null, null);
            if (c != null && c.moveToFirst()) {
                String name = c.getString(0);
                if (name != null && !name.isEmpty()) return name;
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        String seg = tree.getLastPathSegment();
        return seg != null && !seg.isEmpty() ? seg : "Chosen folder";
    }

    private void refreshSaveFolderRow() {
        if (saveFolderValue != null) saveFolderValue.setText(chosenSaveFolderLabel());
    }

    private void chooseSaveFolder() {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                    | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
            startActivityForResult(i, REQ_PICK_SAVE_FOLDER);
        } catch (Exception e) {
            Toast.makeText(this, "Folder picker could not open: " + e.getMessage(),
                    Toast.LENGTH_LONG).show();
        }
    }

    private void resetSaveFolder() {
        try {
            String saved = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                    .getString(PREF_SAVE_FOLDER_URI, null);
            if (saved != null) {
                try {
                    getContentResolver().releasePersistableUriPermission(Uri.parse(saved),
                            Intent.FLAG_GRANT_READ_URI_PERMISSION
                                    | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                } catch (Exception ignored) { }
            }
        } catch (Exception ignored) { }
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                .remove(PREF_SAVE_FOLDER_URI).apply();
        refreshSaveFolderRow();
        Toast.makeText(this, "Auto-save folder: Downloads/SP WEB OS",
                Toast.LENGTH_SHORT).show();
    }

    /** Chune hue folder ke andar ki ek file ka record (listing merge ke liye). */
    private static class SafEntry {
        String appName;   // sub-folder ka naam (khali = seedha chuna folder)
        String fileName;
        long size;
        long modifiedMs;
        Uri uri;          // document Uri (tree ke andar)
    }

    /** Chune hue folder ko scan karta hai: seedhi files + ek level ke
     *  app sub-folders ki files. Folder na ho / permission na ho to
     *  khaali list. Har jagah try/catch — tab kabhi crash nahi hota. */
    private List<SafEntry> scanSafFolder() {
        List<SafEntry> out = new ArrayList<>();
        Uri tree = chosenSaveFolderUri();
        if (tree == null) return out;
        try {
            collectSafChildren(tree, DocumentsContract.getTreeDocumentId(tree),
                    "", out, true);
        } catch (Exception ignored) { }
        return out;
    }

    private void collectSafChildren(Uri tree, String parentDocId, String appName,
                                    List<SafEntry> out, boolean topLevel) {
        List<String[]> subDirs = new ArrayList<>();
        Cursor c = null;
        try {
            Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(
                    tree, parentDocId);
            String[] proj = {
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE,
                    DocumentsContract.Document.COLUMN_SIZE,
                    DocumentsContract.Document.COLUMN_LAST_MODIFIED
            };
            c = getContentResolver().query(children, proj, null, null, null);
            if (c != null) {
                int idI = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID);
                int nameI = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME);
                int mimeI = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE);
                int sizeI = c.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE);
                int modI = c.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED);
                while (c.moveToNext()) {
                    try {
                        String docId = idI >= 0 ? c.getString(idI) : null;
                        String name = nameI >= 0 ? c.getString(nameI) : null;
                        String mime = mimeI >= 0 ? c.getString(mimeI) : null;
                        if (docId == null || name == null) continue;
                        if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                            if (topLevel) subDirs.add(new String[]{docId, name});
                        } else {
                            SafEntry e = new SafEntry();
                            e.appName = appName;
                            e.fileName = name;
                            e.size = sizeI >= 0 && !c.isNull(sizeI) ? c.getLong(sizeI) : 0;
                            e.modifiedMs = modI >= 0 && !c.isNull(modI) ? c.getLong(modI) : 0;
                            e.uri = DocumentsContract.buildDocumentUriUsingTree(tree, docId);
                            out.add(e);
                        }
                    } catch (Exception ignored) { }
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        for (String[] dir : subDirs) {
            collectSafChildren(tree, dir[0], dir[1], out, false);
        }
    }

    /** SAF document delete — fail ho to false (toast caller dikhata hai). */
    private boolean deleteSafDocument(Uri uri) {
        try {
            return DocumentsContract.deleteDocument(getContentResolver(), uri);
        } catch (Exception e) {
            return false;
        }
    }

    // ---------------------------------------------------------- Help Center

    /** Ek sawal-jawab jodi Help Center me jodta hai. */
    private void helpQa(LinearLayout col, String q, String a) {
        col.addView(heading(q, 14), lp(12));
        col.addView(bodyText(a), lp(3));
    }

    /** Monospace code block + uska apna Copy button (bridge formats ke liye). */
    private void helpCodeBlock(LinearLayout col, final String code) {
        TextView t = new TextView(this);
        t.setText(code);
        t.setTypeface(Typeface.MONOSPACE);
        t.setTextSize(12.5f);
        t.setTextColor(DARK_TEXT);
        t.setBackground(roundedBg(CARD_BG, 8, BORDER));
        t.setPadding(dp(10), dp(8), dp(10), dp(8));
        col.addView(t, lp(6));
        Button copy = new Button(this);
        copy.setText("📋 Copy");
        styleSmall(copy);
        copy.setTextColor(PINK_TEXT);
        copy.setOnClickListener(v -> copyToClipboard(code));
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        cp.topMargin = dp(4);
        col.addView(copy, cp);
    }

    private void copyToClipboard(String text) {
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("SP WEB OS", text));
        }
        Toast.makeText(this, "📋 Copied ✓", Toast.LENGTH_SHORT).show();
    }

    /** ❓ Help Center — apna alag full-screen page (Settings saaf rahe,
     *  isliye sab sawal/tips/bridge-format yahan rakhe hain). */
    private void openHelpCenter() {
        final Dialog dialog = new Dialog(this);
        LinearLayout col = tabColumn();
        col.setBackgroundColor(PAGE_BG);

        col.addView(heading("❓ Help Center", 20));
        col.addView(heading("❓ Q&A", 17), lp(14));
        helpQa(col, "Q1. How do I build an app?",
                "Home tab: choose an HTML file or paste code → optional name "
                + "and icon → '🚀 Build APK' → '📲 Install'.");
        helpQa(col, "Q2. How do I set my own icon?",
                "'🎨 Make App Icon' → design it → '✅ Use this icon' → "
                + "'⬅ Back' → build. Earlier icons: '🖼️ Saved Icons' on the icon page.");
        helpQa(col, "Q3. App Type and features?",
                "📄 HTML App builds from a file, 🌐 URL App from a website. "
                + "Features (Night Mode, Ad Block, App Lock…) live inside each "
                + "built app — tap its ⭐ Control Panel to change them live.");
        helpQa(col, "Q4. Where are files saved?",
                "In the auto-save folder (default Downloads/SP WEB OS), one "
                + "subfolder per app: <AppName>.apk, <AppName>.html, icon.png. "
                + "Change the folder in Settings → Auto-save folder.");
        helpQa(col, "Q5. What do the Auto Save toggles do?",
                "They choose which files are saved after a build. All ON by default.");
        helpQa(col, "Q6. Selecting multiple files?",
                "In the Android picker, long-press the first file, then tap the rest.");
        helpQa(col, "Q7. How do I share a built APK?",
                "📦 APKs tab → '↗ Share' next to the app.");
        helpQa(col, "Q8. How do I update an app?",
                "Build again with the same name and install — it updates in "
                + "place and data stays.");
        helpQa(col, "Q9. Notifications not working?",
                "Use the SpWebOS bridge (below), not the web Notification API.");
        helpQa(col, "Q10. Dark mode?",
                "⚙️ Settings → '🌙 Dark Mode'.");
        helpQa(col, "Q11. 🚫 Ad Block?",
                "Turn it on in a built app's ⭐ panel. If a site misbehaves, "
                + "turn it OFF there — no rebuild needed.");
        helpQa(col, "Q12. 🌐 Browser bar and downloads?",
                "Built apps have back / forward / reload and an address box. "
                + "Downloads (http, blob, data) save to the Downloads folder.");
        helpQa(col, "Q13. 🔒 App Lock?",
                "⭐ panel → '🔒 App Lock' with a 4–6 digit PIN (stored hashed "
                + "only). A forgotten PIN cannot be recovered — rebuild the app.");
        helpQa(col, "Q14. SP Browser?",
                "SP Browser is included as a second app icon.");

        col.addView(heading("💡 Tips", 17), lp(18));
        col.addView(bodyText(
                "💡 Always give an app name — it sets a separate Package ID.\n"
                + "💡 Same name = update in place, data stays.\n"
                + "💡 For large HTML, choose the file instead of pasting code.\n"
                + "💡 Test an APK yourself before sharing it."), lp(6));

        col.addView(heading("🤖 AI Bridge — Code Format", 17), lp(18));
        col.addView(bodyText(
                "Built apps expose window.SpWebOS to the web page for "
                + "notifications and reminders. Copy these formats into your "
                + "web app, or give them to an AI."), lp(6));

        col.addView(heading("1) Check the bridge", 14), lp(12));
        helpCodeBlock(col,
                "if (window.SpWebOS) {\n"
                + "  // running inside SP WEB OS — bridge ready\n"
                + "}");
        col.addView(heading("2) Instant notification", 14), lp(12));
        helpCodeBlock(col,
                "SpWebOS.notify(\"Study time\", \"Revise your notes!\");");
        col.addView(heading("3) Scheduled notification (reminder)", 14), lp(12));
        col.addView(bodyText("First number = SECONDS from now. It fires even when the app "
                + "is closed. (1 hour = 3600, 1 day = 86400)"), lp(3));
        helpCodeBlock(col,
                "SpWebOS.scheduleNotify(3600, \"Reminder\", \"One hour is up!\");");
        col.addView(heading("4) Keep the app alive in the background", 14), lp(12));
        helpCodeBlock(col,
                "SpWebOS.keepAlive(true);   // false to stop");
        col.addView(heading("5) Small toast message", 14), lp(12));
        helpCodeBlock(col,
                "SpWebOS.toast(\"Saved!\");");

        col.addView(heading("📋 Full instruction for an AI", 14), lp(14));
        col.addView(bodyText("Copy this paragraph to any AI (ChatGPT, "
                + "Gemini, Muse…) with your request — it will write "
                + "correct bridge code:"), lp(3));
        helpCodeBlock(col,
                "This web app will run inside SP WEB OS, an Android WebView shell. "
                + "For notifications and reminders do NOT use the web Notification "
                + "API — use the built-in bridge instead. First check "
                + "`if (window.SpWebOS)`. Then: `SpWebOS.notify(title, body)` "
                + "shows a notification immediately; "
                + "`SpWebOS.scheduleNotify(secondsFromNow, title, body)` "
                + "schedules one (the first argument is SECONDS, e.g. 3600 = 1 "
                + "hour, and it fires even when the app is closed); "
                + "`SpWebOS.keepAlive(true)` keeps the app alive in the "
                + "background; `SpWebOS.toast(text)` shows a small toast.");

        Button closeBtn = new Button(this);
        closeBtn.setText("Close");
        stylePrimary(closeBtn);
        closeBtn.setOnClickListener(v -> dialog.dismiss());
        col.addView(closeBtn, lp(20));

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(PAGE_BG);
        scroll.addView(col);
        dialog.setContentView(scroll);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setLayout(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT);
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(PAGE_BG));
        }
        dialog.show();
    }

    // ---------------------------------------------------------- HTMLs tab

    private LinearLayout buildHtmlTab() {
        LinearLayout root = tabColumn();
        htmlHeader = heading("📄 Saved HTML", 18);
        root.addView(htmlHeader);

        htmlSearch = new EditText(this);
        htmlSearch.setHint("🔍 Search by name...");
        htmlSearch.setSingleLine(true);
        styleField(htmlSearch);
        root.addView(htmlSearch, lp(10));
        htmlSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {
                refreshHtmlList();
            }
            @Override public void afterTextChanged(Editable s) { }
        });

        htmlList = new LinearLayout(this);
        htmlList.setOrientation(LinearLayout.VERTICAL);
        root.addView(htmlList, lp(6));
        return root;
    }

    /** Downloads/SP WEB OS/<AppName>/ ke andar ki ek HTML file ka record. */
    private static class HtmlItem {
        String appName;   // sub-folder ka naam (khali = seedha SP WEB OS folder)
        String fileName;  // display name (.html ke saath)
        long size;
        long modifiedMs;
        Uri uri;          // API 29+ MediaStore, ya SAF document
        File local;       // API 26-28 direct file
        boolean saf;      // chune hue auto-save folder se aaya hai
    }

    /** Downloads ke app-folders se saari .html files ikatthi karta hai.
     *  API 29+ par MediaStore, purane Android par folder walk. Har jagah
     *  try/catch — tab kabhi crash nahi hota. */
    private List<HtmlItem> queryDownloadHtmlItems() {
        List<HtmlItem> out = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 29) {
            Cursor c = null;
            try {
                Uri coll = MediaStore.Downloads.EXTERNAL_CONTENT_URI;
                String[] proj = {
                        MediaStore.Downloads._ID,
                        MediaStore.Downloads.DISPLAY_NAME,
                        MediaStore.Downloads.SIZE,
                        MediaStore.Downloads.DATE_MODIFIED,
                        MediaStore.Downloads.RELATIVE_PATH
                };
                String sel = MediaStore.Downloads.RELATIVE_PATH + " LIKE ?";
                String[] args = {Environment.DIRECTORY_DOWNLOADS + "/SP WEB OS%"};
                c = getContentResolver().query(coll, proj, sel, args,
                        MediaStore.Downloads.DATE_MODIFIED + " DESC");
                if (c != null) {
                    int idI = c.getColumnIndexOrThrow(MediaStore.Downloads._ID);
                    int nameI = c.getColumnIndexOrThrow(MediaStore.Downloads.DISPLAY_NAME);
                    int sizeI = c.getColumnIndexOrThrow(MediaStore.Downloads.SIZE);
                    int dateI = c.getColumnIndexOrThrow(MediaStore.Downloads.DATE_MODIFIED);
                    int relI = c.getColumnIndexOrThrow(MediaStore.Downloads.RELATIVE_PATH);
                    while (c.moveToNext()) {
                        String nm = c.getString(nameI);
                        if (nm == null || !nm.toLowerCase(Locale.ROOT).endsWith(".html")) continue;
                        HtmlItem it = new HtmlItem();
                        it.appName = appFolderFromRelativePath(c.getString(relI));
                        it.fileName = nm;
                        it.size = c.getLong(sizeI);
                        it.modifiedMs = c.getLong(dateI) * 1000L;
                        it.uri = ContentUris.withAppendedId(coll, c.getLong(idI));
                        out.add(it);
                    }
                }
            } catch (Exception ignored) {
                // Folder na mile / permission na ho — khaali list hi sahi.
            } finally {
                if (c != null) c.close();
            }
        } else {
            try {
                File base = new File(Environment.getExternalStoragePublicDirectory(
                        Environment.DIRECTORY_DOWNLOADS), "SP WEB OS");
                collectDownloadFiles(base, "", ".html", out, null);
            } catch (Exception ignored) { }
        }
        // Chune hue auto-save folder (SAF) ke HTML merge karo —
        // duplicate (app + naam + size) dobara nahi aata.
        try {
            Set<String> seen = new HashSet<>();
            for (HtmlItem it : out) {
                seen.add((it.appName + "|" + it.fileName + "|" + it.size)
                        .toLowerCase(Locale.ROOT));
            }
            for (SafEntry e : scanSafFolder()) {
                if (!e.fileName.toLowerCase(Locale.ROOT).endsWith(".html")) continue;
                String key = (e.appName + "|" + e.fileName + "|" + e.size)
                        .toLowerCase(Locale.ROOT);
                if (!seen.add(key)) continue;
                HtmlItem it = new HtmlItem();
                it.appName = e.appName;
                it.fileName = e.fileName;
                it.size = e.size;
                it.modifiedMs = e.modifiedMs;
                it.uri = e.uri;
                it.saf = true;
                out.add(it);
            }
        } catch (Exception ignored) { }
        out.sort((a, b) -> Long.compare(b.modifiedMs, a.modifiedMs));
        return out;
    }

    /** "Download/SP WEB OS/<app>/" jaisi RELATIVE_PATH se app folder ka naam. */
    private static String appFolderFromRelativePath(String rel) {
        if (rel == null) return "";
        String prefix = Environment.DIRECTORY_DOWNLOADS + "/SP WEB OS/";
        if (!rel.startsWith(prefix)) return "";
        String rest = rel.substring(prefix.length());
        int slash = rest.indexOf('/');
        return slash >= 0 ? rest.substring(0, slash) : rest;
    }

    /** API 26-28 ke liye: SP WEB OS folder aur uske app sub-folders me
     *  di gayi extension ki files dhoondhta hai (ek level gehra). */
    private void collectDownloadFiles(File dir, String appName, String ext,
                                      List<HtmlItem> htmlOut, List<ApkItem> apkOut) {
        File[] fs = dir.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            if (f.isDirectory()) {
                if (appName.isEmpty()) collectDownloadFiles(f, f.getName(), ext, htmlOut, apkOut);
            } else if (f.getName().toLowerCase(Locale.ROOT).endsWith(ext)) {
                if (htmlOut != null) {
                    HtmlItem it = new HtmlItem();
                    it.appName = appName;
                    it.fileName = f.getName();
                    it.size = f.length();
                    it.modifiedMs = f.lastModified();
                    it.local = f;
                    htmlOut.add(it);
                } else if (apkOut != null) {
                    ApkItem it = new ApkItem();
                    it.label = f.getName();
                    it.size = f.length();
                    it.modifiedMs = f.lastModified();
                    it.local = f;
                    apkOut.add(it);
                }
            }
        }
    }

    private void refreshHtmlList() {
        if (htmlList == null) return;
        List<HtmlItem> all;
        try {
            all = queryDownloadHtmlItems();
        } catch (Exception e) {
            all = new ArrayList<>();
        }
        long total = 0;
        for (HtmlItem it : all) total += it.size;
        htmlHeader.setText("📄 Saved HTML — " + all.size() + " files • " + fmtSize(total));

        String q = htmlSearch.getText().toString().trim().toLowerCase(Locale.ROOT);
        htmlList.removeAllViews();

        List<HtmlItem> shown = new ArrayList<>();
        for (HtmlItem it : all) {
            if (q.isEmpty()
                    || it.fileName.toLowerCase(Locale.ROOT).contains(q)
                    || it.appName.toLowerCase(Locale.ROOT).contains(q)) shown.add(it);
        }
        if (shown.isEmpty()) {
            TextView empty = bodyText(all.isEmpty()
                    ? "No saved HTML yet."
                    : "No HTML matches your search.");
            htmlList.addView(empty, lp(10));
        } else {
            for (HtmlItem it : shown) htmlList.addView(htmlDownloadRow(it), lp(8));
        }

        // Purani internal library (v5.0 tak app ke andar save hoti thi) —
        // sirf dikhayi jati hai taaki Use/Delete ho sake; nayi files wahan
        // NAHI jati. Search chal raha ho to ye group chhup jata hai.
        if (q.isEmpty()) {
            File[] legacy = libraryDir().listFiles((d, n) -> n.endsWith(".html"));
            if (legacy != null && legacy.length > 0) {
                Arrays.sort(legacy, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
                htmlList.addView(heading("🗄️ Old Library (in-app)", 15), lp(18));
                htmlList.addView(bodyText("From older versions."), lp(4));
                for (File f : legacy) htmlList.addView(legacyRow(f), lp(8));
            }
        }
    }

    private LinearLayout htmlDownloadRow(final HtmlItem it) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setBackground(roundedBg(CARD_BG, 10, BORDER));
        row.setPadding(dp(12), dp(10), dp(12), dp(10));

        TextView name = new TextView(this);
        name.setText(it.fileName.replaceAll("(?i)\\.html$", ""));
        name.setTextSize(15);
        name.setTextColor(DARK_TEXT);
        name.setTypeface(null, Typeface.BOLD);
        row.addView(name);

        TextView meta = new TextView(this);
        meta.setText((it.appName.isEmpty() ? "SP WEB OS" : "App: " + it.appName)
                + " • " + fmtSize(it.size) + " • " + fmtDate(it.modifiedMs));
        meta.setTextSize(12);
        meta.setTextColor(GREY_TEXT);
        row.addView(meta);

        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        Button use = new Button(this);
        use.setText("▶ Use");
        styleSmall(use);
        use.setTextColor(PINK_TEXT);
        use.setOnClickListener(v -> useDownloadHtml(it));
        btns.addView(use);

        Button rename = new Button(this);
        rename.setText("✏️ Rename");
        styleSmall(rename);
        rename.setOnClickListener(v -> renameDownloadHtmlDialog(it));
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rp.leftMargin = dp(8);
        btns.addView(rename, rp);

        Button del = new Button(this);
        del.setText("🗑️ Delete");
        styleSmall(del);
        del.setTextColor(RED);
        del.setOnClickListener(v -> confirmDeleteDownloadHtml(it));
        btns.addView(del, rp);

        row.addView(btns, lp(8));
        return row;
    }

    /** Downloads wali HTML ko padhkar Home ke build flow me load karta hai. */
    private void useDownloadHtml(HtmlItem it) {
        try {
            byte[] bytes;
            if (it.uri != null) {
                try (InputStream in = getContentResolver().openInputStream(it.uri)) {
                    if (in == null) throw new Exception("could not open file");
                    ByteArrayOutputStream baos = new ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) != -1) baos.write(buf, 0, n);
                    bytes = baos.toByteArray();
                }
            } else {
                try (InputStream in = new FileInputStream(it.local)) {
                    ByteArrayOutputStream baos = new ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) != -1) baos.write(buf, 0, n);
                    bytes = baos.toByteArray();
                }
            }
            pickedHtml = bytes;
            pickedName = it.fileName;
            codeBox.setText("");
            updatePackagePreview();
            setStatus("Loaded: " + it.fileName + " (" + bytes.length
                    + " bytes)\nNow tap 'Build APK'.");
            showTab(TAB_HOME);
        } catch (Exception e) {
            Toast.makeText(this, "Could not read file: " + e.getMessage(),
                    Toast.LENGTH_LONG).show();
        }
    }

    private void renameDownloadHtmlDialog(final HtmlItem it) {
        String base = it.fileName.replaceAll("(?i)\\.html$", "");
        final EditText input = new EditText(this);
        input.setText(base);
        input.setSingleLine(true);
        input.setSelection(input.getText().length());
        styleField(input);
        LinearLayout wrap = new LinearLayout(this);
        wrap.setPadding(dp(20), dp(8), dp(20), 0);
        wrap.addView(input, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        new AlertDialog.Builder(this)
                .setTitle("✏️ Rename HTML")
                .setView(wrap)
                .setPositiveButton("Save", (dialog, which) -> {
                    String typed = input.getText().toString().trim()
                            .replaceAll("(?i)\\.html$", "")
                            .replaceAll("[\\\\/:*?\"<>|]+", "_");
                    if (typed.isEmpty()) {
                        Toast.makeText(this, "Name cannot be empty", Toast.LENGTH_LONG).show();
                        return;
                    }
                    if (typed.length() > 60) typed = typed.substring(0, 60);
                    String newName = typed + ".html";
                    if (newName.equals(it.fileName)) return;
                    if (it.saf && it.uri != null) {
                        try {
                            Uri renamed = DocumentsContract.renameDocument(
                                    getContentResolver(), it.uri, newName);
                            Toast.makeText(this, renamed != null ? "Renamed ✓"
                                    : "Rename failed", Toast.LENGTH_LONG).show();
                        } catch (Exception e) {
                            Toast.makeText(this, "Rename failed: " + e.getMessage(),
                                    Toast.LENGTH_LONG).show();
                        }
                    } else if (it.uri != null) {
                        // MediaStore: DISPLAY_NAME badalna hi rename hai.
                        try {
                            ContentValues cv = new ContentValues();
                            cv.put(MediaStore.Downloads.DISPLAY_NAME, newName);
                            int rows = getContentResolver().update(it.uri, cv, null, null);
                            Toast.makeText(this, rows > 0 ? "Renamed ✓"
                                    : "Rename failed", Toast.LENGTH_LONG).show();
                        } catch (RecoverableSecurityException e) {
                            try {
                                startIntentSenderForResult(
                                        e.getUserAction().getActionIntent().getIntentSender(),
                                        REQ_APK_DELETE, null, 0, 0, 0);
                            } catch (Exception e2) {
                                Toast.makeText(this, "Use the Files app to rename",
                                        Toast.LENGTH_LONG).show();
                            }
                        } catch (Exception e) {
                            Toast.makeText(this, "Rename failed: " + e.getMessage(),
                                    Toast.LENGTH_LONG).show();
                        }
                    } else if (it.local != null) {
                        File dest = new File(it.local.getParentFile(), newName);
                        if (dest.exists()) {
                            Toast.makeText(this, "A file with this name already exists",
                                    Toast.LENGTH_LONG).show();
                            return;
                        }
                        Toast.makeText(this, it.local.renameTo(dest)
                                ? "Renamed ✓" : "Rename failed",
                                Toast.LENGTH_LONG).show();
                    }
                    refreshHtmlList();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void confirmDeleteDownloadHtml(final HtmlItem it) {
        new AlertDialog.Builder(this)
                .setTitle("🗑️ Delete?")
                .setMessage(it.fileName + "\nThis removes the HTML file. The built APK stays.")
                .setPositiveButton("Delete", (dialog, which) -> {
                    if (it.saf && it.uri != null) {
                        Toast.makeText(this, deleteSafDocument(it.uri)
                                ? "Deleted 🗑️" : "Delete failed",
                                Toast.LENGTH_LONG).show();
                    } else if (it.uri != null) {
                        try {
                            int rows = getContentResolver().delete(it.uri, null, null);
                            Toast.makeText(this, rows > 0 ? "Deleted 🗑️"
                                    : "Delete failed — try the Files app",
                                    Toast.LENGTH_LONG).show();
                        } catch (RecoverableSecurityException e) {
                            try {
                                startIntentSenderForResult(
                                        e.getUserAction().getActionIntent().getIntentSender(),
                                        REQ_APK_DELETE, null, 0, 0, 0);
                            } catch (Exception e2) {
                                Toast.makeText(this, "Use the Files app to delete",
                                        Toast.LENGTH_LONG).show();
                            }
                        } catch (SecurityException e) {
                            Toast.makeText(this, "Delete failed — use the Files app",
                                    Toast.LENGTH_LONG).show();
                        } catch (Exception e) {
                            Toast.makeText(this, "Delete failed: " + e.getMessage(),
                                    Toast.LENGTH_LONG).show();
                        }
                    } else if (it.local != null) {
                        //noinspection ResultOfMethodCallIgnored
                        boolean ok = it.local.delete();
                        Toast.makeText(this, ok ? "Deleted 🗑️" : "Delete failed",
                                Toast.LENGTH_SHORT).show();
                    }
                    refreshHtmlList();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    /** Purani internal library ki ek row — sirf Use / Delete. */
    private LinearLayout legacyRow(final File f) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setBackground(roundedBg(CARD_BG, 10, BORDER));
        row.setPadding(dp(12), dp(10), dp(12), dp(10));

        String pretty = fileBaseName(f.getName());
        TextView name = new TextView(this);
        name.setText(pretty != null ? pretty : f.getName());
        name.setTextSize(15);
        name.setTextColor(DARK_TEXT);
        name.setTypeface(null, Typeface.BOLD);
        row.addView(name);

        TextView meta = new TextView(this);
        meta.setText(fmtSize(f.length()) + " • " + fmtDate(f.lastModified()));
        meta.setTextSize(12);
        meta.setTextColor(GREY_TEXT);
        row.addView(meta);

        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        Button use = new Button(this);
        use.setText("▶ Use");
        styleSmall(use);
        use.setTextColor(PINK_TEXT);
        use.setOnClickListener(v -> {
            loadFromLibrary(f);
            showTab(TAB_HOME);
        });
        btns.addView(use);

        Button del = new Button(this);
        del.setText("🗑️ Delete");
        styleSmall(del);
        del.setTextColor(RED);
        del.setOnClickListener(v -> confirmDeleteHtml(f));
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rp.leftMargin = dp(8);
        btns.addView(del, rp);

        row.addView(btns, lp(8));
        return row;
    }


    private void confirmDeleteHtml(final File f) {
        String pretty = fileBaseName(f.getName());
        new AlertDialog.Builder(this)
                .setTitle("🗑️ Delete?")
                .setMessage((pretty != null ? pretty : f.getName())
                        + "\nThis removes the HTML from the library. The built APK stays.")
                .setPositiveButton("Delete", (dialog, which) -> {
                    //noinspection ResultOfMethodCallIgnored
                    boolean ok = f.delete();
                    Toast.makeText(this, ok ? "Deleted 🗑️" : "Delete failed",
                            Toast.LENGTH_SHORT).show();
                    refreshHtmlList();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    // ---------------------------------------------------------- APKs tab

    /** Ek bane hue APK ka record — MediaStore Uri wala ya local file wala
     *  (dono hi Downloads/SP WEB OS ke andar ke hain). */
    private static class ApkItem {
        String label;
        long size;
        long modifiedMs;
        Uri uri;      // MediaStore (Downloads) ya SAF document
        File local;   // purane Android par Downloads ki direct file
        boolean saf;  // chune hue auto-save folder se aaya hai
    }

    private LinearLayout buildApkTab() {
        LinearLayout root = tabColumn();
        apkHeader = heading("📦 Built APKs", 18);
        root.addView(apkHeader);

        apkSearch = new EditText(this);
        apkSearch.setHint("🔍 Search by app name...");
        apkSearch.setSingleLine(true);
        styleField(apkSearch);
        root.addView(apkSearch, lp(10));
        apkSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {
                refreshApkList();
            }
            @Override public void afterTextChanged(Editable s) { }
        });

        apkList = new LinearLayout(this);
        apkList.setOrientation(LinearLayout.VERTICAL);
        root.addView(apkList, lp(6));
        return root;
    }

    /** Downloads/SP WEB OS ke saare APK (app sub-folders samet) —
     *  MediaStore / purane Android par folder walk. v5.1 se app ke andar
     *  koi APK save nahi hota, isliye koi pinned "latest build" row nahi.
     *  Sab jagah try/catch, tab kabhi crash nahi. */
    private List<ApkItem> queryApkItems() {
        List<ApkItem> out = new ArrayList<>();
        List<ApkItem> downloads = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 29) {
            // Android 10+ — Downloads/SP WEB OS ko MediaStore se padho.
            // RELATIVE_PATH par "%" wala prefix match sub-folders ko bhi
            // pakad leta hai (purani seedhi files bhi, naye app folders bhi).
            Cursor c = null;
            try {
                Uri coll = MediaStore.Downloads.EXTERNAL_CONTENT_URI;
                String[] proj = {
                        MediaStore.Downloads._ID,
                        MediaStore.Downloads.DISPLAY_NAME,
                        MediaStore.Downloads.SIZE,
                        MediaStore.Downloads.DATE_MODIFIED
                };
                String sel = MediaStore.Downloads.RELATIVE_PATH + " LIKE ?";
                String[] args = {Environment.DIRECTORY_DOWNLOADS + "/SP WEB OS%"};
                c = getContentResolver().query(coll, proj, sel, args,
                        MediaStore.Downloads.DATE_MODIFIED + " DESC");
                if (c != null) {
                    int idI = c.getColumnIndexOrThrow(MediaStore.Downloads._ID);
                    int nameI = c.getColumnIndexOrThrow(MediaStore.Downloads.DISPLAY_NAME);
                    int sizeI = c.getColumnIndexOrThrow(MediaStore.Downloads.SIZE);
                    int dateI = c.getColumnIndexOrThrow(MediaStore.Downloads.DATE_MODIFIED);
                    while (c.moveToNext()) {
                        String nm = c.getString(nameI);
                        if (nm == null || !nm.toLowerCase(Locale.ROOT).endsWith(".apk")) continue;
                        ApkItem it = new ApkItem();
                        it.label = nm;
                        it.size = c.getLong(sizeI);
                        it.modifiedMs = c.getLong(dateI) * 1000L; // MediaStore seconds deta hai
                        it.uri = ContentUris.withAppendedId(coll, c.getLong(idI));
                        downloads.add(it);
                    }
                }
            } catch (Exception ignored) {
                // Folder na mile / permission na ho — khaali list hi sahi.
            } finally {
                if (c != null) c.close();
            }
        } else {
            // Purane Android — public Downloads folder seedha padho
            // (SP WEB OS ke andar ke app sub-folders samet).
            try {
                File dir = new File(Environment.getExternalStoragePublicDirectory(
                        Environment.DIRECTORY_DOWNLOADS), "SP WEB OS");
                collectDownloadFiles(dir, "", ".apk", null, downloads);
            } catch (Exception ignored) { }
        }
        downloads.sort((a, b) -> Long.compare(b.modifiedMs, a.modifiedMs));
        out.addAll(downloads);
        // Chune hue auto-save folder (SAF) ke APK merge karo —
        // duplicate (naam + size) dobara nahi aata.
        try {
            Set<String> seen = new HashSet<>();
            for (ApkItem it : out) {
                seen.add((it.label + "|" + it.size).toLowerCase(Locale.ROOT));
            }
            for (SafEntry e : scanSafFolder()) {
                if (!e.fileName.toLowerCase(Locale.ROOT).endsWith(".apk")) continue;
                String key = (e.fileName + "|" + e.size).toLowerCase(Locale.ROOT);
                if (!seen.add(key)) continue;
                ApkItem it = new ApkItem();
                it.label = e.fileName;
                it.size = e.size;
                it.modifiedMs = e.modifiedMs;
                it.uri = e.uri;
                it.saf = true;
                out.add(it);
            }
        } catch (Exception ignored) { }
        out.sort((a, b) -> Long.compare(b.modifiedMs, a.modifiedMs));
        return out;
    }

    private void refreshApkList() {
        if (apkList == null) return;
        List<ApkItem> all;
        try {
            all = queryApkItems();
        } catch (Exception e) {
            all = new ArrayList<>();
        }
        long total = 0;
        for (ApkItem it : all) total += it.size;
        apkHeader.setText("📦 Built APKs — " + all.size() + " apps • " + fmtSize(total));

        String q = apkSearch.getText().toString().trim().toLowerCase(Locale.ROOT);
        apkList.removeAllViews();

        List<ApkItem> shown = new ArrayList<>();
        for (ApkItem it : all) {
            if (q.isEmpty() || it.label.toLowerCase(Locale.ROOT).contains(q)) shown.add(it);
        }
        if (shown.isEmpty()) {
            TextView empty = bodyText(all.isEmpty()
                    ? "No APKs built yet."
                    : "No APK matches your search.");
            apkList.addView(empty, lp(10));
            return;
        }
        for (ApkItem it : shown) apkList.addView(apkRow(it), lp(8));
    }

    private LinearLayout apkRow(final ApkItem it) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setBackground(roundedBg(CARD_BG, 10, BORDER));
        row.setPadding(dp(12), dp(10), dp(12), dp(10));

        TextView name = new TextView(this);
        name.setText("📦 " + it.label.replaceAll("(?i)\\.apk$", ""));
        name.setTextSize(15);
        name.setTextColor(DARK_TEXT);
        name.setTypeface(null, Typeface.BOLD);
        row.addView(name);

        TextView meta = new TextView(this);
        meta.setText(fmtSize(it.size) + " • " + fmtDate(it.modifiedMs)
                + (it.saf ? " • Auto-save folder" : " • Downloads/SP WEB OS"));
        meta.setTextSize(12);
        meta.setTextColor(GREY_TEXT);
        row.addView(meta);

        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        Button install = new Button(this);
        install.setText("📲 Install");
        styleSmall(install);
        install.setTextColor(PINK_TEXT);
        install.setOnClickListener(v -> openApk(it));
        btns.addView(install);

        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rp.leftMargin = dp(8);

        if (it.uri != null) {
            Button share = new Button(this);
            share.setText("↗ Share");
            styleSmall(share);
            share.setOnClickListener(v -> shareApk(it));
            btns.addView(share, rp);
        }

        Button del = new Button(this);
        del.setText("🗑️ Delete");
        styleSmall(del);
        del.setTextColor(RED);
        del.setOnClickListener(v -> confirmDeleteApk(it));
        btns.addView(del, rp);

        row.addView(btns, lp(8));
        return row;
    }

    /** MediaStore APK: system installer intent. Local file (purana Android):
     *  maujooda PackageInstaller wala install() hi istemaal hota hai. */
    private void openApk(ApkItem it) {
        if (it.uri != null) {
            try {
                Intent i = new Intent(Intent.ACTION_VIEW);
                i.setDataAndType(it.uri, "application/vnd.android.package-archive");
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(i);
            } catch (Exception e) {
                Toast.makeText(this, "Could not open installer: " + e.getMessage(),
                        Toast.LENGTH_LONG).show();
            }
        } else if (it.local != null) {
            builtApk = it.local;
            if (builtLabel == null) {
                builtLabel = it.label.replaceAll("(?i)\\.apk$", "");
            }
            install();
        }
    }

    private void shareApk(ApkItem it) {
        if (it.uri == null) return;
        try {
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("application/vnd.android.package-archive");
            i.putExtra(Intent.EXTRA_STREAM, it.uri);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(i, "Share APK"));
        } catch (Exception e) {
            Toast.makeText(this, "Share failed: " + e.getMessage(),
                    Toast.LENGTH_LONG).show();
        }
    }

    private void confirmDeleteApk(final ApkItem it) {
        new AlertDialog.Builder(this)
                .setTitle("🗑️ Delete?")
                .setMessage(it.label + "\nThis removes the APK file. The installed app stays.")
                .setPositiveButton("Delete", (dialog, which) -> deleteApk(it))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void deleteApk(final ApkItem it) {
        if (it.saf && it.uri != null) {
            Toast.makeText(this, deleteSafDocument(it.uri)
                    ? "Deleted 🗑️" : "Delete failed", Toast.LENGTH_LONG).show();
            refreshApkList();
        } else if (it.uri != null) {
            // MediaStore (Android 10+): dusri app ki file delete karne par
            // system khud permission dialog dikha sakta hai.
            try {
                int rows = getContentResolver().delete(it.uri, null, null);
                Toast.makeText(this, rows > 0 ? "Deleted 🗑️"
                        : "Delete failed — try the Files app", Toast.LENGTH_LONG).show();
                refreshApkList();
            } catch (RecoverableSecurityException e) {
                try {
                    startIntentSenderForResult(
                            e.getUserAction().getActionIntent().getIntentSender(),
                            REQ_APK_DELETE, null, 0, 0, 0);
                } catch (Exception e2) {
                    Toast.makeText(this, "Use the Files app to delete",
                            Toast.LENGTH_LONG).show();
                }
            } catch (SecurityException e) {
                Toast.makeText(this, "Delete failed — use the Files app",
                        Toast.LENGTH_LONG).show();
            } catch (Exception e) {
                Toast.makeText(this, "Delete failed: " + e.getMessage(),
                        Toast.LENGTH_LONG).show();
            }
        } else if (it.local != null) {
            //noinspection ResultOfMethodCallIgnored
            boolean ok = it.local.delete();
            if (ok && builtApk != null && it.local.equals(builtApk)) {
                builtApk = null;
                installBtn.setEnabled(false);
            }
            Toast.makeText(this, ok ? "Deleted 🗑️" : "Delete failed",
                    Toast.LENGTH_SHORT).show();
            refreshApkList();
        }
    }

    /** App name -> unique package id. Latin letters/digits survive;
     *  anything else falls back to a number so every name works. */
    static String packageForName(String name) {
        String cleaned = name.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "");
        if (cleaned.length() > 30) cleaned = cleaned.substring(0, 30);
        if (cleaned.isEmpty()) {
            cleaned = "app" + (System.currentTimeMillis() / 1000 % 100000);
        } else if (Character.isDigit(cleaned.charAt(0))) {
            cleaned = "app" + cleaned;
        }
        return "com.sp.webos.app." + cleaned;
    }

    private String typedName() {
        return nameBox.getText().toString().trim();
    }

    // ------------------------------------------------- type + features (v5.3)

    /** Type chunna: choice yaad rakhna + UI update (gating samet). */
    private void selectType(String type) {
        appType = type;
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                .putString(PREF_APP_TYPE, type).apply();
        updateTypeUi();
    }

    /** Type ke hisaab se UI: type buttons ki highlight, URL field
     *  sirf URL type par, aur jo feature is type par nahi chalta woh
     *  apne aap OFF + disable (halka) ho jata hai. */
    private void updateTypeUi() {
        boolean url = "url".equals(appType);
        if (typeBtns != null) {
            for (int i = 0; i < typeBtns.length; i++) {
                boolean sel = (i == 1) == url;
                typeBtns[i].setBackground(
                        roundedBg(sel ? PINK : CARD_BG, 10, sel ? 0 : BORDER));
                typeBtns[i].setTextColor(sel ? 0xFFFFFFFF : DARK_TEXT);
                typeBtns[i].setTypeface(null, sel ? Typeface.BOLD : Typeface.NORMAL);
            }
        }
        if (urlBox != null) {
            urlBox.setVisibility(url ? View.VISIBLE : View.GONE);
        }
        if (shortcutBtn != null) {
            shortcutBtn.setVisibility(url ? View.VISIBLE : View.GONE);
        }
        if (shortcutNote != null) {
            shortcutNote.setVisibility(url ? View.VISIBLE : View.GONE);
        }
    }


            // --------------------------- v6.0: full-screen overlay pages (generic)

    /** contentFrame par ek full-screen scrollable page kholta hai
     *  (v5.3.1 Icon Maker pattern, aam banaya hua). Header me title +
     *  ⬅ वापस; wapas dabane par onClose (agar diya ho) chalta hai. */
    private LinearLayout openPage(String title, final Runnable onClose) {
        closeOverlayPage();
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(PAGE_BG);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBackgroundColor(CARD_BG);
        header.setPadding(dp(8), dp(8), dp(14), dp(8));
        Button back = new Button(this);
        back.setText("⬅ Back");
        styleSmall(back);
        back.setOnClickListener(v -> closeOverlayPage());
        header.addView(back);
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(16.5f);
        t.setTextColor(DARK_TEXT);
        t.setTypeface(null, Typeface.BOLD);
        t.setPadding(dp(12), 0, 0, 0);
        header.addView(t);
        page.addView(header);
        View div = new View(this);
        div.setBackgroundColor(BORDER);
        page.addView(div, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(1)));

        ScrollView scroll = new ScrollView(this);
        LinearLayout col = tabColumn();
        scroll.addView(col);
        page.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        contentFrame.addView(page, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        overlayPage = page;
        page.setTag(onClose);
        return col;
    }

    private void closeOverlayPage() {
        if (overlayPage == null) return;
        View page = overlayPage;
        overlayPage = null;
        Object tag = page.getTag();
        contentFrame.removeView(page);
        if (tag instanceof Runnable) {
            try { ((Runnable) tag).run(); } catch (Exception ignored) { }
        }
    }

    // --------------------------------- All Features List page

    /** Settings ka "📋 All Features List" — poori sachchai ek page
     *  par: builder ke do kaam, generated app ka browser bar aur
     *  ⭐ panel, native bridge, aur imaandaar seemayein. */
    private void openFeaturesList() {
        LinearLayout col = openPage("📋 All Features List", null);

        col.addView(heading("1) 🛠️ Builder — 2 jobs", 16), lp(4));
        col.addView(bodyText(
                "1) Build an APK from single-file HTML or a website URL, on "
                + "the phone (no PC/server)\n"
                + "2) Set the Package ID from the app name, HTML <title> or "
                + "file name\n"
                + "Also: 🎨 Icon Maker (color, 13 patterns, text, Saved "
                + "Icons), 📄 HTMLs / 📦 APKs tabs, 🌙 Dark Mode, ❓ Help "
                + "Center, Auto Save toggles + auto-save folder.\n"
                + "🌐 SP Browser is included as a second app icon.\n"
                + "Features are not chosen here — they are inside each built "
                + "app (section 2)."));

        col.addView(heading("2) 📱 Inside each built app — browser bar + ⭐ panel", 16), lp(16));
        col.addView(bodyText(
                "Browser bar: ◀ back, ▶ forward, ↻ reload / ✖ stop, "
                + "address/search box and loading progress. Shown by default "
                + "in URL apps; enable it from the panel in HTML apps.\n"
                + "Tap the big '⭐' at the top-right for the Control Panel. "
                + "Everything below is in every app and changes LIVE:\n"
                + "🌙 Night Mode\n"
                + "⛶ Full Screen\n"
                + "📺 Background Play\n"
                + "🖼️ PiP Mode\n"
                + "🚫 Ad Block\n"
                + "👆 Swipe Gestures\n"
                + "🖥️ Desktop Mode\n"
                + "🌐 Browser Bar on/off\n"
                + "🤫 Browse History\n"
                + "🔒 App Lock — 4–6 digit PIN, stored hashed only\n"
                + "Downloads (http/https, blob, data) save to Downloads. "
                + "Failed page loads show a Retry page."));

        col.addView(heading("3) 🔌 Native bridge (SpWebOS)", 16), lp(16));
        col.addView(bodyText(
                "• SpWebOS.notify(title, body) — instant notification\n"
                + "• SpWebOS.scheduleNotify(seconds, title, body) — reminder, "
                + "even when the app is closed\n"
                + "• SpWebOS.keepAlive(true/false) — background keep-alive\n"
                + "• SpWebOS.toast(text) — small message"));

        col.addView(heading("4) ⚠️ Limits", 16), lp(16));
        col.addView(bodyText(
                "• 📺 Background Play is best-effort — the OS battery "
                + "manager can still stop the app under heavy pressure.\n"
                + "• 🖼️ PiP needs HTML5 fullscreen video; not every site "
                + "allows it.\n"
                + "• ⬇️ Streaming (blob/DASH) video, e.g. YouTube, cannot "
                + "be downloaded directly.\n"
                + "• 🧩 Chrome extensions cannot run in WebView.\n"
                + "• 🔒 A forgotten App Lock PIN cannot be recovered — "
                + "rebuild the app."));
    }

    /** Bundled asset maujood hai ya nahi (template APKs ke liye). */
    private boolean assetExists(String name) {
        try (InputStream in = getAssets().open(name)) {
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    // ---------------------------------------------------------- app name sources

    private static final Pattern TITLE_PATTERN =
            Pattern.compile("<title[^>]*>(.*?)</title>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    /** HTML ke <title> tag se app ka naam. Na mile to null. */
    static String titleFromHtml(byte[] html) {
        if (html == null) return null;
        String head = new String(html, 0, Math.min(html.length, 65536), StandardCharsets.UTF_8);
        Matcher m = TITLE_PATTERN.matcher(head);
        if (!m.find()) return null;
        String t = m.group(1)
                .replace("&nbsp;", " ")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&apos;", "'")
                .replace("&amp;", "&")
                .replaceAll("\\s+", " ")
                .trim();
        if (t.length() > 50) t = t.substring(0, 50).trim();
        return t.isEmpty() ? null : t;
    }

    /** File ke path/naam se saaf naam: folder, extension aur library ka
     *  timestamp suffix hata kar. Na bane to null. */
    static String fileBaseName(String name) {
        if (name == null) return null;
        String s = name;
        int cut = Math.max(s.lastIndexOf('/'), s.lastIndexOf(':'));
        if (cut >= 0) s = s.substring(cut + 1);
        s = s.replaceAll("(?i)\\.(html?|txt)$", "");
        s = s.replaceAll("_\\d{8}-\\d{6}$", ""); // library stamp
        s = s.replaceAll("[_]+", " ").trim();
        if (s.length() > 50) s = s.substring(0, 50).trim();
        return s.isEmpty() ? null : s;
    }

    /**
     * Is build ka final app naam aur uska source.
     * Priority: 1) user input  2) HTML <title>  3) file ka naam.
     * Kuch na mile to null (purana default "Web App").
     * @return {label, sourceText} ya null
     */
    private String[] effectiveName() {
        String typed = typedName();
        if (!typed.isEmpty()) return new String[]{typed, "your input"};
        String fromTitle = titleFromHtml(currentHtml());
        if (fromTitle != null) return new String[]{fromTitle, "HTML title"};
        String fromFile = fileBaseName(pickedName);
        if (fromFile != null) return new String[]{fromFile, "file name"};
        return null;
    }

    private void updatePackagePreview() {
        String[] eff = effectiveName();
        if (eff == null) {
            packagePreview.setText("Name: Web App (default)");
        } else {
            packagePreview.setText("App name (" + eff[1] + "): " + eff[0]
                    + "\nPackage ID: " + packageForName(eff[0]));
        }
    }

    // ---------------------------------------------------------- HTML library

    private File libraryDir() {
        File dir = new File(getFilesDir(), "html_library");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        return dir;
    }



    private void loadFromLibrary(File f) {
        try (InputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) baos.write(buf, 0, n);
            pickedHtml = baos.toByteArray();
            pickedName = f.getName();
            codeBox.setText("");
            updatePackagePreview();
            setStatus("Loaded: " + pickedName + " (" + pickedHtml.length
                    + " bytes)\nNow tap 'Build APK'.");
        } catch (Exception e) {
            setStatus("Could not read library file: " + e.getMessage());
        }
    }

    // ---------------------------------------------------------- Downloads output (v5.1)

    /** Downloads ke sub-folder ke liye app naam ki safai — bilkul
     *  packageForName wali (lowercase, sirf a-z0-9, max 30). Isse ek hi
     *  app ki files hamesha ek hi folder me jama hoti hain. */
    static String folderNameFor(String label) {
        String cleaned = (label == null ? "" : label).toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "");
        if (cleaned.length() > 30) cleaned = cleaned.substring(0, 30);
        if (cleaned.isEmpty()) cleaned = "app";
        return cleaned;
    }

    /** Build ke baad save hone wali ek file. */
    private static class OutputFile {
        final String name;
        final String mime;
        final byte[] data;   // ya data, ya srcFile — ek hi bhara hota hai
        final File srcFile;
        OutputFile(String name, String mime, byte[] data, File srcFile) {
            this.name = name;
            this.mime = mime;
            this.data = data;
            this.srcFile = srcFile;
        }
    }

    /**
     * Build ke baad ki files auto-save folder me likhta hai — Auto Save
     * toggles ke hisaab se: <AppName>.html, <AppName>.apk aur icon.png
     * (jo icon APK ke andar asal me laga hai, wahi nikalkar), har app ke
     * apne <AppName>/ sub-folder me. Chuna hua folder (SAF) ho to pehle
     * wahan; kuch bhi fail ho to bachi files default Downloads/SP WEB OS
     * me jaati hain aur summary me saaf likha aata hai. App ke andar
     * kuch save NAHI hota. Status ke liye summary text lautata hai.
     * Background thread se call hota hai.
     */
    private String saveOutputsToDownloads(byte[] html, File apk, String displayLabel) {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        boolean saveHtml = prefs.getBoolean(PREF_AUTO_SAVE_HTML, true);
        boolean saveApk = prefs.getBoolean(PREF_AUTO_SAVE_APK, true);
        boolean saveIcon = prefs.getBoolean(PREF_AUTO_SAVE_ICON, true);
        if (!saveHtml && !saveApk && !saveIcon) {
            return "\n📥 Auto Save is OFF — nothing was saved.";
        }
        String folder = folderNameFor(displayLabel);
        List<OutputFile> outputs = new ArrayList<>();
        if (saveHtml && html != null) { // URL apps ke paas HTML hota hi nahi
            outputs.add(new OutputFile(folder + ".html", "text/html", html, null));
        }
        if (saveApk) {
            outputs.add(new OutputFile(folder + ".apk",
                    "application/vnd.android.package-archive", null, apk));
        }
        if (saveIcon) {
            byte[] icon = ApkMaker.extractIconPng(apk);
            if (icon != null) {
                outputs.add(new OutputFile("icon.png", "image/png", icon, null));
            }
        }

        List<String> savedChosen = new ArrayList<>();
        List<String> savedDownloads = new ArrayList<>();
        List<String> failed = new ArrayList<>();
        List<OutputFile> pending = new ArrayList<>(outputs);

        Uri tree = chosenSaveFolderUri();
        String chosenLabel = tree != null ? chosenSaveFolderLabel() : null;
        boolean chosenFailed = false;
        if (tree != null) {
            try {
                Uri appDir = ensureSafSubfolder(tree, folder);
                if (appDir == null) throw new Exception("could not create folder");
                List<OutputFile> stillPending = new ArrayList<>();
                for (OutputFile o : pending) {
                    if (writeSafFile(tree, appDir, o.name, o.mime, o.data, o.srcFile)) {
                        savedChosen.add(o.name);
                    } else {
                        chosenFailed = true;
                        stillPending.add(o);
                    }
                }
                pending = stillPending;
            } catch (Exception e) {
                chosenFailed = true;
            }
        }
        // Default path — ya chuna folder fail ho to fallback.
        for (OutputFile o : pending) {
            if (writeToDownloads(folder, o.name, o.mime, o.data, o.srcFile)) {
                savedDownloads.add(o.name);
            } else {
                failed.add(o.name);
            }
        }

        StringBuilder sb = new StringBuilder();
        if (!savedChosen.isEmpty()) {
            sb.append("\n📥 Saved to ").append(chosenLabel).append("/").append(folder)
                    .append("/ : ").append(joinStrings(savedChosen));
        }
        if (!savedDownloads.isEmpty()) {
            if (tree != null && chosenFailed) {
                sb.append("\n⚠️ Chosen folder unavailable — saved to Downloads/SP WEB OS/");
            } else {
                sb.append("\n📥 Saved to Downloads/SP WEB OS/");
            }
            sb.append(folder).append("/ : ").append(joinStrings(savedDownloads));
        }
        if (!failed.isEmpty()) {
            sb.append("\n⚠️ Could not save: ").append(joinStrings(failed))
                    .append(" (check storage permission)");
        }
        return sb.toString();
    }

    private static String joinStrings(List<String> xs) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < xs.size(); i++) {
            if (i > 0) b.append(", ");
            b.append(xs.get(i));
        }
        return b.toString();
    }

    /** Chune hue folder ke andar <folder> sub-folder dhundhta hai, na
     *  mile to banata hai. Uska document Uri lautata hai (null = fail). */
    private Uri ensureSafSubfolder(Uri tree, String folder) throws Exception {
        String rootId = DocumentsContract.getTreeDocumentId(tree);
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, rootId);
        Cursor c = null;
        try {
            c = getContentResolver().query(children, new String[]{
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE}, null, null, null);
            if (c != null) {
                while (c.moveToNext()) {
                    if (folder.equals(c.getString(1))
                            && DocumentsContract.Document.MIME_TYPE_DIR.equals(c.getString(2))) {
                        return DocumentsContract.buildDocumentUriUsingTree(
                                tree, c.getString(0));
                    }
                }
            }
        } finally {
            if (c != null) c.close();
        }
        Uri rootDoc = DocumentsContract.buildDocumentUriUsingTree(tree, rootId);
        return DocumentsContract.createDocument(getContentResolver(), rootDoc,
                DocumentsContract.Document.MIME_TYPE_DIR, folder);
    }

    /** Ek file chune hue folder ke app sub-folder me likhta hai. Same
     *  naam wali purani file pehle hat ti hai (replace — duplicate
     *  "(1)" wali files nahi banti). Fail ho to false, caller Downloads
     *  par fallback karta hai. */
    private boolean writeSafFile(Uri tree, Uri appDir, String fileName, String mime,
                                 byte[] data, File srcFile) {
        Uri created = null;
        try {
            String appDocId = DocumentsContract.getDocumentId(appDir);
            Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(
                    tree, appDocId);
            Cursor c = null;
            try {
                c = getContentResolver().query(children, new String[]{
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null);
                if (c != null) {
                    while (c.moveToNext()) {
                        if (fileName.equals(c.getString(1))) {
                            Uri old = DocumentsContract.buildDocumentUriUsingTree(
                                    tree, c.getString(0));
                            if (!DocumentsContract.deleteDocument(
                                    getContentResolver(), old)) {
                                return false;
                            }
                        }
                    }
                }
            } finally {
                if (c != null) c.close();
            }
            created = DocumentsContract.createDocument(
                    getContentResolver(), appDir, mime, fileName);
            if (created == null) return false;
            try (OutputStream out = getContentResolver().openOutputStream(created, "w")) {
                if (out == null) throw new Exception("could not open file");
                writeBytesOrFile(out, data, srcFile);
            }
            return true;
        } catch (Exception e) {
            if (created != null) {
                try {
                    DocumentsContract.deleteDocument(getContentResolver(), created);
                } catch (Exception ignored) { }
            }
            return false;
        }
    }

    /** Ek file Downloads/SP WEB OS/<folder>/ me likhta hai. API 29+ par
     *  MediaStore (purani same-naam wali entry pehle hatakar, taaki
     *  duplicate "(1)" wali files na banein), API 26-28 par seedhi file. */
    private boolean writeToDownloads(String folder, String fileName, String mime,
                                     byte[] data, File srcFile) {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                String relPath = Environment.DIRECTORY_DOWNLOADS + "/SP WEB OS/" + folder;
                deleteExistingDownload(relPath + "/", fileName);
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.Downloads.DISPLAY_NAME, fileName);
                cv.put(MediaStore.Downloads.MIME_TYPE, mime);
                cv.put(MediaStore.Downloads.RELATIVE_PATH, relPath);
                cv.put(MediaStore.Downloads.IS_PENDING, 1);
                Uri uri = getContentResolver().insert(
                        MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                if (uri == null) return false;
                try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                    if (out == null) {
                        try { getContentResolver().delete(uri, null, null); }
                        catch (Exception ignored) { }
                        return false;
                    }
                    writeBytesOrFile(out, data, srcFile);
                } catch (Exception e) {
                    try { getContentResolver().delete(uri, null, null); }
                    catch (Exception ignored) { }
                    return false;
                }
                ContentValues done = new ContentValues();
                done.put(MediaStore.Downloads.IS_PENDING, 0);
                getContentResolver().update(uri, done, null, null);
                return true;
            }
            // API 26-28: seedhi file (WRITE_EXTERNAL_STORAGE chahiye)
            if (checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    != PackageManager.PERMISSION_GRANTED) {
                runOnUiThread(() -> requestPermissions(
                        new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE},
                        REQ_WRITE_PERM));
                return false;
            }
            File dir = new File(Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS), "SP WEB OS/" + folder);
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
            File dest = new File(dir, fileName);
            try (OutputStream out = new FileOutputStream(dest)) {
                writeBytesOrFile(out, data, srcFile);
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** Same folder + same naam wali purani MediaStore entry hatata hai,
     *  taaki nayi file usi naam se bane (duplicate "(1)" na bane). */
    private void deleteExistingDownload(String relPathWithSlash, String fileName) {
        Cursor c = null;
        try {
            Uri coll = MediaStore.Downloads.EXTERNAL_CONTENT_URI;
            String sel = MediaStore.Downloads.RELATIVE_PATH + "=? AND "
                    + MediaStore.Downloads.DISPLAY_NAME + "=?";
            c = getContentResolver().query(coll,
                    new String[]{MediaStore.Downloads._ID}, sel,
                    new String[]{relPathWithSlash, fileName}, null);
            if (c != null) {
                int idI = c.getColumnIndexOrThrow(MediaStore.Downloads._ID);
                while (c.moveToNext()) {
                    try {
                        getContentResolver().delete(
                                ContentUris.withAppendedId(coll, c.getLong(idI)), null, null);
                    } catch (Exception ignored) { }
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
    }

    private static void writeBytesOrFile(OutputStream out, byte[] data, File srcFile)
            throws Exception {
        if (data != null) {
            out.write(data);
            return;
        }
        try (InputStream in = new FileInputStream(srcFile)) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
        }
    }

    // ---------------------------------------------------------- custom app icon

    /** Working icon sirf cache me rehta hai (v5.1: app ke andar kuch
     *  permanent save nahi hota). Build ke baad asal icon APK se nikaal
     *  kar Downloads me icon.png ki tarah save ho jata hai. */
    private File customIconFile() {
        return new File(getCacheDir(), "custom_icon.png");
    }

    private void refreshIconPreview() {
        if (iconPreview == null || iconStatus == null) return;
        File f = customIconFile();
        Bitmap bmp = f.exists() ? BitmapFactory.decodeFile(f.getAbsolutePath()) : null;
        if (bmp != null) {
            iconPreview.setImageBitmap(bmp);
            iconStatus.setText("Custom icon \u2713");
        } else {
            iconPreview.setImageBitmap(null);
            iconStatus.setText("Default icon");
        }
    }

    /** Icon Maker (assets/icon_maker.html) — v5.3.1 HOTFIX: ab yeh koi
     *  dialog NAHI hai; activity ke andar ek FULL-SCREEN PAGE hai.
     *
     *  Kyun: v5.2 me designer WebView dialog ke andar height 0 + weight 1
     *  par sikud gaya tha (sirf neeche wali button row dikhti thi).
     *  v5.3 me dialog window ko show() ke baad ~85% height di gayi, lekin
     *  user ke Infinix (Android 12 Go) par woh ilaaj bhi kaam nahi kiya —
     *  device par wahi symptom wapas aaya. Isliye ab dialog-measurement
     *  ki koi aur variation NAHI: page ko activity ke content frame me
     *  MATCH_PARENT x MATCH_PARENT joda jata hai. Activity-level layout
     *  ki height pakki (definite) hoti hai, isliye weight-1 WebView ko
     *  asli height milti hi hai — designer ab chhup hi nahi sakta.
     *
     *  Page ki banawat (upar se neeche): header row (title + "⬅ वापस"),
     *  designer WebView (weight 1), aur purani wali neeche ki button row
     *  (Saved Icons picker + "✖ बंद करो"). Page ke neeche Home tab waisa
     *  ka waisa rehta hai — page band hote hi wohi dikhta hai. */
    private void openIconMaker() {
        closeIconMaker(); // pehle se khula ho to use band karke fresh banao

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(PAGE_BG);
        page.setPadding(dp(16), dp(16), dp(16), dp(16));
        // Page content frame ko poora dhakta hai; khaali jagah ke tap
        // neeche wale tab content tak na jayein, isliye clickable.
        page.setClickable(true);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(heading("🎨 App Icon", 20),
                new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Button backBtn = new Button(this);
        backBtn.setText("⬅ Back");
        styleSmall(backBtn);
        backBtn.setTextColor(PINK_TEXT);
        backBtn.setOnClickListener(v -> closeIconMaker());
        header.addView(backBtn);
        page.addView(header, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        WebView wv = new WebView(this);
        WebSettings ws = wv.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        wv.addJavascriptInterface(new IconBridge(), "IconBridge");
        // Keyboard ke liye (v5.1 wala sabak): WebView ko touch focus
        // milna chahiye, warna andar tap karne par keyboard nahi khulta.
        wv.setFocusable(true);
        wv.setFocusableInTouchMode(true);
        wv.loadUrl("file:///android_asset/icon_maker.html");
        LinearLayout.LayoutParams wvLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        wvLp.topMargin = dp(10);
        page.addView(wv, wvLp);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setPadding(0, dp(10), 0, 0);
        Button savedBtn = new Button(this);
        savedBtn.setText("🖼️ Saved Icons");
        styleSmall(savedBtn);
        savedBtn.setTextColor(PINK_TEXT);
        Button closeBtn = new Button(this);
        closeBtn.setText("✖ Close");
        styleSmall(closeBtn);
        btnRow.addView(savedBtn, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams half2 = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        half2.leftMargin = dp(8);
        btnRow.addView(closeBtn, half2);
        page.addView(btnRow, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        savedBtn.setOnClickListener(v -> showSavedIconsPicker());
        closeBtn.setOnClickListener(v -> closeIconMaker());

        iconMakerPage = page;
        iconMakerWebView = wv;
        contentFrame.addView(page, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        wv.requestFocus();
        wv.requestFocusFromTouch();
    }

    /** Icon Maker page band karta hai: WebView saaf karke page view
     *  content frame se hata deta hai — neeche Home tab waisa ka waisa
     *  dikhne lagta hai — aur icon preview tazaa kar deta hai. Page
     *  khula hi na ho to kuch nahi hota. */
    private void closeIconMaker() {
        if (iconMakerPage == null) return;
        if (iconMakerWebView != null) {
            iconMakerWebView.stopLoading();
            iconMakerWebView.destroy();
            iconMakerWebView = null;
        }
        contentFrame.removeView(iconMakerPage);
        iconMakerPage = null;
        refreshIconPreview();
    }

    /** icon_maker.html ka JavaScript bridge: design kiya hua icon save/clear. */
    public class IconBridge {
        @JavascriptInterface
        public void saveIcon(String dataUrl) {
            try {
                int comma = dataUrl.indexOf(',');
                byte[] bytes = android.util.Base64.decode(
                        dataUrl.substring(comma + 1), android.util.Base64.DEFAULT);
                try (OutputStream out = new FileOutputStream(customIconFile())) {
                    out.write(bytes);
                }
                runOnUiThread(() -> {
                    Toast.makeText(MainActivity.this,
                            "\uD83C\uDFA8 Icon saved \u2713", Toast.LENGTH_SHORT).show();
                    refreshIconPreview();
                });
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(MainActivity.this,
                        "Could not save icon: " + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        }

        @JavascriptInterface
        public void clearIcon() {
            //noinspection ResultOfMethodCallIgnored
            customIconFile().delete();
            runOnUiThread(() -> {
                Toast.makeText(MainActivity.this,
                        "\u21A9 Default icon will be used", Toast.LENGTH_SHORT).show();
                refreshIconPreview();
            });
        }
    }


    // ------------------------------------------------------ saved icons picker

    /** Downloads/SP WEB OS/<AppName>/icon.png ka ek record. */
    private static class SavedIconItem {
        String appName;   // sub-folder ka naam (khali = seedha SP WEB OS folder)
        long size;
        Uri uri;          // API 29+ MediaStore, ya SAF document
        File local;       // API 26-28 direct file
        boolean saf;      // chune hue auto-save folder se aaya hai
    }

    /** Downloads ke app-folders se saare saved icon.png ikatthe karta hai.
     *  HTMLs/APKs tabs wala hi tareeka: API 29+ MediaStore, purane Android
     *  par folder walk. Har jagah try/catch — picker kabhi crash nahi hota. */
    private List<SavedIconItem> querySavedIcons() {
        List<SavedIconItem> out = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 29) {
            Cursor c = null;
            try {
                Uri coll = MediaStore.Downloads.EXTERNAL_CONTENT_URI;
                String[] proj = {
                        MediaStore.Downloads._ID,
                        MediaStore.Downloads.DISPLAY_NAME,
                        MediaStore.Downloads.SIZE,
                        MediaStore.Downloads.RELATIVE_PATH
                };
                String sel = MediaStore.Downloads.RELATIVE_PATH + " LIKE ?";
                String[] args = {Environment.DIRECTORY_DOWNLOADS + "/SP WEB OS%"};
                c = getContentResolver().query(coll, proj, sel, args,
                        MediaStore.Downloads.DATE_MODIFIED + " DESC");
                if (c != null) {
                    int idI = c.getColumnIndexOrThrow(MediaStore.Downloads._ID);
                    int nameI = c.getColumnIndexOrThrow(MediaStore.Downloads.DISPLAY_NAME);
                    int sizeI = c.getColumnIndexOrThrow(MediaStore.Downloads.SIZE);
                    int relI = c.getColumnIndexOrThrow(MediaStore.Downloads.RELATIVE_PATH);
                    while (c.moveToNext()) {
                        String nm = c.getString(nameI);
                        if (nm == null || !nm.equalsIgnoreCase("icon.png")) continue;
                        SavedIconItem it = new SavedIconItem();
                        it.appName = appFolderFromRelativePath(c.getString(relI));
                        it.size = c.getLong(sizeI);
                        it.uri = ContentUris.withAppendedId(coll, c.getLong(idI));
                        out.add(it);
                    }
                }
            } catch (Exception ignored) {
                // Folder na mile / permission na ho — khaali list hi sahi.
            } finally {
                if (c != null) c.close();
            }
        } else {
            try {
                File base = new File(Environment.getExternalStoragePublicDirectory(
                        Environment.DIRECTORY_DOWNLOADS), "SP WEB OS");
                collectSavedIcons(base, "", out);
            } catch (Exception ignored) { }
        }
        // Chune hue auto-save folder (SAF) ke icon merge karo —
        // duplicate (app + size) dobara nahi aata.
        try {
            Set<String> seen = new HashSet<>();
            for (SavedIconItem it : out) {
                seen.add((it.appName + "|" + it.size).toLowerCase(Locale.ROOT));
            }
            for (SafEntry e : scanSafFolder()) {
                if (!e.fileName.equalsIgnoreCase("icon.png")) continue;
                String key = (e.appName + "|" + e.size).toLowerCase(Locale.ROOT);
                if (!seen.add(key)) continue;
                SavedIconItem it = new SavedIconItem();
                it.appName = e.appName;
                it.size = e.size;
                it.uri = e.uri;
                it.saf = true;
                out.add(it);
            }
        } catch (Exception ignored) { }
        return out;
    }

    /** API 26-28: SP WEB OS folder aur uske app sub-folders me icon.png
     *  dhoondhta hai (ek level gehra). */
    private void collectSavedIcons(File dir, String appName, List<SavedIconItem> out) {
        File[] fs = dir.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            if (f.isDirectory()) {
                if (appName.isEmpty()) collectSavedIcons(f, f.getName(), out);
            } else if (f.getName().equalsIgnoreCase("icon.png")) {
                SavedIconItem it = new SavedIconItem();
                it.appName = appName;
                it.size = f.length();
                it.local = f;
                out.add(it);
            }
        }
    }

    private byte[] readSavedIconBytes(SavedIconItem it) throws Exception {
        InputStream raw = it.uri != null
                ? getContentResolver().openInputStream(it.uri)
                : new FileInputStream(it.local);
        if (raw == null) throw new Exception("could not open file");
        try (InputStream in = raw) {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) baos.write(buf, 0, n);
            return baos.toByteArray();
        }
    }

    /** Saved Icons picker kholta hai: Downloads me bane hue apps ke
     *  icon.png ki list. Kisi icon par tap = wohi is build ka custom
     *  icon ban jata hai (cache wali file me jaakar). */
    private void showSavedIconsPicker() {
        final LinearLayout listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(listBox);
        final AlertDialog picker = new AlertDialog.Builder(this)
                .setTitle("🖼️ Saved Icons")
                .setView(scroll)
                .setNegativeButton("✖ Close", null)
                .create();
        fillSavedIconsList(listBox, picker);
        picker.show();
    }

    private void fillSavedIconsList(final LinearLayout listBox,
                                    final Dialog picker) {
        try {
            listBox.removeAllViews();
            List<SavedIconItem> icons = querySavedIcons();
            if (icons.isEmpty()) {
                TextView empty = bodyText("No saved icons yet.");
                empty.setPadding(dp(16), dp(16), dp(16), dp(16));
                listBox.addView(empty);
                return;
            }
            for (final SavedIconItem it : icons) {
                listBox.addView(savedIconRow(it, picker, listBox), lp(6));
            }
        } catch (Exception e) {
            try {
                TextView err = bodyText("Could not load icons: " + e.getMessage());
                err.setPadding(dp(16), dp(16), dp(16), dp(16));
                listBox.addView(err);
            } catch (Exception ignored) { }
        }
    }

    private LinearLayout savedIconRow(final SavedIconItem it, final Dialog picker,
                                      final LinearLayout listBox) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(roundedBg(CARD_BG, 10, BORDER));
        row.setPadding(dp(10), dp(8), dp(10), dp(8));

        ImageView thumb = new ImageView(this);
        try {
            byte[] bytes = readSavedIconBytes(it);
            Bitmap bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
            if (bmp != null) {
                if (bmp.getWidth() > 96 || bmp.getHeight() > 96) {
                    bmp = Bitmap.createScaledBitmap(bmp, 96, 96, true);
                }
                thumb.setImageBitmap(bmp);
            }
        } catch (Exception ignored) { }
        row.addView(thumb, new LinearLayout.LayoutParams(dp(52), dp(52)));

        TextView name = new TextView(this);
        name.setText(it.appName.isEmpty() ? "SP WEB OS" : it.appName);
        name.setTextSize(15);
        name.setTextColor(DARK_TEXT);
        name.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        np.leftMargin = dp(10);
        row.addView(name, np);

        Button del = new Button(this);
        del.setText("🗑");
        styleSmall(del);
        del.setOnClickListener(v ->
                confirmDeleteSavedIcon(it, listBox, picker));
        row.addView(del);

        row.setOnClickListener(v -> useSavedIcon(it, picker));
        row.setOnLongClickListener(v -> {
            confirmDeleteSavedIcon(it, listBox, picker);
            return true;
        });
        return row;
    }

    /** Chuna hua saved icon cache wali custom-icon file me daal deta hai;
     *  phir picker band, Icon Maker page band, Home par wapas — aur
     *  preview tazaa (closeIconMaker khud bhi kar deta hai). */
    private void useSavedIcon(SavedIconItem it, Dialog picker) {
        try {
            byte[] bytes = readSavedIconBytes(it);
            try (OutputStream out = new FileOutputStream(customIconFile())) {
                out.write(bytes);
            }
            refreshIconPreview();
            Toast.makeText(this, "🎨 Icon selected: "
                    + (it.appName.isEmpty() ? "SP WEB OS" : it.appName),
                    Toast.LENGTH_SHORT).show();
            if (picker != null) picker.dismiss();
            closeIconMaker();
        } catch (Exception e) {
            Toast.makeText(this, "Could not load icon: " + e.getMessage(),
                    Toast.LENGTH_LONG).show();
        }
    }

    private void confirmDeleteSavedIcon(final SavedIconItem it,
                                        final LinearLayout listBox,
                                        final Dialog picker) {
        new AlertDialog.Builder(this)
                .setTitle("🗑️ Delete icon?")
                .setMessage((it.appName.isEmpty() ? "SP WEB OS" : it.appName)
                        + "\nThis removes the saved icon.png. Built APKs are not affected.")
                .setPositiveButton("Delete", (dialog, which) -> {
                    boolean gone = false;
                    if (it.saf && it.uri != null) {
                        gone = deleteSafDocument(it.uri);
                    } else if (it.uri != null) {
                        try {
                            gone = getContentResolver().delete(it.uri, null, null) > 0;
                        } catch (RecoverableSecurityException e) {
                            // System ka permission dialog khulega; is beech
                            // picker band kar do taaki purani list na dikhe.
                            if (picker != null) picker.dismiss();
                            try {
                                startIntentSenderForResult(
                                        e.getUserAction().getActionIntent().getIntentSender(),
                                        REQ_APK_DELETE, null, 0, 0, 0);
                            } catch (Exception e2) {
                                Toast.makeText(this, "Use the Files app to delete",
                                        Toast.LENGTH_LONG).show();
                            }
                            return;
                        } catch (Exception e) {
                            Toast.makeText(this, "Delete failed: " + e.getMessage(),
                                    Toast.LENGTH_LONG).show();
                            return;
                        }
                    } else if (it.local != null) {
                        //noinspection ResultOfMethodCallIgnored
                        gone = it.local.delete();
                    }
                    Toast.makeText(this, gone ? "Deleted 🗑️" : "Delete failed",
                            Toast.LENGTH_SHORT).show();
                    fillSavedIconsList(listBox, picker);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private byte[] readCustomIcon() {
        File f = customIconFile();
        if (!f.exists()) return null;
        try (InputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) baos.write(buf, 0, n);
            return baos.toByteArray();
        } catch (Exception e) {
            return null;
        }
    }

    // ---------------------------------------------------------- pick / build / install

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_APK_DELETE) {
            // MediaStore delete/rename ka system permission dialog wapas
            // aaya — user ne haan kaha ho to badlav ho gaya hoga; dono
            // lists tazaa kar do (APKs + HTMLs, jo bhi tha).
            refreshApkList();
            refreshHtmlList();
            return;
        }
        if (requestCode == REQ_PICK_SAVE_FOLDER) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                Uri tree = data.getData();
                try {
                    getContentResolver().takePersistableUriPermission(tree,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION
                                    | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                    getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                            .putString(PREF_SAVE_FOLDER_URI, tree.toString()).apply();
                    refreshSaveFolderRow();
                    Toast.makeText(this, "Auto-save folder: " + chosenSaveFolderLabel(),
                            Toast.LENGTH_LONG).show();
                } catch (Exception e) {
                    Toast.makeText(this, "Could not use that folder: " + e.getMessage(),
                            Toast.LENGTH_LONG).show();
                }
            }
            return;
        }
        if (requestCode == REQ_PICK_HTML && resultCode == RESULT_OK && data != null) {
            Uri uri = data.getData();
            if (uri == null) return;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) != -1) baos.write(buf, 0, n);
                pickedHtml = baos.toByteArray();
                pickedName = uri.getLastPathSegment();
                updatePackagePreview();
                setStatus("Loaded: " + pickedName + " (" + pickedHtml.length + " bytes)\nNow tap 'Build APK'.");
            } catch (Exception e) {
                setStatus("Could not read file: " + e.getMessage());
            }
        }
    }

    private void setStatus(String s) {
        runOnUiThread(() -> status.setText(s));
    }

    private byte[] currentHtml() {
        String typed = codeBox.getText().toString().trim();
        if (!typed.isEmpty()) return typed.getBytes(StandardCharsets.UTF_8);
        return pickedHtml;
    }

    private void build() {
        final boolean isUrl = "url".equals(appType);
        final byte[] html;
        final String urlText;
        if (isUrl) {
            String u = urlBox.getText().toString().trim();
            if (u.isEmpty()) {
                Toast.makeText(this, "Enter the website URL first", Toast.LENGTH_LONG).show();
                return;
            }
            if (!u.startsWith("http://") && !u.startsWith("https://")) u = "https://" + u;
            urlText = u;
            html = null;
        } else {
            html = currentHtml();
            if (html == null || html.length == 0) {
                Toast.makeText(this, "Choose an HTML file or paste code first",
                        Toast.LENGTH_LONG).show();
                return;
            }
            urlText = null;
        }
        String[] eff = effectiveName();
        final String label = eff == null ? null : eff[0];
        final String pkg = eff == null ? null : packageForName(eff[0]);
        final String nameSource = eff == null ? "default" : eff[1];
        final byte[] iconBytes = readCustomIcon();

        // Ek hi template (v5.3): CI wala template.apk.
        if (!assetExists("template.apk")) {
            setStatus("❌ Template (template.apk) missing in this build.\n"
                    + "Install the latest SP WEB OS and try again.");
            return;
        }

        setStatus("Building APK... ⏳");
        installBtn.setEnabled(false);
        new Thread(() -> {
            try {
                Map<String, byte[]> swaps = new HashMap<>();

                // config.json — HAR build me jaata hai, isme SIRF
                // type (+ URL type par url) hai. Features aur App
                // Lock har generated app ke andar ⭐ panel se LIVE
                // badalte hain — template apne samaan defaults (Ad
                // Block / Gestures / History ON, browser bar URL
                // apps me ON, baaki OFF) khud seed karta hai.
                JSONObject cfg = new JSONObject();
                cfg.put("type", isUrl ? "url" : "html");
                if (isUrl) cfg.put("url", urlText);
                swaps.put("assets/config.json",
                        cfg.toString().getBytes(StandardCharsets.UTF_8));

                // index.html: HTML type par user ka page; URL type par
                // chhota redirect page (asal load config ke URL se hota
                // hai — ye sirf placeholder/safety hai).
                swaps.put("assets/index.html", isUrl ? redirectHtml(urlText) : html);

                builtApk = ApkMaker.buildApk(this, "template.apk", swaps, label, pkg, iconBytes);
                builtLabel = label == null ? "Web App" : label;
                builtPackage = pkg == null ? ApkPatcher.OLD_PACKAGE : pkg;
                // URL apps ke liye Downloads me redirect wala .html
                // save hota hai, taaki per-app folder poora rahe.
                String saved = saveOutputsToDownloads(
                        isUrl ? redirectHtml(urlText) : html, builtApk, builtLabel);
                setStatus("✅ APK ready!\nApp: " + builtLabel + " (name: " + nameSource + ")"
                        + "\nType: " + (isUrl ? "🌐 URL — " + urlText : "📄 HTML")
                        + "\n(Features: ⭐ panel inside the app)"
                        + "\nPackage: " + builtPackage
                        + saved
                        + (iconBytes != null ? "\n🎨 Custom icon applied." : "")
                        + "\nNow tap 'Install'.");
                runOnUiThread(() -> installBtn.setEnabled(true));
            } catch (Exception e) {
                setStatus("❌ Build failed: " + e.getClass().getSimpleName() + ": " + e.getMessage()
                        + "\n(Tip: clear the name and try again — default mode always works.)");
            }
        }).start();
    }

    /** URL apps ke liye chhota redirect page — Downloads me
     *  <AppName>.html bankar save hota hai (aur APK ke andar
     *  placeholder bhi rehta hai; asal kaam config.json ke URL ka hai). */
    private static byte[] redirectHtml(String url) {
        String esc = url.replace("&", "&amp;").replace("\"", "&quot;");
        String page = "<!DOCTYPE html>\n<html><head><meta charset=\"utf-8\">"
                + "<meta http-equiv=\"refresh\" content=\"0; url=" + esc + "\">"
                + "<title>" + esc + "</title></head><body>"
                + "<p>Opening: <a href=\"" + esc + "\">" + esc + "</a></p>"
                + "</body></html>";
        return page.getBytes(StandardCharsets.UTF_8);
    }

    private void install() {
        if (builtApk == null || !builtApk.exists()) return;
        if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
            Toast.makeText(this, "Allow 'install unknown apps' for this app first", Toast.LENGTH_LONG).show();
            startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + getPackageName())));
            return;
        }
        try {
            PackageInstaller pi = getPackageManager().getPackageInstaller();
            PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
                    PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            int sessionId = pi.createSession(params);
            PackageInstaller.Session session = pi.openSession(sessionId);
            try (InputStream in = new FileInputStream(builtApk);
                 OutputStream out = session.openWrite("app", 0, builtApk.length())) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
                session.fsync(out);
            }
            Intent intent = new Intent(this, MainActivity.class).setAction(INSTALL_ACTION);
            int flags = android.app.PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 31) flags |= android.app.PendingIntent.FLAG_MUTABLE;
            android.app.PendingIntent sender = android.app.PendingIntent.getActivity(this, 7, intent, flags);
            session.commit(sender.getIntentSender());
            session.close();
            setStatus("Opening installer... 📲");
        } catch (Exception e) {
            setStatus("❌ Install could not start: " + e.getMessage()
                    + "\nThe APK is also in the '📦 APKs' tab (if Auto Save APKs is ON).");
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (intent != null && INSTALL_ACTION.equals(intent.getAction())) {
            int st = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -99);
            if (st == PackageInstaller.STATUS_SUCCESS) {
                setStatus("🎉 '" + (builtLabel == null ? "Web App" : builtLabel)
                        + "' installed! Check your home screen.");
            } else if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirm != null) startActivity(confirm);
            } else {
                String msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
                setStatus("Install status: " + st + (msg != null ? " — " + msg : ""));
            }
        }
    }
}
