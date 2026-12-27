package com.sp.webos.builder;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

/**
 * Login Sync Shortcuts (v6.4): URL apps ke pinned home-screen shortcuts.
 * Shortcut isi APK ke andar khulta hai, isliye WebView cookies/login
 * SP Browser ke saath shared rehte hain — yahi login sync hai.
 * Alag ID chahiye to Builder se alag package wala APK banao (purana rasta).
 */
final class ShortcutStore {

    static final String PREFS = "sp_shortcuts";
    private static final String KEY_LIST = "list";
    static final String EXTRA_ID = "shortcut_id";

    static final class Item {
        String id;
        String name;
        String url;
        boolean gestures = true;
        boolean bgPlay = false;
        boolean desktop = false;
        String iconFile = ""; // internal files/shortcut-icons/<id>.png
    }

    private ShortcutStore() { }

    static synchronized List<Item> load(Context ctx) {
        List<Item> out = new ArrayList<>();
        try {
            String raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getString(KEY_LIST, "[]");
            JSONArray arr = new JSONArray(raw == null ? "[]" : raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                Item it = new Item();
                it.id = o.optString("id", "");
                it.name = o.optString("name", "");
                it.url = o.optString("url", "");
                it.gestures = o.optBoolean("gestures", true);
                it.bgPlay = o.optBoolean("bgPlay", false);
                it.desktop = o.optBoolean("desktop", false);
                it.iconFile = o.optString("iconFile", "");
                if (!it.id.isEmpty() && !it.url.isEmpty()) out.add(it);
            }
        } catch (Exception ignored) { }
        return out;
    }

    static synchronized void save(Context ctx, List<Item> items) {
        try {
            JSONArray arr = new JSONArray();
            for (Item it : items) {
                JSONObject o = new JSONObject();
                o.put("id", it.id);
                o.put("name", it.name);
                o.put("url", it.url);
                o.put("gestures", it.gestures);
                o.put("bgPlay", it.bgPlay);
                o.put("desktop", it.desktop);
                o.put("iconFile", it.iconFile);
                arr.put(o);
            }
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putString(KEY_LIST, arr.toString()).apply();
        } catch (Exception ignored) { }
    }

    static Item find(Context ctx, String id) {
        if (id == null) return null;
        for (Item it : load(ctx)) if (id.equals(it.id)) return it;
        return null;
    }

    /** Naya shortcut jodo ya purana (same id) update karo. */
    static synchronized Item upsert(Context ctx, Item item) {
        List<Item> items = load(ctx);
        boolean replaced = false;
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).id.equals(item.id)) {
                items.set(i, item);
                replaced = true;
                break;
            }
        }
        if (!replaced) items.add(item);
        save(ctx, items);
        return item;
    }

    static synchronized void delete(Context ctx, String id) {
        List<Item> items = load(ctx);
        for (int i = items.size() - 1; i >= 0; i--) {
            if (items.get(i).id.equals(id)) items.remove(i);
        }
        save(ctx, items);
        try {
            File f = iconFile(ctx, id);
            if (f.exists()) f.delete();
        } catch (Exception ignored) { }
        // Dynamic shortcut bhi hatao (pinned icon user khud hatayega).
        try {
            ShortcutManager sm = ctx.getSystemService(ShortcutManager.class);
            if (sm != null) {
                List<String> ids = new ArrayList<>();
                ids.add(id);
                sm.disableShortcuts(ids, "Shortcut deleted");
                sm.removeDynamicShortcuts(ids);
            }
        } catch (Exception ignored) { }
    }

    static String newId() {
        return "sc" + System.currentTimeMillis();
    }

    static String normalizeUrl(String raw) {
        if (raw == null) return "";
        String u = raw.trim();
        if (u.isEmpty()) return "";
        String lower = u.toLowerCase(java.util.Locale.ROOT);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            u = "https://" + u;
        }
        return u;
    }

    static String hostOf(String url) {
        try {
            String h = Uri.parse(url).getHost();
            return h == null ? url : h;
        } catch (Exception e) {
            return url;
        }
    }

    /** Shortcut kholne wala intent: unique data Uri + NEW_DOCUMENT,
     *  taaki har shortcut apna Recent task rakhe aur dobara tap par
     *  wahi task saamne aaye (duplicate window nahi). */
    static Intent openIntent(Context ctx, Item it) {
        Intent i = new Intent(ctx, ShortcutActivity.class);
        i.setAction(Intent.ACTION_VIEW);
        i.setData(Uri.parse("spwebos://shortcut/" + it.id));
        i.putExtra(EXTRA_ID, it.id);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT
                | Intent.FLAG_ACTIVITY_NEW_TASK);
        return i;
    }

    static File iconFile(Context ctx, String id) {
        File dir = new File(ctx.getFilesDir(), "shortcut-icons");
        if (!dir.exists()) dir.mkdirs();
        return new File(dir, id + ".png");
    }

    /** Site favicon laakar icon file me save karo (background thread).
     *  Na mile to koi baat nahi — letter icon ban jayega. */
    static void fetchFaviconAsync(final Context appCtx, final Item it,
                                  final Runnable done) {
        new Thread(() -> {
            try {
                String host = hostOf(it.url);
                String[] candidates = {
                        "https://" + host + "/favicon.ico",
                        "https://www.google.com/s2/favicons?domain="
                                + host + "&sz=128"
                };
                Bitmap bmp = null;
                for (String c : candidates) {
                    try {
                        HttpURLConnection conn =
                                (HttpURLConnection) new URL(c).openConnection();
                        conn.setConnectTimeout(5000);
                        conn.setReadTimeout(5000);
                        conn.setRequestProperty("User-Agent", "Mozilla/5.0");
                        try (InputStream in = conn.getInputStream()) {
                            bmp = BitmapFactory.decodeStream(in);
                        }
                        if (bmp != null && bmp.getWidth() >= 16) break;
                        bmp = null;
                    } catch (Exception ignored) { }
                }
                if (bmp != null) {
                    Bitmap scaled = Bitmap.createScaledBitmap(bmp, 192, 192, true);
                    try (FileOutputStream fos =
                                 new FileOutputStream(iconFile(appCtx, it.id))) {
                        scaled.compress(Bitmap.CompressFormat.PNG, 100, fos);
                    }
                    it.iconFile = it.id + ".png";
                    upsert(appCtx, it);
                }
            } catch (Exception ignored) { }
            if (done != null) done.run();
        }).start();
    }

    /** Pinned icon: favicon file ho to wahi, warna naam ke pehle
     *  akshar wala rang-biranga icon. */
    static Icon iconFor(Context ctx, Item it) {
        try {
            File f = iconFile(ctx, it.id);
            if (f.exists()) {
                Bitmap bmp = BitmapFactory.decodeFile(f.getAbsolutePath());
                if (bmp != null) {
                    // Safed background par rakho taaki chhota favicon
                    // home screen par saaf dikhe.
                    Bitmap out = Bitmap.createBitmap(192, 192,
                            Bitmap.Config.ARGB_8888);
                    Canvas c = new Canvas(out);
                    c.drawColor(0xFFFFFFFF);
                    Paint p = new Paint(Paint.ANTI_ALIAS_FLAG
                            | Paint.FILTER_BITMAP_FLAG);
                    c.drawBitmap(bmp, null, new RectF(16, 16, 176, 176), p);
                    return Icon.createWithBitmap(out);
                }
            }
        } catch (Exception ignored) { }
        Bitmap out = Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        int[] colors = {0xFFE91E63, 0xFF3F51B5, 0xFF009688, 0xFFFF5722,
                0xFF673AB7, 0xFF2196F3};
        c.drawColor(colors[Math.abs(it.name.hashCode()) % colors.length]);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFFFFFFFF);
        p.setTextSize(110f);
        p.setTextAlign(Paint.Align.CENTER);
        p.setFakeBoldText(true);
        String letter = it.name.isEmpty() ? "S"
                : it.name.substring(0, 1).toUpperCase(java.util.Locale.ROOT);
        c.drawText(letter, 96, 140, p);
        return Icon.createWithBitmap(out);
    }

    /** Home screen par pin karne ki request. Launcher support na kare
     *  to saaf message — shortcut list me phir bhi rehta hai. */
    static void requestPin(Context ctx, Item it) {
        try {
            ShortcutManager sm = ctx.getSystemService(ShortcutManager.class);
            if (sm == null || !sm.isRequestPinShortcutSupported()) {
                Toast.makeText(ctx, "This launcher does not support pinned "
                        + "shortcuts. Open it from the Shortcuts tab.",
                        Toast.LENGTH_LONG).show();
                return;
            }
            ShortcutInfo info = new ShortcutInfo.Builder(ctx, it.id)
                    .setShortLabel(it.name)
                    .setLongLabel(it.name)
                    .setIcon(iconFor(ctx, it))
                    .setIntent(openIntent(ctx, it))
                    .build();
            boolean ok = sm.requestPinShortcut(info, null);
            if (!ok) {
                Toast.makeText(ctx, "Shortcut could not be pinned. "
                        + "Open it from the Shortcuts tab.",
                        Toast.LENGTH_LONG).show();
            }
        } catch (Exception e) {
            Toast.makeText(ctx, "Shortcut could not be pinned: "
                    + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    /** Session (last URL + scroll) per shortcut — prefs me. */
    static SharedPreferences sessionPrefs(Context ctx) {
        return ctx.getSharedPreferences("sp_shortcut_session",
                Context.MODE_PRIVATE);
    }
}
