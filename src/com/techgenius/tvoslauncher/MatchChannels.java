package com.techgenius.tvoslauncher;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.JsonReader;
import android.util.JsonToken;
import android.util.Log;
import android.widget.Toast;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.*;
import java.util.concurrent.*;

/**
 * The match center's link to the subscription: each match's broadcasting channel (MatchCarriers' rules) worked out
 * ahead in the background from the broadcasters' channels and their programme guides, refreshed half an hour before
 * the kickoff and at the kickoff. Streams are checked lightly: one channel at a time, only near the kickoff, never
 * when a match is pressed; a server that does not answer never makes a channel dead.
 */
final class MatchChannels {
    private MatchChannels() {}
    static final String TAG = "Quswis-Match";
    private static final ExecutorService WORK = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static volatile List<MatchCarriers.Ch> channels = new ArrayList<>();
    private static volatile String channelsFor = "";
    private static volatile long channelsAt;
    private static final Map<String, List<MatchCarriers.Prog>> GUIDES = new ConcurrentHashMap<>();
    private static volatile String guidesFor = "";
    private static volatile long guidesAt;
    private static final Map<String, MatchCarriers.Options> OPTIONS = new ConcurrentHashMap<>();
    private static final Map<String, Integer> STAGE = new ConcurrentHashMap<>();
    private static volatile long lastRun;
    private static volatile boolean running;

    /** For the tests: the stream check to use instead of the network one (null: the network one). */
    static volatile MatchCarriers.Probe probeForTest;
    /** For the tests: the clock (0: the real one). */
    static volatile long nowForTest;

    static long now() { return nowForTest > 0 ? nowForTest : System.currentTimeMillis(); }

    // ---------------------------------------------------------------- the table from Settings

    static SharedPreferences prefs(Context c) { return c.getApplicationContext().getSharedPreferences("match_carriers", Context.MODE_PRIVATE); }

    static void loadOverrides(Context c) {
        SharedPreferences p = prefs(c); Map<String, List<String>> o = new HashMap<>();
        for (MatchCarriers.Row r : MatchCarriers.ROWS) if (p.contains("row_" + r.id)) o.put(r.id, MatchCarriers.parse(p.getString("row_" + r.id, "")));
        MatchCarriers.overrides = o;
    }

    static void setRow(Context c, String rowId, List<String> ids) {
        if (ids == null) prefs(c).edit().remove("row_" + rowId).apply(); else prefs(c).edit().putString("row_" + rowId, MatchCarriers.save(ids)).apply();
        loadOverrides(c); OPTIONS.clear(); lastRun = 0;
    }

    // ---------------------------------------------------------------- a match from the center's data

    static MatchCarriers.Match match(JSONObject row) {
        JSONObject f = row.optJSONObject("fixture"), teams = row.optJSONObject("teams"), league = row.optJSONObject("league");
        if (f == null || teams == null) return null;
        Date d = FootballData.parseDate(f.optString("date"));
        String homeEn = teams.optJSONObject("home") == null ? "" : teams.optJSONObject("home").optString("name");
        String awayEn = teams.optJSONObject("away") == null ? "" : teams.optJSONObject("away").optString("name");
        String id = f.optString("id");
        String key = (id.isEmpty() ? f.optString("leagueId") + "|" + (d == null ? 0 : d.getTime()) + "|" + homeEn + "|" + awayEn : f.optString("leagueId") + ":" + id);
        String comp = (league == null ? "" : league.optString("name")) + " " + f.optString("leagueId");
        return new MatchCarriers.Match(key, comp, d == null ? 0 : d.getTime(), f.optString("state", "pre"),
            homeEn, MatchCenterData.teamName(homeEn), awayEn, MatchCenterData.teamName(awayEn));
    }

    static MatchCarriers.Options options(JSONObject row) { MatchCarriers.Match m = match(row); return m == null ? null : OPTIONS.get(m.key); }

    /** What the card writes: the channel when its guide names the match, else the broadcaster alone; null when the competition is not in the table. */
    static String cardLabel(JSONObject row) {
        MatchCarriers.Match m = match(row);
        if (m == null) return null;
        List<String> table = MatchCarriers.forCompetition(m.competition);
        if (table.isEmpty()) return null;
        MatchCarriers.Options o = OPTIONS.get(m.key);
        if (o == null || o.copies.isEmpty()) return MatchCarriers.name(table.get(0));
        if (o.sure && !o.guessed) return MatchCarriers.shortArabic(o.copies.get(0).name);
        return MatchCarriers.name(o.family.isEmpty() ? table.get(0) : o.family);
    }

    static String trace(JSONObject row) { MatchCarriers.Options o = options(row); return o == null ? "" : o.trace; }

    // ---------------------------------------------------------------- working every match out ahead

    /**
     * Works out the channels of [rows] in the background, then runs [changed] on the main thread when any card's channel
     * changed. Runs again only after a minute, for a new match, or when a match reaches half an hour before its kickoff or
     * its kickoff (then its broadcasters' guides are read again).
     */
    static void prepare(Context context, List<JSONObject> rows, Runnable changed) {
        Context app = context.getApplicationContext();
        if (!XtreamAccount.has(app)) return;
        long now = now();
        List<MatchCarriers.Match> list = new ArrayList<>();
        boolean due = now - lastRun > 60_000L;
        for (JSONObject r : rows) {
            MatchCarriers.Match m = match(r);
            if (m == null || "post".equals(m.state) || MatchCarriers.forCompetition(m.competition).isEmpty()) continue;
            list.add(m);
            Integer was = STAGE.get(m.key);
            if (was == null || stage(m, now) > was || !OPTIONS.containsKey(m.key)) due = true;
        }
        if (list.isEmpty() || !due || running) return;
        running = true; lastRun = now;
        WORK.execute(() -> {
            boolean any = false;
            try { any = work(app, list); }
            catch (Exception e) { Log.w(TAG, "match channels", e); }
            finally { running = false; }
            if (any && changed != null) MAIN.post(changed);
        });
    }

    /** 0 before, 1 from half an hour before the kickoff, 2 from the kickoff. */
    static int stage(MatchCarriers.Match m, long now) { return m.kickoff <= 0 ? 0 : now >= m.kickoff ? 2 : now >= m.kickoff - 30 * 60_000L ? 1 : 0; }

    /** The next moment a match's channel is looked at again (half an hour before, or the kickoff), 0 for none. */
    static long nextCheck(List<JSONObject> rows) {
        long now = now(), next = 0;
        for (JSONObject r : rows) {
            MatchCarriers.Match m = match(r);
            if (m == null || m.kickoff <= 0 || MatchCarriers.forCompetition(m.competition).isEmpty()) continue;
            for (long t : new long[]{m.kickoff - 30 * 60_000L, m.kickoff}) if (t > now && (next == 0 || t < next)) next = t;
        }
        return next;
    }

    private static boolean work(Context app, List<MatchCarriers.Match> list) throws Exception {
        loadOverrides(app);
        XtreamAccount.Credentials account = XtreamAccount.load(app);
        if (account == null) return false;
        loadChannels(account);
        long now = now();
        String who = account.server + "|" + account.username;
        // the broadcasters' guides: all of them every 3 hours; a match's again when it reaches half an hour before and its kickoff
        Set<String> fams = new LinkedHashSet<>(), again = new LinkedHashSet<>(), checkNow = new HashSet<>();
        for (MatchCarriers.Match m : list) {
            List<String> t = MatchCarriers.forCompetition(m.competition);
            fams.addAll(t);
            int st = stage(m, now); Integer was = STAGE.get(m.key);
            if (was != null && st > was) again.addAll(t);
            // streams are checked only when the match reaches half an hour before or its kickoff (or is first seen then)
            if (st > 0 && (was == null || st > was)) checkNow.add(m.key);
            STAGE.put(m.key, st);
        }
        if (!who.equals(guidesFor) || now - guidesAt > 3 * 3600_000L) {
            Map<String, List<MatchCarriers.Prog>> fresh = fetchGuides(account, guideList(fams));
            GUIDES.clear(); GUIDES.putAll(fresh); guidesFor = who; guidesAt = now;
            Log.i(TAG, "guides of " + fresh.size() + " channels for " + MatchCarriers.names(new ArrayList<>(fams)));
        } else if (!again.isEmpty()) {
            Map<String, List<MatchCarriers.Prog>> fresh = fetchGuides(account, guideList(again));
            GUIDES.putAll(fresh);
            Log.i(TAG, "guides of " + fresh.size() + " channels read again (half an hour before / kickoff) for " + MatchCarriers.names(new ArrayList<>(again)));
        }
        List<MatchCarriers.Ch> all = channels;
        MatchCarriers.Probe probe = probeForTest != null ? probeForTest : c -> alive(account, c);
        Map<String, MatchCarriers.Options> out = new HashMap<>();
        for (MatchCarriers.Match m : list) {
            MatchCarriers.Options previous = OPTIONS.get(m.key);
            if (!checkNow.contains(m.key) && previous != null && previous.trace.contains("لا تعمل")) {
                // (a channel found dead stays left until the next check time)
                out.put(m.key, previous); continue;
            }
            out.put(m.key, MatchCarriers.options(m, all, GUIDES, now, checkNow.contains(m.key) ? probe : null));
        }
        MatchCarriers.spread(list, out, all, GUIDES, now);
        boolean changed = false;
        for (MatchCarriers.Match m : list) {
            MatchCarriers.Options o = out.get(m.key), old = OPTIONS.get(m.key);
            if (old == null || !sameChoice(old, o)) changed = true;
            OPTIONS.put(m.key, o);
            Log.i(TAG, m.key + " " + m.homeEn + " × " + m.awayEn + " — " + o.trace);
        }
        return changed;
    }

    private static boolean sameChoice(MatchCarriers.Options a, MatchCarriers.Options b) {
        String x = a.copies.isEmpty() ? "" : a.copies.get(0).id, y = b.copies.isEmpty() ? "" : b.copies.get(0).id;
        return x.equals(y) && a.guessed == b.guessed;
    }

    /** Each broadcaster's channels, a channel's two best copies, at most 120. */
    private static List<MatchCarriers.Ch> guideList(Set<String> fams) {
        List<MatchCarriers.Ch> all = MatchCarriers.withoutHeadings(channels), out = new ArrayList<>();
        Map<String, List<MatchCarriers.Ch>> byKey = new LinkedHashMap<>();
        for (MatchCarriers.Ch c : all) {
            String fam = MatchCarriers.family(c.name);
            if (fam.isEmpty()) fam = MatchCarriers.catFamily(c);
            if (!fams.contains(fam)) continue;
            String k = MatchCarriers.aliasKey(c.name); if (k.isEmpty()) k = "#" + c.id;
            List<MatchCarriers.Ch> l = byKey.get(k); if (l == null) byKey.put(k, l = new ArrayList<>()); l.add(c);
        }
        for (List<MatchCarriers.Ch> l : byKey.values()) {
            l.sort((a, b) -> Long.compare(MatchCarriers.copyOrder(a), MatchCarriers.copyOrder(b)));
            for (int i = 0; i < Math.min(2, l.size()); i++) out.add(l.get(i));
            if (out.size() >= 120) break;
        }
        return out;
    }

    // ---------------------------------------------------------------- the subscription

    private static final java.util.regex.Pattern ADULT = java.util.regex.Pattern.compile("(?i)adult|xxx|\\+ ?18|18 ?\\+|porn|\\bsex|للكبار|إباحي|اباحي");
    private static final java.util.regex.Pattern SPORT_SECTION = java.util.regex.Pattern.compile("(?i)stc|starz|sport|ssc|bein|be in|رياض|بي ان|مباريات|thmanyah|ثمانية|mbc|shahid|شاهد");

    private static String enc(String s) throws Exception { return URLEncoder.encode(s, "UTF-8").replace("+", "%20"); }
    private static String api(XtreamAccount.Credentials a, String action) throws Exception {
        return a.server + "/player_api.php?username=" + enc(a.username) + "&password=" + enc(a.password) + "&action=" + action;
    }
    private static HttpURLConnection open(String url, int connect, int read) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(connect); c.setReadTimeout(read); c.setRequestProperty("User-Agent", "Quswis-LiveTV/1.0");
        return c;
    }
    private static String value(JsonReader r) throws IOException {
        JsonToken t = r.peek();
        if (t == JsonToken.NULL) { r.nextNull(); return ""; }
        if (t == JsonToken.STRING || t == JsonToken.NUMBER) return r.nextString();
        if (t == JsonToken.BOOLEAN) return r.nextBoolean() ? "1" : "0";
        r.skipValue(); return "";
    }

    /** The sports sections' channels (and MBC / Shahid's), section by section; adult ones never; kept 6 hours. */
    static void loadChannels(XtreamAccount.Credentials a) throws Exception {
        String who = a.server + "|" + a.username;
        if (who.equals(channelsFor) && now() - channelsAt < 6 * 3600_000L && !channels.isEmpty()) return;
        Map<String, String> sections = new LinkedHashMap<>();
        HttpURLConnection c = open(api(a, "get_live_categories"), 15000, 30000);
        try (JsonReader r = new JsonReader(new InputStreamReader(new BufferedInputStream(c.getInputStream()), "UTF-8"))) {
            r.setLenient(true);
            if (r.peek() != JsonToken.BEGIN_ARRAY) throw new IOException("categories: not a list");
            r.beginArray();
            while (r.hasNext()) {
                if (r.peek() != JsonToken.BEGIN_OBJECT) { r.skipValue(); continue; }
                String id = "", name = "";
                r.beginObject();
                while (r.hasNext()) { String k = r.nextName(); if (k.equals("category_id")) id = value(r); else if (k.equals("category_name")) name = value(r); else r.skipValue(); }
                r.endObject();
                if (!id.isEmpty() && !ADULT.matcher(name).find() && SPORT_SECTION.matcher(MatchCarriers.plain(name)).find()) sections.put(id, name);
            }
            r.endArray();
        } finally { c.disconnect(); }
        List<MatchCarriers.Ch> out = new ArrayList<>();
        for (Map.Entry<String, String> s : sections.entrySet()) {
            HttpURLConnection sc = open(api(a, "get_live_streams&category_id=" + enc(s.getKey())), 15000, 30000);
            try (JsonReader r = new JsonReader(new InputStreamReader(new BufferedInputStream(sc.getInputStream()), "UTF-8"))) {
                r.setLenient(true);
                if (r.peek() != JsonToken.BEGIN_ARRAY) { r.skipValue(); continue; }
                r.beginArray();
                while (r.hasNext()) {
                    if (r.peek() != JsonToken.BEGIN_OBJECT) { r.skipValue(); continue; }
                    String id = "", name = "", cat = "";
                    r.beginObject();
                    while (r.hasNext()) { String k = r.nextName(); if (k.equals("stream_id")) id = value(r); else if (k.equals("name")) name = value(r); else if (k.equals("category_id")) cat = value(r); else r.skipValue(); }
                    r.endObject();
                    if (!cat.isEmpty() && !cat.equals(s.getKey())) continue;
                    if (id.isEmpty() || name.trim().isEmpty() || ADULT.matcher(name).find()) continue;
                    out.add(new MatchCarriers.Ch(id, name.trim(), s.getValue()));
                }
                r.endArray();
            } catch (Exception e) { Log.w(TAG, "section " + s.getValue(), e); }
            finally { sc.disconnect(); }
        }
        channels = out; channelsFor = who; channelsAt = now();
        Log.i(TAG, out.size() + " channels in " + sections.size() + " sports sections");
    }

    /** The next programmes of [list] (three requests at a time); titles are Base64 on most panels. */
    private static Map<String, List<MatchCarriers.Prog>> fetchGuides(XtreamAccount.Credentials a, List<MatchCarriers.Ch> list) {
        Map<String, List<MatchCarriers.Prog>> fresh = new ConcurrentHashMap<>();
        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            List<Future<?>> jobs = new ArrayList<>();
            for (MatchCarriers.Ch ch : list) jobs.add(pool.submit(() -> {
                try {
                    HttpURLConnection c = open(api(a, "get_short_epg&stream_id=" + enc(ch.id) + "&limit=12"), 8000, 15000);
                    String body;
                    try (InputStream in = c.getInputStream()) { ByteArrayOutputStream b = new ByteArrayOutputStream(); byte[] buf = new byte[8192]; int n; while ((n = in.read(buf)) > 0) b.write(buf, 0, n); body = b.toString("UTF-8"); }
                    finally { c.disconnect(); }
                    JSONArray items = new JSONObject(body).optJSONArray("epg_listings");
                    if (items == null) return;
                    List<MatchCarriers.Prog> ps = new ArrayList<>();
                    for (int i = 0; i < items.length(); i++) {
                        JSONObject o = items.optJSONObject(i); if (o == null) continue;
                        long start, stop;
                        try { start = Long.parseLong(o.optString("start_timestamp")) * 1000; stop = Long.parseLong(o.optString("stop_timestamp")) * 1000; } catch (Exception e) { continue; }
                        ps.add(new MatchCarriers.Prog(decode(o.optString("title")), start, stop));
                    }
                    fresh.put(ch.id, ps);
                } catch (Exception ignored) { }
            }));
            for (Future<?> j : jobs) try { j.get(30, TimeUnit.SECONDS); } catch (Exception ignored) { }
        } finally { pool.shutdownNow(); }
        return fresh;
    }

    static String decode(String s) {
        try {
            byte[] b = android.util.Base64.decode(s.trim(), android.util.Base64.DEFAULT);
            String t = new String(b, "UTF-8");
            if (t.isEmpty() || t.indexOf('�') >= 0) return s;
            for (char c : t.toCharArray()) if (Character.isISOControl(c) && c != '\n') return s;
            return t;
        } catch (Exception e) { return s; }
    }

    /** Whether a channel's stream answers: TRUE plays, FALSE refused (HTTP error), null no answer (never counted as dead). */
    static Boolean alive(XtreamAccount.Credentials a, MatchCarriers.Ch c) {
        HttpURLConnection h = null;
        try {
            h = open(a.server + "/live/" + enc(a.username) + "/" + enc(a.password) + "/" + c.id + ".ts", 5000, 5000);
            int code = h.getResponseCode();
            if (code >= 400) return Boolean.FALSE;
            try (InputStream in = h.getInputStream()) { return in.read() >= 0 ? Boolean.TRUE : null; }
        } catch (Exception e) { return null; }
        finally { if (h != null) h.disconnect(); }
    }

    // ---------------------------------------------------------------- opening a match

    /** A channel of the center's player made of all the copies, best first: when one fails the player tries the next. */
    static LiveTvData.Channel toChannel(XtreamAccount.Credentials a, List<MatchCarriers.Ch> copies) throws Exception {
        LiveTvData.Channel c = new LiveTvData.Channel();
        MatchCarriers.Ch first = copies.get(0);
        c.id = "xtream:" + first.id; c.name = MatchCarriers.shown(first.name); c.sourceName = first.name; c.groups = first.category; c.website = a.server;
        String user = enc(a.username), pass = enc(a.password);
        for (MatchCarriers.Ch copy : copies) for (String ext : new String[]{"m3u8", "ts"}) {
            LiveTvData.Endpoint e = new LiveTvData.Endpoint();
            e.url = a.server + "/live/" + user + "/" + pass + "/" + copy.id + "." + ext; e.feed = "Xtream Live"; c.streams.add(e);
        }
        return c;
    }

    /**
     * Opens the match's channel in the center's player at once (nothing is checked or downloaded on the press). Not
     * sure of the number: the broadcaster's first channel, and Up and Down in the player go through its channels.
     */
    static void open(MainActivity host, JSONObject row) {
        Context app = host.getApplicationContext();
        MatchCarriers.Match m = match(row);
        if (m == null) return;
        if (!XtreamAccount.has(app)) { toast(host, "أضف حساب الاشتراك من إعدادات مركز البث المباشر لفتح قنوات المباريات."); return; }
        loadOverrides(app);
        List<String> table = MatchCarriers.forCompetition(m.competition);
        if (table.isEmpty()) { toast(host, "هذه البطولة ليست في جدول الناقلين؛ يمكنك إضافتها من إعدادات مركز البث المباشر."); return; }
        List<MatchCarriers.Ch> all = channels;
        if (all.isEmpty()) {
            toast(host, "جارٍ تجهيز قنوات " + MatchCarriers.name(table.get(0)) + " من اشتراكك…");
            List<JSONObject> one = new ArrayList<>(); one.add(row);
            lastRun = 0; prepare(host, one, () -> { if (!channels.isEmpty()) open(host, row); });
            return;
        }
        MatchCarriers.Options o = OPTIONS.get(m.key);
        if (o == null) o = MatchCarriers.options(m, all, GUIDES, now(), null);   // (from what is already read: no network on a press)
        List<MatchCarriers.Ch> copies = o.copies;
        if (copies.isEmpty()) {
            if ("rejected".equals(o.source)) { toast(host, "كل قنوات " + MatchCarriers.names(table) + " في اشتراكك تعرض غير هذه المباراة الآن."); Log.i(TAG, m.key + " " + o.trace); return; }
            copies = MatchCarriers.nearest(table, all);
            if (copies.isEmpty()) { toast(host, "لا توجد قنوات " + MatchCarriers.names(table) + " في اشتراكك."); return; }
        }
        try {
            XtreamAccount.Credentials a = XtreamAccount.load(app);
            String fam = MatchCarriers.family(copies.get(0).name);
            if (fam.isEmpty()) fam = o.family;
            List<MatchCarriers.Ch> sisters = MatchCarriers.familyChannels(fam, MatchCarriers.withoutHeadings(all));
            List<LiveTvData.Channel> list = new ArrayList<>(); int index = 0;
            String chosenKey = MatchCarriers.aliasKey(copies.get(0).name);
            boolean found = false;
            for (MatchCarriers.Ch s : sisters) {
                String k = MatchCarriers.aliasKey(s.name);
                if (k.equals(chosenKey)) { index = list.size(); list.add(toChannel(a, copies)); found = true; }
                else list.add(toChannel(a, MatchCarriers.familyCopies(k, MatchCarriers.withoutHeadings(all))));
            }
            if (!found) { list.add(0, toChannel(a, copies)); index = 0; }
            String title = MatchCenterData.teamName(m.homeEn) + " × " + MatchCenterData.teamName(m.awayEn);
            Log.i(TAG, "open " + m.key + " → " + copies.get(0).name + (o.guessed || !o.sure ? " (غير مؤكدة، الأعلى والأسفل بين قنوات " + MatchCarriers.name(fam) + ")" : "") + " — " + o.trace);
            if (host.liveTvDialog == null) LiveTvDialog.open(host, host.getWindow().getDecorView());
            if (host.liveTvDialog != null) host.liveTvDialog.playMatch(list, index, title);
        } catch (Exception e) {
            Log.w(TAG, "open " + m.key, e);
            toast(host, "تعذّر فتح قناة المباراة: " + e.getMessage());
        }
    }

    private static void toast(Context c, String text) { Toast.makeText(c, text, Toast.LENGTH_LONG).show(); }

    /** For the tests: forget everything read. */
    static void resetForTest() { channels = new ArrayList<>(); channelsFor = ""; channelsAt = 0; GUIDES.clear(); guidesFor = ""; guidesAt = 0; OPTIONS.clear(); STAGE.clear(); lastRun = 0; running = false; }
}
