package com.techgenius.tvoslauncher;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Movies (VOD) from the user's own Xtream account, with a local copy for quick opening and offline browsing. */
final class XtreamVodSource {
    private XtreamVodSource() {}
    static final long REFRESH_MS = 12L * 3600_000L;

    /** The "أفلام ومسلسلات" lens on Home: on unless the viewer turns it off in Settings. */
    static boolean enabled(Context c) {
        return c.getApplicationContext().getSharedPreferences("vod", Context.MODE_PRIVATE).getBoolean("enabled", true);
    }

    static void setEnabled(Context c, boolean on) {
        c.getApplicationContext().getSharedPreferences("vod", Context.MODE_PRIVATE).edit().putBoolean("enabled", on).apply();
    }

    static final class Library {
        final List<XtreamVodData.Category> categories = new ArrayList<>();
        final List<XtreamVodData.Movie> movies = new ArrayList<>();
        long updated;
        boolean cached, failed, noAccount;
        String message = "";
    }

    private static String enc(String v) throws Exception { return URLEncoder.encode(v, "UTF-8").replace("+", "%20"); }

    private static String api(XtreamAccount.Credentials a, String action, String extra) throws Exception {
        return a.server + "/player_api.php?username=" + enc(a.username) + "&password=" + enc(a.password) + "&action=" + action + extra;
    }

    static String get(String endpoint, int limitBytes) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(endpoint).openConnection();
        try {
            c.setConnectTimeout(12000);
            c.setReadTimeout(45000);
            c.setRequestProperty("Accept", "application/json");
            c.setRequestProperty("User-Agent", "Quswis-VOD/1.0");
            int code = c.getResponseCode();
            if (code != 200) throw new IOException("Xtream HTTP " + code);
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (InputStream in = c.getInputStream()) {
                byte[] buffer = new byte[16384]; int n;
                while ((n = in.read(buffer)) != -1) {
                    bytes.write(buffer, 0, n);
                    if (bytes.size() > limitBytes) throw new IOException("Xtream response is too large");
                }
            }
            return bytes.toString("UTF-8");
        } finally {
            c.disconnect();
        }
    }

    private static File file(Context c) {
        File dir = new File(c.getApplicationContext().getFilesDir(), "vod");
        dir.mkdirs();
        return new File(dir, "movies.json");
    }

    /** Runs on a worker thread. Uses the saved copy unless it is older than half a day or {@code force} is set. */
    static Library movies(Context context, boolean force) {
        Library saved = readCache(context);
        XtreamAccount.Credentials account;
        try { account = XtreamAccount.load(context); } catch (Exception e) { account = null; }
        if (account == null) {
            Library none = saved != null ? saved : new Library();
            none.noAccount = true;
            none.message = "لم يُحفظ حساب الاشتراك بعد. أضفه من: البث المباشر ← الإعدادات ← حساب الاشتراك، ثم ارجع هنا.";
            return none;
        }
        if (saved != null && !force && System.currentTimeMillis() - saved.updated < REFRESH_MS) return saved;
        try {
            List<XtreamVodData.Category> cats = XtreamVodData.categories(get(api(account, "get_vod_categories", ""), 4 * 1024 * 1024));
            List<XtreamVodData.Movie> list = XtreamVodData.movies(get(api(account, "get_vod_streams", ""), 60 * 1024 * 1024), cats);
            Library fresh = new Library();
            fresh.categories.addAll(cats);
            fresh.movies.addAll(list);
            fresh.updated = System.currentTimeMillis();
            writeCache(context, fresh);
            return fresh;
        } catch (Throwable t) {
            android.util.Log.w("Quswis-VOD", "movies", t);
            Library fallback = saved != null ? saved : new Library();
            fallback.cached = saved != null;
            fallback.failed = true;
            fallback.message = saved != null ? "تعذّر التحديث من الحساب؛ تُعرض آخر نسخة محفوظة."
                    : "تعذّر جلب الأفلام من حسابك. تحقق من الإنترنت ومن صلاحية الاشتراك ثم اضغط تحديث.";
            return fallback;
        }
    }

    static XtreamVodData.Info info(Context context, XtreamVodData.Movie movie) {
        try {
            XtreamAccount.Credentials a = XtreamAccount.load(context);
            if (a == null) return fallbackInfo(movie);
            return XtreamVodData.info(get(api(a, "get_vod_info", "&vod_id=" + movie.id), 2 * 1024 * 1024), movie);
        } catch (Throwable t) {
            android.util.Log.w("Quswis-VOD", "info", t);
            return fallbackInfo(movie);
        }
    }

    private static XtreamVodData.Info fallbackInfo(XtreamVodData.Movie movie) {
        XtreamVodData.Info i = new XtreamVodData.Info();
        i.name = movie.name; i.poster = movie.poster; i.rating = movie.rating;
        return i;
    }

    static String playUrl(Context context, XtreamVodData.Movie movie, XtreamVodData.Info info) throws Exception {
        XtreamAccount.Credentials a = XtreamAccount.load(context);
        if (a == null) throw new IllegalStateException("no account");
        return XtreamVodData.playUrl(a.server, a.username, a.password, movie, info);
    }

    private static Library readCache(Context context) {
        try {
            File f = file(context);
            if (!f.isFile()) return null;
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (InputStream in = new java.io.FileInputStream(f)) { byte[] b = new byte[65536]; int n; while ((n = in.read(b)) != -1) bytes.write(b, 0, n); }
            JSONObject root = new JSONObject(bytes.toString("UTF-8"));
            Library l = new Library();
            l.updated = root.optLong("updated");
            JSONArray cats = root.optJSONArray("categories");
            if (cats != null) for (int i = 0; i < cats.length(); i++) {
                JSONObject o = cats.optJSONObject(i);
                if (o == null) continue;
                XtreamVodData.Category c = new XtreamVodData.Category(o.optString("id"), o.optString("name"));
                c.dubbed = o.optBoolean("dub"); c.subtitled = o.optBoolean("sub");
                l.categories.add(c);
            }
            JSONArray movies = root.optJSONArray("movies");
            if (movies != null) for (int i = 0; i < movies.length(); i++) {
                JSONObject o = movies.optJSONObject(i);
                if (o != null) l.movies.add(XtreamVodData.Movie.from(o));
            }
            l.cached = true;
            return l;
        } catch (Throwable t) {
            return null;
        }
    }

    private static void writeCache(Context context, Library l) {
        try {
            JSONArray cats = new JSONArray();
            for (XtreamVodData.Category c : l.categories)
                cats.put(new JSONObject().put("id", c.id).put("name", c.name).put("dub", c.dubbed).put("sub", c.subtitled));
            JSONArray movies = new JSONArray();
            for (XtreamVodData.Movie m : l.movies) movies.put(m.json());
            JSONObject root = new JSONObject().put("updated", l.updated).put("categories", cats).put("movies", movies);
            File f = file(context), tmp = new File(f.getParentFile(), "movies.json.tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) { out.write(root.toString().getBytes(StandardCharsets.UTF_8)); }
            if (!tmp.renameTo(f)) tmp.delete();
        } catch (Throwable t) {
            android.util.Log.w("Quswis-VOD", "cache", t);
        }
    }
}
