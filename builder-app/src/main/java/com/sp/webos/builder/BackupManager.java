package com.sp.webos.builder;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.webkit.CookieManager;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Backup export/import (v6.5.0). Ek zip file, andar manifest.json aur
 * chuni hui categories. Builder Settings aur SP Browser menu, dono
 * jagah se yahi ek implementation chalti hai.
 *
 * Categories:
 *  - settings:  Builder prefs (dark mode, auto-save, folder, app type)
 *               + Browser prefs (desktop/night/ad-block/tab bar/redirect/zoom)
 *  - bookmarks: sp_browser "bookmarks"
 *  - history:   sp_browser "history" + "session" (open tabs)
 *  - downloads: sp_browser "downloads" list
 *  - builder:   files/html_library/** + cache/custom_icon.png
 *  - cookies:   login data — history/bookmarks/open-tab URLs ke cookies.
 *               Session cookies expire ho sakti hain, guarantee nahi.
 *  - webdata:   poora app_webview folder (localStorage/IndexedDB/cache).
 *               Experimental — restore ke baad app restart zaroori hai.
 *
 * Dhyaan: backup file me login cookies saaf text me hote hain. File ko
 * private rakho, kisi ko bhejo mat. UI me ye note dikhta hai.
 */
final class BackupManager {

    static final int REQ_EXPORT = 6501;
    static final int REQ_IMPORT = 6502;

    private static final String BUILDER_PREFS = "sp_web_os_prefs";
    private static final String BROWSER_PREFS = "sp_browser";

    private static final String[] KEYS = {
            "settings", "bookmarks", "history", "downloads",
            "builder", "cookies", "webdata"
    };
    private static final String[] LABELS = {
            "Settings (Builder + Browser)",
            "Bookmarks",
            "History & open tabs",
            "Downloads list",
            "Builder data (HTML library, custom icon)",
            "Login data (cookies)",
            "Web data — experimental (site storage & cache)"
    };

    // Ek samay par ek hi export/import chalta hai (dialog se chuna hua).
    private static List<String> pendingExport;
    private static File pendingImportFile;
    private static List<String> pendingImportCategories;

    private BackupManager() { }

    // ------------------------------------------------------------- entry

    static void showExportDialog(final Activity act) {
        final boolean[] checked = new boolean[KEYS.length];
        for (int i = 0; i < checked.length; i++) checked[i] = i < 5;
        new AlertDialog.Builder(act)
                .setTitle("Export backup")
                .setMessage("Choose what to include. The backup is a zip "
                        + "file you save where you like.\n\n"
                        + "Note: login cookies are stored as plain text "
                        + "in the backup. Keep the file private.")
                .setMultiChoiceItems(LABELS, checked,
                        (d, which, isChecked) -> checked[which] = isChecked)
                .setPositiveButton("Export", (d, w) -> {
                    List<String> cats = new ArrayList<>();
                    for (int i = 0; i < KEYS.length; i++) {
                        if (checked[i]) cats.add(KEYS[i]);
                    }
                    if (cats.isEmpty()) {
                        toast(act, "Nothing selected");
                        return;
                    }
                    pendingExport = cats;
                    String name = "sp-web-os-backup-"
                            + new SimpleDateFormat("yyyyMMdd-HHmm",
                                    Locale.ROOT).format(new Date())
                            + ".zip";
                    Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("application/zip");
                    i.putExtra(Intent.EXTRA_TITLE, name);
                    try {
                        act.startActivityForResult(i, REQ_EXPORT);
                    } catch (Exception e) {
                        toast(act, "Could not open file picker: "
                                + e.getMessage());
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    static void showImportPicker(final Activity act) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                "application/zip", "application/octet-stream"});
        try {
            act.startActivityForResult(i, REQ_IMPORT);
        } catch (Exception e) {
            toast(act, "Could not open file picker: " + e.getMessage());
        }
    }

    /** Dono activities ke onActivityResult se call hota hai.
     *  onRestored import ke baad UI refresh ke liye (recreate). */
    static boolean handleResult(final Activity act, int requestCode,
                                int resultCode, Intent data,
                                final Runnable onRestored) {
        if (requestCode == REQ_EXPORT) {
            if (resultCode == Activity.RESULT_OK && data != null
                    && data.getData() != null && pendingExport != null) {
                doExport(act, data.getData(), pendingExport);
            }
            pendingExport = null;
            return true;
        }
        if (requestCode == REQ_IMPORT) {
            if (resultCode == Activity.RESULT_OK && data != null
                    && data.getData() != null) {
                prepareImport(act, data.getData(), onRestored);
            }
            return true;
        }
        return false;
    }

    // ------------------------------------------------------------ export

    private static void doExport(final Activity act, final Uri dest,
                                 final List<String> cats) {
        // Cookies UI thread par pehle nikaal lo (CookieManager).
        final JSONArray cookies = cats.contains("cookies")
                ? collectCookies(act) : null;
        final AlertDialog progress = progressDialog(act, "Exporting backup…");
        new Thread(() -> {
            String error = null;
            try (OutputStream os = act.getContentResolver()
                    .openOutputStream(dest, "wt");
                 ZipOutputStream zip = new ZipOutputStream(os)) {
                if (os == null) throw new Exception("Could not open file");
                JSONObject manifest = new JSONObject();
                manifest.put("app", "SP WEB OS");
                manifest.put("format", 1);
                manifest.put("created", System.currentTimeMillis());
                manifest.put("categories", new JSONArray(cats));
                writeEntry(zip, "manifest.json",
                        manifest.toString(2).getBytes(StandardCharsets.UTF_8));

                if (cats.contains("settings")) {
                    JSONObject o = new JSONObject();
                    o.put("builder", prefsToJson(act, BUILDER_PREFS, null));
                    o.put("browser", prefsToJson(act, BROWSER_PREFS,
                            new String[]{"desktop", "night", "adblock",
                                    "showTabBar", "redirectBlock",
                                    "defaultZoom", "notifyAsked"}));
                    writeEntry(zip, "data/settings.json",
                            o.toString().getBytes(StandardCharsets.UTF_8));
                }
                if (cats.contains("bookmarks")) {
                    writeEntry(zip, "data/bookmarks.json",
                            browserString(act, "bookmarks")
                                    .getBytes(StandardCharsets.UTF_8));
                }
                if (cats.contains("history")) {
                    JSONObject o = new JSONObject();
                    o.put("history", new JSONArray(
                            browserString(act, "history")));
                    String session = browserString(act, "session");
                    o.put("session", session.isEmpty()
                            ? new JSONObject() : new JSONObject(session));
                    writeEntry(zip, "data/history.json",
                            o.toString().getBytes(StandardCharsets.UTF_8));
                }
                if (cats.contains("downloads")) {
                    writeEntry(zip, "data/downloads.json",
                            browserString(act, "downloads")
                                    .getBytes(StandardCharsets.UTF_8));
                }
                if (cats.contains("builder")) {
                    File lib = new File(act.getFilesDir(), "html_library");
                    zipFolder(zip, lib, "builder/html_library");
                    File icon = new File(act.getCacheDir(), "custom_icon.png");
                    if (icon.isFile()) {
                        zipFile(zip, icon, "builder/custom_icon.png");
                    }
                }
                if (cookies != null) {
                    writeEntry(zip, "data/cookies.json",
                            cookies.toString().getBytes(StandardCharsets.UTF_8));
                }
                if (cats.contains("webdata")) {
                    File web = new File(act.getDataDir(), "app_webview");
                    zipFolder(zip, web, "webdata");
                }
            } catch (Exception e) {
                error = e.getMessage();
            }
            final String err = error;
            act.runOnUiThread(() -> {
                progress.dismiss();
                toast(act, err == null
                        ? "Backup exported (" + cats.size() + " categories)"
                        : "Export failed: " + err);
            });
        }).start();
    }

    private static String browserString(Context ctx, String key) {
        return ctx.getSharedPreferences(BROWSER_PREFS, Context.MODE_PRIVATE)
                .getString(key, "[]");
    }

    /** History/bookmarks/open tabs ke URLs se cookies. Ek hi host ke
     *  kai URLs par cookie dohra sakta hai — host se dedupe. */
    private static JSONArray collectCookies(Activity act) {
        JSONArray out = new JSONArray();
        try {
            Set<String> urls = new HashSet<>();
            collectUrls(new JSONArray(browserString(act, "history")), urls);
            collectUrls(new JSONArray(browserString(act, "bookmarks")), urls);
            String session = browserString(act, "session");
            if (!session.isEmpty()) {
                JSONArray tabs = new JSONObject(session)
                        .optJSONArray("tabs");
                if (tabs != null) collectUrls(tabs, urls);
            }
            CookieManager cm = CookieManager.getInstance();
            Set<String> seenHosts = new HashSet<>();
            for (String url : urls) {
                try {
                    String host = Uri.parse(url).getHost();
                    if (host == null || !seenHosts.add(host)) continue;
                    String cookie = cm.getCookie(url);
                    if (cookie == null || cookie.isEmpty()) continue;
                    JSONObject o = new JSONObject();
                    o.put("url", url);
                    o.put("cookie", cookie);
                    out.put(o);
                } catch (Exception ignored) { }
            }
        } catch (Exception ignored) { }
        return out;
    }

    private static void collectUrls(JSONArray arr, Set<String> urls) {
        for (int i = 0; i < arr.length(); i++) {
            JSONObject e = arr.optJSONObject(i);
            if (e == null) continue;
            String url = e.optString("url", "");
            if (url.startsWith("http")) urls.add(url);
        }
    }

    // ------------------------------------------------------------ import

    /** Chuni file ko cache me copy karke manifest padho, phir jo
     *  categories file me hain unhi me se chunne do. */
    private static void prepareImport(final Activity act, final Uri src,
                                      final Runnable onRestored) {
        final AlertDialog progress = progressDialog(act, "Reading backup…");
        new Thread(() -> {
            String error = null;
            List<String> present = new ArrayList<>();
            File tmp = new File(act.getCacheDir(), "backup_import.zip");
            try (InputStream in = act.getContentResolver()
                    .openInputStream(src);
                 OutputStream os = new FileOutputStream(tmp)) {
                if (in == null) throw new Exception("Could not open file");
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) != -1) os.write(buf, 0, n);
            } catch (Exception e) {
                error = e.getMessage();
            }
            if (error == null) {
                try {
                    JSONObject manifest = readManifest(tmp);
                    if (manifest == null
                            || !"SP WEB OS".equals(manifest.optString("app"))) {
                        error = "This is not an SP WEB OS backup file";
                    } else {
                        JSONArray cats = manifest.optJSONArray("categories");
                        if (cats != null) {
                            for (int i = 0; i < cats.length(); i++) {
                                String c = cats.optString(i);
                                for (String k : KEYS) {
                                    if (k.equals(c)) present.add(c);
                                }
                            }
                        }
                        if (present.isEmpty()) {
                            error = "Backup has no known categories";
                        }
                    }
                } catch (Exception e) {
                    error = e.getMessage();
                }
            }
            final String err = error;
            act.runOnUiThread(() -> {
                progress.dismiss();
                if (err != null) {
                    toast(act, "Import failed: " + err);
                    return;
                }
                pendingImportFile = tmp;
                pendingImportCategories = present;
                showImportChoice(act, present, onRestored);
            });
        }).start();
    }

    private static void showImportChoice(final Activity act,
                                         final List<String> present,
                                         final Runnable onRestored) {
        String[] labels = new String[present.size()];
        final boolean[] checked = new boolean[present.size()];
        for (int i = 0; i < present.size(); i++) {
            labels[i] = labelFor(present.get(i));
            checked[i] = true;
        }
        new AlertDialog.Builder(act)
                .setTitle("Import backup")
                .setMessage("Choose what to restore. Current data in the "
                        + "chosen categories will be replaced.\n\n"
                        + "Login cookies may have expired — some sites "
                        + "can still ask you to log in again. Web data "
                        + "restore needs an app restart.")
                .setMultiChoiceItems(labels, checked,
                        (d, which, isChecked) -> checked[which] = isChecked)
                .setPositiveButton("Import", (d, w) -> {
                    List<String> cats = new ArrayList<>();
                    for (int i = 0; i < present.size(); i++) {
                        if (checked[i]) cats.add(present.get(i));
                    }
                    if (cats.isEmpty()) {
                        toast(act, "Nothing selected");
                        return;
                    }
                    doImport(act, cats, onRestored);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private static void doImport(final Activity act,
                                 final List<String> cats,
                                 final Runnable onRestored) {
        final AlertDialog progress = progressDialog(act, "Importing backup…");
        new Thread(() -> {
            String error = null;
            try {
                File tmp = pendingImportFile;
                if (tmp == null || !tmp.isFile()) {
                    throw new Exception("Backup file not found");
                }
                try (ZipInputStream zip = new ZipInputStream(
                        new FileInputStream(tmp))) {
                    ZipEntry entry;
                    while ((entry = zip.getNextEntry()) != null) {
                        String name = entry.getName();
                        if (entry.isDirectory()) continue;
                        if ("data/settings.json".equals(name)
                                && cats.contains("settings")) {
                            JSONObject o = new JSONObject(readAll(zip));
                            applyPrefs(act, BUILDER_PREFS,
                                    o.optJSONObject("builder"));
                            applyPrefs(act, BROWSER_PREFS,
                                    o.optJSONObject("browser"));
                        } else if ("data/bookmarks.json".equals(name)
                                && cats.contains("bookmarks")) {
                            putBrowserString(act, "bookmarks", readAll(zip));
                        } else if ("data/history.json".equals(name)
                                && cats.contains("history")) {
                            JSONObject o = new JSONObject(readAll(zip));
                            JSONArray h = o.optJSONArray("history");
                            putBrowserString(act, "history",
                                    h == null ? "[]" : h.toString());
                            JSONObject s = o.optJSONObject("session");
                            if (s != null && s.length() > 0) {
                                putBrowserString(act, "session", s.toString());
                            }
                        } else if ("data/downloads.json".equals(name)
                                && cats.contains("downloads")) {
                            putBrowserString(act, "downloads", readAll(zip));
                        } else if ("data/cookies.json".equals(name)
                                && cats.contains("cookies")) {
                            restoreCookies(new JSONArray(readAll(zip)));
                        } else if (name.startsWith("builder/html_library/")
                                && cats.contains("builder")) {
                            extractTo(zip, new File(act.getFilesDir(),
                                    "html_library"),
                                    name.substring("builder/html_library/"
                                            .length()));
                        } else if ("builder/custom_icon.png".equals(name)
                                && cats.contains("builder")) {
                            extractTo(zip, act.getCacheDir(), "custom_icon.png");
                        } else if (name.startsWith("webdata/")
                                && cats.contains("webdata")) {
                            extractTo(zip, new File(act.getDataDir(),
                                    "app_webview"),
                                    name.substring("webdata/".length()));
                        }
                    }
                }
            } catch (Exception e) {
                error = e.getMessage();
            }
            final String err = error;
            final boolean webdata = cats.contains("webdata");
            act.runOnUiThread(() -> {
                progress.dismiss();
                if (err != null) {
                    toast(act, "Import failed: " + err);
                    return;
                }
                if (webdata) {
                    new AlertDialog.Builder(act)
                            .setTitle("Backup imported")
                            .setMessage("Web data was restored. Restart "
                                    + "the app now so sites use it?")
                            .setPositiveButton("Restart now", (d, w) -> {
                                Intent i = act.getPackageManager()
                                        .getLaunchIntentForPackage(
                                                act.getPackageName());
                                if (i != null) {
                                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                                            | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                                    act.startActivity(i);
                                }
                                android.os.Process.killProcess(
                                        android.os.Process.myPid());
                            })
                            .setNegativeButton("Later", (d, w) -> {
                                if (onRestored != null) onRestored.run();
                            })
                            .show();
                } else {
                    toast(act, "Backup imported");
                    if (onRestored != null) onRestored.run();
                }
            });
        }).start();
    }

    private static void restoreCookies(JSONArray arr) {
        try {
            CookieManager cm = CookieManager.getInstance();
            cm.setAcceptCookie(true);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String url = o.optString("url", "");
                String cookie = o.optString("cookie", "");
                if (url.isEmpty() || cookie.isEmpty()) continue;
                for (String pair : cookie.split(";")) {
                    String p = pair.trim();
                    if (!p.isEmpty()) cm.setCookie(url, p);
                }
            }
            cm.flush();
        } catch (Exception ignored) { }
    }

    // -------------------------------------------------------------- prefs

    /** Prefs ko type ke saath JSON me. onlyKeys null = saari keys. */
    private static JSONObject prefsToJson(Context ctx, String prefsName,
                                          String[] onlyKeys) throws Exception {
        SharedPreferences prefs = ctx.getSharedPreferences(prefsName,
                Context.MODE_PRIVATE);
        Map<String, ?> all = prefs.getAll();
        JSONObject out = new JSONObject();
        for (Map.Entry<String, ?> e : all.entrySet()) {
            if (onlyKeys != null) {
                boolean keep = false;
                for (String k : onlyKeys) if (k.equals(e.getKey())) keep = true;
                if (!keep) continue;
            }
            Object v = e.getValue();
            JSONObject item = new JSONObject();
            if (v instanceof Boolean) {
                item.put("t", "b"); item.put("v", v);
            } else if (v instanceof Integer) {
                item.put("t", "i"); item.put("v", v);
            } else if (v instanceof Long) {
                item.put("t", "l"); item.put("v", v);
            } else if (v instanceof Float) {
                item.put("t", "f"); item.put("v", ((Float) v).doubleValue());
            } else if (v instanceof String) {
                item.put("t", "s"); item.put("v", v);
            } else {
                continue;
            }
            out.put(e.getKey(), item);
        }
        return out;
    }

    private static void applyPrefs(Context ctx, String prefsName,
                                   JSONObject obj) {
        if (obj == null) return;
        SharedPreferences.Editor ed = ctx.getSharedPreferences(prefsName,
                Context.MODE_PRIVATE).edit();
        Iterator<String> keys = obj.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            JSONObject item = obj.optJSONObject(key);
            if (item == null) continue;
            String t = item.optString("t");
            if ("b".equals(t)) ed.putBoolean(key, item.optBoolean("v"));
            else if ("i".equals(t)) ed.putInt(key, item.optInt("v"));
            else if ("l".equals(t)) ed.putLong(key, item.optLong("v"));
            else if ("f".equals(t)) ed.putFloat(key, (float) item.optDouble("v"));
            else if ("s".equals(t)) ed.putString(key, item.optString("v"));
        }
        ed.apply();
    }

    private static void putBrowserString(Context ctx, String key,
                                         String value) {
        ctx.getSharedPreferences(BROWSER_PREFS, Context.MODE_PRIVATE)
                .edit().putString(key, value).apply();
    }

    // ---------------------------------------------------------------- zip

    private static JSONObject readManifest(File zipFile) throws Exception {
        try (ZipInputStream zip = new ZipInputStream(
                new FileInputStream(zipFile))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if ("manifest.json".equals(entry.getName())) {
                    return new JSONObject(readAll(zip));
                }
            }
        }
        return null;
    }

    private static String readAll(InputStream in) throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) != -1) baos.write(buf, 0, n);
        return baos.toString(StandardCharsets.UTF_8.name());
    }

    private static void writeEntry(ZipOutputStream zip, String name,
                                   byte[] data) throws Exception {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(data);
        zip.closeEntry();
    }

    private static void zipFile(ZipOutputStream zip, File file,
                                String entryName) throws Exception {
        zip.putNextEntry(new ZipEntry(entryName));
        try (InputStream in = new FileInputStream(file)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) zip.write(buf, 0, n);
        }
        zip.closeEntry();
    }

    /** Folder ko recursively zip me. Jo file padhi na ja sake
     *  (Chromium lock waghera) use chhod do, poora backup mat roko. */
    private static void zipFolder(ZipOutputStream zip, File dir,
                                  String prefix) {
        if (dir == null || !dir.isDirectory()) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            String name = prefix + "/" + f.getName();
            try {
                if (f.isDirectory()) zipFolder(zip, f, name);
                else if (f.isFile()) zipFile(zip, f, name);
            } catch (Exception ignored) { }
        }
    }

    /** Zip entry ko base folder ke andar nikalo. Zip-slip se bachaav:
     *  canonical path base ke bahar jaaye to entry chhod do. */
    private static void extractTo(InputStream in, File base,
                                  String relPath) throws Exception {
        if (relPath == null || relPath.isEmpty()) return;
        File out = new File(base, relPath);
        String basePath = base.getCanonicalPath();
        String outPath = out.getCanonicalPath();
        if (!outPath.startsWith(basePath + File.separator)) return;
        File parent = out.getParentFile();
        if (parent != null) parent.mkdirs();
        try (OutputStream os = new FileOutputStream(out)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) os.write(buf, 0, n);
        }
    }

    // -------------------------------------------------------------- misc

    private static String labelFor(String key) {
        for (int i = 0; i < KEYS.length; i++) {
            if (KEYS[i].equals(key)) return LABELS[i];
        }
        return key;
    }

    private static AlertDialog progressDialog(Activity act, String msg) {
        AlertDialog d = new AlertDialog.Builder(act)
                .setMessage(msg)
                .setCancelable(false)
                .create();
        d.show();
        return d;
    }

    private static void toast(Activity act, String msg) {
        Toast.makeText(act, msg, Toast.LENGTH_LONG).show();
    }
}
