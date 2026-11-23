package com.techgenius.tvoslauncher;

import org.json.JSONArray;
import org.json.JSONObject;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Pure parsing of the Xtream movies (VOD) API: categories, movie list and one movie's details. No Android types. */
final class XtreamVodData {
    private XtreamVodData() {}

    static final int ALL = 0, DUBBED = 1, SUBTITLED = 2;
    static final String RECENT_ID = "__recent__", ALL_ID = "__all__";

    static final class Category {
        String id = "", name = "";
        boolean dubbed, subtitled;
        Category() {}
        Category(String id, String name) { this.id = id; this.name = name; }
    }

    static final class Movie {
        String id = "", name = "", poster = "", categoryId = "", extension = "mp4", rating = "";
        long added;
        boolean dubbed, subtitled;
        JSONObject json() throws Exception {
            return new JSONObject().put("id", id).put("name", name).put("poster", poster).put("cat", categoryId)
                    .put("ext", extension).put("rating", rating).put("added", added).put("dub", dubbed).put("sub", subtitled);
        }
        static Movie from(JSONObject o) {
            Movie m = new Movie();
            m.id = o.optString("id"); m.name = o.optString("name"); m.poster = o.optString("poster");
            m.categoryId = o.optString("cat"); m.extension = o.optString("ext", "mp4"); m.rating = o.optString("rating");
            m.added = o.optLong("added"); m.dubbed = o.optBoolean("dub"); m.subtitled = o.optBoolean("sub");
            return m;
        }
    }

    static final class Info {
        String name = "", plot = "", genre = "", year = "", duration = "", rating = "", director = "", cast = "", poster = "", backdrop = "", extension = "";
    }

    /** Adult or explicit material is never listed, by category name or by title. */
    static boolean adult(String text) {
        String n = LiveTvData.normalize(text);
        return n.matches(".*(?:adult|xxx|porn|\\+18|18\\+|للكبار|كبار فقط|بالغين|اباحي|سكس|sexy|erotic|jav\\b|for adults).*");
    }

    static boolean dubbed(String text) {
        String n = LiveTvData.normalize(text);
        return n.matches(".*(?:مدبلج|دبلجه|دبلجة|بالعربي|dubbed|\\bdub\\b|arabic dub|\\[ar dub\\]|- ar$).*");
    }

    static boolean subtitled(String text) {
        String n = LiveTvData.normalize(text);
        return n.matches(".*(?:مترجم|مترجمه|ترجمه|ترجمة|subbed|subtitled|\\bsub\\b|vostfr|multi sub).*");
    }

    static List<Category> categories(String json) throws Exception {
        JSONArray array = new JSONArray(json.trim());
        List<Category> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < array.length(); i++) {
            JSONObject o = array.optJSONObject(i);
            if (o == null) continue;
            String id = o.optString("category_id", "").trim();
            String name = clean(o.optString("category_name", ""));
            if (id.isEmpty() || name.isEmpty() || adult(name) || !seen.add(id)) continue;
            Category c = new Category(id, name);
            c.dubbed = dubbed(name);
            c.subtitled = subtitled(name);
            out.add(c);
        }
        return out;
    }

    /** Movies whose category was hidden (adult) are dropped too. */
    static List<Movie> movies(String json, List<Category> allowed) throws Exception {
        JSONArray array = new JSONArray(json.trim());
        java.util.Map<String, Category> byId = new java.util.HashMap<>();
        for (Category c : allowed) byId.put(c.id, c);
        List<Movie> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < array.length(); i++) {
            JSONObject o = array.optJSONObject(i);
            if (o == null) continue;
            String id = o.optString("stream_id", "").trim();
            String name = clean(o.optString("name", ""));
            String cat = o.optString("category_id", "").trim();
            if (!id.matches("[0-9]+") || name.isEmpty() || adult(name) || !seen.add(id)) continue;
            Category category = byId.get(cat);
            if (category == null && !byId.isEmpty()) continue;
            Movie m = new Movie();
            m.id = id; m.name = name; m.categoryId = cat;
            m.poster = LiveTvData.web(o.optString("stream_icon", ""));
            m.extension = extension(o.optString("container_extension", "mp4"), "mp4");
            m.rating = rating(o.optString("rating", ""));
            m.added = o.optLong("added", 0L);
            m.dubbed = dubbed(name) || (category != null && category.dubbed);
            m.subtitled = !m.dubbed && (subtitled(name) || (category != null && category.subtitled));
            out.add(m);
        }
        return out;
    }

    static Info info(String json, Movie movie) throws Exception {
        JSONObject root = new JSONObject(json.trim());
        JSONObject o = root.optJSONObject("info");
        if (o == null) o = new JSONObject();
        JSONObject data = root.optJSONObject("movie_data");
        Info i = new Info();
        i.name = clean(first(o.optString("name"), data == null ? "" : data.optString("name"), movie == null ? "" : movie.name));
        i.plot = clean(first(o.optString("plot"), o.optString("description")));
        i.genre = clean(o.optString("genre"));
        String release = first(o.optString("releasedate"), o.optString("release_date"), o.optString("year"));
        java.util.regex.Matcher year = java.util.regex.Pattern.compile("(19|20)[0-9]{2}").matcher(release);
        i.year = year.find() ? year.group() : "";
        long seconds = o.optLong("duration_secs", 0L);
        i.duration = seconds > 0 ? minutes(seconds) : durationText(o.optString("duration"));
        i.rating = rating(first(o.optString("rating"), movie == null ? "" : movie.rating));
        i.director = clean(o.optString("director"));
        i.cast = clean(first(o.optString("cast"), o.optString("actors")));
        i.poster = LiveTvData.web(first(o.optString("movie_image"), o.optString("cover_big"), movie == null ? "" : movie.poster));
        Object back = o.opt("backdrop_path");
        if (back instanceof JSONArray && ((JSONArray) back).length() > 0) i.backdrop = LiveTvData.web(((JSONArray) back).optString(0));
        else if (back instanceof String) i.backdrop = LiveTvData.web((String) back);
        if (data != null) i.extension = extension(data.optString("container_extension", ""), "");
        return i;
    }

    static List<Movie> filter(List<Movie> all, String categoryId, int kind, String query) {
        List<Movie> out = new ArrayList<>();
        String q = LiveTvData.normalize(query == null ? "" : query);
        String compact = q.replace(" ", "");
        for (Movie m : all) {
            if (categoryId != null && !categoryId.isEmpty() && !ALL_ID.equals(categoryId) && !RECENT_ID.equals(categoryId) && !categoryId.equals(m.categoryId)) continue;
            if (kind == DUBBED && !m.dubbed) continue;
            if (kind == SUBTITLED && !m.subtitled) continue;
            if (!q.isEmpty()) {
                String n = LiveTvData.normalize(m.name);
                if (!n.contains(q) && !n.replace(" ", "").contains(compact)) continue;
            }
            out.add(m);
        }
        if (RECENT_ID.equals(categoryId)) {
            Collections.sort(out, (a, b) -> Long.compare(b.added, a.added));
            if (out.size() > 300) out = new ArrayList<>(out.subList(0, 300));
        }
        return out;
    }

    static String playUrl(String server, String user, String pass, Movie m, Info info) throws Exception {
        String ext = info != null && !info.extension.isEmpty() ? info.extension : m.extension;
        return server + "/movie/" + enc(user) + "/" + enc(pass) + "/" + m.id + "." + ext;
    }

    static String clock(long ms) {
        long s = Math.max(0, ms / 1000);
        long h = s / 3600, m = (s % 3600) / 60, sec = s % 60;
        return h > 0 ? String.format(Locale.US, "%d:%02d:%02d", h, m, sec) : String.format(Locale.US, "%d:%02d", m, sec);
    }

    private static String minutes(long seconds) {
        long m = Math.round(seconds / 60.0);
        if (m <= 0) return "";
        return m >= 60 ? (m / 60) + " س " + (m % 60) + " د" : m + " د";
    }

    private static String durationText(String raw) {
        if (raw == null) return "";
        java.util.regex.Matcher t = java.util.regex.Pattern.compile("^(\\d{1,2}):(\\d{2})(?::(\\d{2}))?$").matcher(raw.trim());
        if (t.find()) {
            long h = Long.parseLong(t.group(1)), m = Long.parseLong(t.group(2));
            return minutes(t.group(3) == null ? (h * 60 + m) * 60 : h * 3600 + m * 60 + Long.parseLong(t.group(3)));
        }
        return "";
    }

    private static String rating(String raw) {
        try {
            double v = Double.parseDouble(raw.trim());
            if (v <= 0 || v > 10) return "";
            return String.format(Locale.US, "%.1f", v);
        } catch (Exception e) { return ""; }
    }

    private static String extension(String raw, String fallback) {
        String e = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        return e.matches("[a-z0-9]{2,5}") ? e : fallback;
    }

    private static String first(String... values) {
        for (String v : values) if (v != null && !v.trim().isEmpty() && !"null".equals(v.trim())) return v.trim();
        return "";
    }

    static String clean(String s) {
        if (s == null || "null".equals(s.trim())) return "";
        return s.replaceAll("[\\r\\n\\t]+", " ").replaceAll("\\s+", " ").trim();
    }

    private static String enc(String v) throws Exception { return URLEncoder.encode(v, "UTF-8").replace("+", "%20"); }
}
