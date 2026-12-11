package com.techgenius.tvoslauncher;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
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
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The match center's link to the subscription: each match's broadcasting channel (MatchCarriers' rules) worked out
 * ahead in the background from the broadcasters' channels and their programme guides, refreshed half an hour before
 * the kickoff and at the kickoff. Only the broadcasters' sections are read (a section that names the broadcaster, else
 * the sports sections one by one, Saudi and Arabic first, keeping only the six broadcasters' channels, until it is
 * found), and only their channels' guides. Streams are checked lightly: one channel at a time, only near the kickoff,
 * never when a match is pressed; a server that does not answer never makes a channel dead. A press opens a channel
 * within eight seconds whatever the subscription does: its number when the guides say it in time, else the
 * broadcaster's first channel; any failure is a message, never a closed app.
 */
final class MatchChannels {
    private MatchChannels() {}
    static final String TAG = "Quswis-Match";
    private static final ExecutorService WORK = Executors.newSingleThreadExecutor();
    /** Presses never wait behind the background work (a press while it runs was lost before). */
    private static final ExecutorService PRESS = Executors.newCachedThreadPool();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    /** The longest a press waits for its channel. */
    static final long PRESS_LIMIT = 8000L;

    /** The subscription read so far: its sections ({id, name}), the sections already read, the broadcasters' channels. */
    private static volatile String accountKey = "";
    /** Changes whenever what was read is dropped: a late answer for an earlier account is never kept. */
    private static volatile int generation;
    private static volatile long accountAt;
    private static volatile List<String[]> sections;
    private static final Set<String> DONE = ConcurrentHashMap.newKeySet();
    private static volatile List<MatchCarriers.Ch> channels = new ArrayList<>();
    private static final Object MERGE = new Object();
    private static final Map<String, List<MatchCarriers.Prog>> GUIDES = new ConcurrentHashMap<>();
    private static final Map<String, Long> GUIDE_AT = new ConcurrentHashMap<>();
    private static final Map<String, MatchCarriers.Options> OPTIONS = new ConcurrentHashMap<>();
    private static final Map<String, String> PRESSED = new ConcurrentHashMap<>();
    /** Other countries' sections left unread (name → «فرنسية»), for the log. */
    private static final Map<String, String> REFUSED_SECTIONS = new ConcurrentHashMap<>();
    /** The last matches looked at, newest last (key → {title, kickoff}), for «سجل المباريات». */
    private static final LinkedHashMap<String, Object[]> SEEN = new LinkedHashMap<>();
    private static int pressTicket;
    private static final Map<String, Integer> STAGE = new ConcurrentHashMap<>();
    private static volatile long lastRun;
    private static volatile boolean running;

    /** For the tests: the stream check to use instead of the network one (null: the network one). */
    static volatile MatchCarriers.Probe probeForTest;
    /** For the tests: the clock (0: the real one). */
    static volatile long nowForTest;

    /** For the tests: the last press's time to the player (ms; -1 none yet) and what it did. */
    static volatile long lastPressMillis = -1;
    static volatile String lastPressNote = "";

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
        Context c = appContext;
        if (c != null) { String shown = choices(c).getString(m.key + "|name", null); if (shown != null && savedChoice(c, m.key) != null) return shown; }
        MatchCarriers.Options o = OPTIONS.get(m.key);
        if (o == null || o.copies.isEmpty()) return MatchCarriers.name(table.get(0));
        if (o.sure && !o.guessed) return MatchCarriers.shortArabic(o.copies.get(0).name);
        return MatchCarriers.name(o.family.isEmpty() ? table.get(0) : o.family);
    }

    static String trace(JSONObject row) {
        MatchCarriers.Match m = match(row);
        return m == null ? "" : traceOfKey(m.key, m.competition);
    }

    private static String traceOfKey(String key, String competition) {
        MatchCarriers.Options o = OPTIONS.get(key); String p = PRESSED.get(key);
        String t = (o == null ? "" : o.trace) + (p == null ? "" : (o == null ? "" : " · ") + p);
        List<String> table = MatchCarriers.forCompetition(competition);
        StringBuilder secs = new StringBuilder();
        for (Map.Entry<String, String> e : REFUSED_SECTIONS.entrySet()) {
            boolean ours = false; for (String f : MatchCarriers.sectionFamilies(e.getKey())) if (table.contains(f)) ours = true;
            if (!ours) continue;
            if (secs.length() > 0) secs.append("، ");
            secs.append(e.getKey()).append(" — مرفوض: ").append(e.getValue());
        }
        return secs.length() == 0 ? t : t + (t.isEmpty() ? "" : " · ") + "أقسام دول أخرى لم تُقرأ: " + secs;
    }

    private static void seen(MatchCarriers.Match m) {
        synchronized (SEEN) {
            SEEN.remove(m.key);
            SEEN.put(m.key, new Object[]{MatchCenterData.teamName(m.homeEn) + " × " + MatchCenterData.teamName(m.awayEn), m.kickoff, m.competition});
            while (SEEN.size() > 12) SEEN.remove(SEEN.keySet().iterator().next());
        }
    }

    /** «سجل المباريات»: the log of the last matches looked at, newest first. */
    static String recentLog() {
        List<Map.Entry<String, Object[]>> list;
        synchronized (SEEN) { list = new ArrayList<>(SEEN.entrySet()); }
        if (list.isEmpty()) return "لا يوجد سجل بعد. افتح «مركز المباريات» ليُفحص كل مباراة في جدول الناقلين، ثم ارجع هنا.";
        Collections.reverse(list);
        StringBuilder b = new StringBuilder();
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("d/M h:mm a", new Locale("ar"));
        f.setTimeZone(TimeZone.getTimeZone("Asia/Riyadh"));
        for (Map.Entry<String, Object[]> e : list) {
            Object[] v = e.getValue();
            String trace = traceOfKey(e.getKey(), (String) v[2]);
            if (b.length() > 0) b.append("\n\n");
            b.append("● ").append(v[0]).append(" — ").append((Long) v[1] > 0 ? f.format(new Date((Long) v[1])) : "").append('\n')
             .append(trace.isEmpty() ? "لم يُفحص بعد." : trace.replace(" · ", "\n").replace("؛ ", "\n   ").replace("فُحصت: ", "فُحصت:\n   "));
        }
        return b.toString();
    }

    // ---------------------------------------------------------------- working every match out ahead

    /**
     * Works out the channels of [rows] in the background, then runs [changed] on the main thread when any card's channel
     * changed. Runs again only after a minute, for a new match, or when a match reaches half an hour before its kickoff or
     * its kickoff (then its broadcasters' guides are read again).
     */
    private static volatile Context appContext;

    static void prepare(Context context, List<JSONObject> rows, Runnable changed) {
        Context app = context.getApplicationContext();
        appContext = app;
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
            catch (Throwable e) { Log.w(TAG, "match channels", e); }   // (out of memory too: never a closed app)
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
        int gen = fresh(account);
        long now = now();
        // the broadcasters' guides: read once (again after 3 hours); a match's again when it reaches half an hour before and its kickoff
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
        long t0 = SystemClock.uptimeMillis();
        loadFor(account, fams, System.currentTimeMillis() + 90_000L, gen);
        int read = guides(account, fams, again, System.currentTimeMillis() + 60_000L, gen);
        Log.i(TAG, channels.size() + " channels of " + MatchCarriers.names(new ArrayList<>(fams)) + " from " + DONE.size() + " of " +
            (sections == null ? 0 : sections.size()) + " sections, " + read + " guides read, in " + (SystemClock.uptimeMillis() - t0) + " ms");
        MatchSites.refresh(System.currentTimeMillis() + 40_000L);
        List<MatchCarriers.Ch> all = MatchCarriers.relevant(MatchCarriers.withoutHeadings(channels), fams);
        MatchCarriers.Probe probe = probeForTest != null ? probeForTest : c -> alive(account, c);
        Map<String, MatchCarriers.Options> out = new HashMap<>();
        for (MatchCarriers.Match m : list) {
            MatchCarriers.Options previous = OPTIONS.get(m.key);
            if (!checkNow.contains(m.key) && previous != null && previous.trace.contains("لا تعمل")) {
                // (a channel found dead stays left until the next check time)
                out.put(m.key, previous); continue;
            }
            out.put(m.key, MatchCarriers.options(m, all, GUIDES, now, checkNow.contains(m.key) ? probe : null, MatchSites.forMatch(m)));
        }
        MatchCarriers.spread(list, out, all, GUIDES, now);
        if (gen != generation) return false;   // (another account meanwhile: this is out of date)
        boolean changed = false;
        for (MatchCarriers.Match m : list) {
            MatchCarriers.Options o = out.get(m.key), old = OPTIONS.get(m.key);
            if (old == null || !sameChoice(old, o)) changed = true;
            OPTIONS.put(m.key, o); seen(m);
            Log.i(TAG, m.key + " " + m.homeEn + " × " + m.awayEn + " — " + o.trace);
        }
        return changed;
    }

    private static boolean sameChoice(MatchCarriers.Options a, MatchCarriers.Options b) {
        String x = a.copies.isEmpty() ? "" : a.copies.get(0).id, y = b.copies.isEmpty() ? "" : b.copies.get(0).id;
        return x.equals(y) && a.guessed == b.guessed;
    }

    // ---------------------------------------------------------------- the subscription: the broadcasters' sections only

    private static final java.util.regex.Pattern ADULT = java.util.regex.Pattern.compile("(?i)adult|xxx|\\+ ?18|18 ?\\+|porn|\\bsex|للكبار|إباحي|اباحي");

    /** Another account, or six hours on: everything is read again. */
    private static synchronized int fresh(XtreamAccount.Credentials a) {
        String who = a.server + "|" + a.username;
        if (who.equals(accountKey) && System.currentTimeMillis() - accountAt < 6 * 3600_000L) return generation;
        if (!who.equals(accountKey)) { OPTIONS.clear(); STAGE.clear(); PRESSED.clear(); REFUSED_SECTIONS.clear(); }
        generation++;
        sections = null; DONE.clear(); channels = new ArrayList<>(); GUIDES.clear(); GUIDE_AT.clear();
        accountKey = who; accountAt = System.currentTimeMillis();
        return generation;
    }

    private static String enc(String s) throws Exception { return URLEncoder.encode(s, "UTF-8").replace("+", "%20"); }
    private static String api(XtreamAccount.Credentials a, String action) throws Exception {
        return a.server + "/player_api.php?username=" + enc(a.username) + "&password=" + enc(a.password) + "&action=" + action;
    }
    private static HttpURLConnection open(String url, int connect, int read) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(Math.max(1, connect)); c.setReadTimeout(Math.max(1, read)); c.setRequestProperty("User-Agent", "Quswis-LiveTV/1.0");
        return c;
    }
    /** A request that never outlives [deadline]. */
    private static HttpURLConnection open(String url, long deadline) throws Exception {
        long left = deadline - System.currentTimeMillis();
        if (left <= 0) throw new IOException("out of time");
        return open(url, (int) Math.min(8000, left), (int) Math.min(15000, left));
    }
    private static void inTime(long deadline) throws IOException { if (System.currentTimeMillis() > deadline) throw new IOException("out of time"); }
    private static String value(JsonReader r) throws IOException {
        JsonToken t = r.peek();
        if (t == JsonToken.NULL) { r.nextNull(); return ""; }
        if (t == JsonToken.STRING || t == JsonToken.NUMBER) return r.nextString();
        if (t == JsonToken.BOOLEAN) return r.nextBoolean() ? "1" : "0";
        r.skipValue(); return "";
    }

    /** The subscription's sections ({id, name}), adult ones never; read once. */
    private static List<String[]> sections(XtreamAccount.Credentials a, long deadline, int gen) throws Exception {
        List<String[]> known = sections;
        if (known != null) return known;
        List<String[]> out = new ArrayList<>();
        HttpURLConnection c = open(api(a, "get_live_categories"), deadline);
        try (JsonReader r = new JsonReader(new InputStreamReader(new BufferedInputStream(c.getInputStream()), "UTF-8"))) {
            r.setLenient(true);
            if (r.peek() != JsonToken.BEGIN_ARRAY) throw new IOException("categories: not a list");
            r.beginArray();
            while (r.hasNext()) {
                inTime(deadline);
                if (r.peek() != JsonToken.BEGIN_OBJECT) { r.skipValue(); continue; }
                String id = "", name = "";
                r.beginObject();
                while (r.hasNext()) { String k = r.nextName(); if (k.equals("category_id")) id = value(r); else if (k.equals("category_name")) name = value(r); else r.skipValue(); }
                r.endObject();
                if (!id.isEmpty() && !ADULT.matcher(name).find()) out.add(new String[]{id, name});
            }
            r.endArray();
        } finally { c.disconnect(); }
        if (gen == generation) sections = out;
        return out;
    }

    /** The broadcasters (of the six) not found yet among the channels read. */
    private static List<String> missing(Collection<String> fams) {
        List<String> out = new ArrayList<>(); List<MatchCarriers.Ch> all = MatchCarriers.allowed(channels);   // (other countries' copies do not count)
        for (String f : fams) if (!MatchCarriers.hasFamily(f, all)) out.add(f);
        return out;
    }

    /**
     * Reads only what [fams] need: first the sections that name a missing broadcaster (all their channels), then the
     * sports sections, Saudi and Arabic first (only the six broadcasters' channels kept), three at a time, stopping as
     * soon as every broadcaster is found or at [deadline].
     */
    static void loadFor(XtreamAccount.Credentials a, Collection<String> fams, long deadline, int gen) throws Exception {
        List<String> missing = missing(fams);
        if (missing.isEmpty()) return;
        List<String[]> secs = sections(a, deadline, gen);
        List<String[]> named = new ArrayList<>(), rest = new ArrayList<>();
        for (String[] s : secs) {
            if (DONE.contains(s[0])) continue;
            Set<String> f = MatchCarriers.sectionFamilies(s[1]);
            String foreign = MatchCarriers.foreignSection(s[1]);
            if (foreign != null) {   // another country's section: never read (Arabic copies only)
                if (!f.isEmpty()) REFUSED_SECTIONS.put(s[1], foreign);
                continue;
            }
            boolean mine = false; for (String x : missing) if (f.contains(x)) { mine = true; break; }
            if (mine) named.add(s); else if (MatchCarriers.sectionOrder(s[1]) >= 0) rest.add(s);
        }
        // «AR|» sections first (all of them), then other Arabic ones, then the rest; the sports sections only when none names it
        List<List<String[]>> tiers = new ArrayList<>();
        for (int r = 0; r < 3; r++) { List<String[]> t = new ArrayList<>(); for (String[] x : named) if (MatchCarriers.sectionRank(x[1]) == r) t.add(x); tiers.add(t); }
        rest.sort(Comparator.<String[]>comparingInt(x -> MatchCarriers.sectionRank(x[1])).thenComparingInt(x -> MatchCarriers.sectionOrder(x[1])));
        tiers.add(rest);
        Set<String> keepAll = new HashSet<>(); for (String[] x : named) keepAll.add(x[0]);
        for (int t = 0; t < tiers.size() && !missing.isEmpty(); t++) {
            List<String[]> queue = tiers.get(t);
            for (int i = 0; i < queue.size() && System.currentTimeMillis() < deadline; i += 3) {
                if (gen != generation) return;
                readSections(a, queue.subList(i, Math.min(i + 3, queue.size())), keepAll, deadline, gen);
                if (t > 0 && missing(fams).isEmpty()) break;   // («AR|» sections are read in full: every Arabic copy)
            }
            missing = missing(fams);
        }
        if (!missing.isEmpty()) Log.i(TAG, "not found: " + MatchCarriers.names(missing) + " (" + DONE.size() + " of " + secs.size() + " sections read)");
    }

    private static void readSections(XtreamAccount.Credentials a, List<String[]> batch, Set<String> keepAll, long deadline, int gen) {
        ExecutorService pool = Executors.newFixedThreadPool(Math.max(1, batch.size()));
        try {
            List<Future<List<MatchCarriers.Ch>>> jobs = new ArrayList<>();
            for (String[] s : batch) jobs.add(pool.submit(() -> readSection(a, s[0], s[1], keepAll.contains(s[0]), deadline)));
            for (int i = 0; i < jobs.size(); i++) {
                long left = deadline - System.currentTimeMillis();
                if (left <= 0) break;
                try { List<MatchCarriers.Ch> got = jobs.get(i).get(left, TimeUnit.MILLISECONDS); synchronized (MatchChannels.class) { if (gen != generation) return; merge(got); DONE.add(batch.get(i)[0]); } }
                catch (Throwable e) { Log.w(TAG, "section " + batch.get(i)[1] + ": " + e); }
            }
        } finally { pool.shutdownNow(); }
    }

    private static void merge(List<MatchCarriers.Ch> found) {
        if (found.isEmpty()) return;
        synchronized (MERGE) {
            List<MatchCarriers.Ch> now = new ArrayList<>(channels); Set<String> ids = new HashSet<>();
            for (MatchCarriers.Ch c : now) ids.add(c.id);
            for (MatchCarriers.Ch c : found) if (ids.add(c.id)) now.add(c);
            channels = now;
        }
    }

    /** The six broadcasters' names, cheaply, before the full rules look at a name. */
    private static final java.util.regex.Pattern MAYBE = java.util.regex.Pattern.compile(
        "(?i)th?a?ma?n|thmn|ثمان|be ?in|بي ?[اإ]ن|starz|ستارز|\\bstc|[اإ]س ?تي ?سي|mbc|[اإ]م ?بي ?سي|shahid|شاهد|[^\\x00-\\x7f\\u0600-\\u06ff]");

    /** One section's channels (all of them, or only the six broadcasters'), streamed: a big section never sits in memory. */
    private static List<MatchCarriers.Ch> readSection(XtreamAccount.Credentials a, String id, String name, boolean all, long deadline) throws Exception {
        List<MatchCarriers.Ch> out = new ArrayList<>();
        HttpURLConnection sc = open(api(a, "get_live_streams&category_id=" + enc(id)), deadline);
        try (JsonReader r = new JsonReader(new InputStreamReader(new BufferedInputStream(sc.getInputStream()), "UTF-8"))) {
            r.setLenient(true);
            if (r.peek() != JsonToken.BEGIN_ARRAY) return out;
            r.beginArray();
            while (r.hasNext()) {
                inTime(deadline);
                if (r.peek() != JsonToken.BEGIN_OBJECT) { r.skipValue(); continue; }
                String sid = "", n = "", cat = "";
                r.beginObject();
                while (r.hasNext()) { String k = r.nextName(); if (k.equals("stream_id")) sid = value(r); else if (k.equals("name")) n = value(r); else if (k.equals("category_id")) cat = value(r); else r.skipValue(); }
                r.endObject();
                if (!cat.isEmpty() && !cat.equals(id)) continue;
                n = n.trim();
                if (sid.isEmpty() || n.isEmpty() || ADULT.matcher(n).find()) continue;
                if (!all) {
                    if (!MAYBE.matcher(n).find()) continue;
                    String k = MatchCarriers.aliasKey(n); boolean ours = false;
                    for (String f : MatchCarriers.IDS) if (k.startsWith(f)) { ours = true; break; }
                    if (!ours) continue;
                }
                out.add(new MatchCarriers.Ch(sid, n, name));
            }
            r.endArray();
        } finally { sc.disconnect(); }
        return out;
    }

    /** Each broadcaster's channels, a channel's two best copies, at most 80. */
    private static List<MatchCarriers.Ch> guideList(Collection<String> fams) {
        List<MatchCarriers.Ch> all = MatchCarriers.allowed(MatchCarriers.relevant(MatchCarriers.withoutHeadings(channels), fams)), out = new ArrayList<>();
        Map<String, List<MatchCarriers.Ch>> byKey = new LinkedHashMap<>();
        for (MatchCarriers.Ch c : all) {
            String k = MatchCarriers.aliasKey(c.name); if (k.isEmpty()) k = "#" + c.id;
            List<MatchCarriers.Ch> l = byKey.get(k); if (l == null) byKey.put(k, l = new ArrayList<>()); l.add(c);
        }
        for (List<MatchCarriers.Ch> l : byKey.values()) {
            l.sort((x, y) -> Long.compare(MatchCarriers.copyOrder(x), MatchCarriers.copyOrder(y)));
            for (int i = 0; i < Math.min(2, l.size()); i++) out.add(l.get(i));
            if (out.size() >= 80) break;
        }
        return out;
    }

    /**
     * The guides of [fams]' channels not read yet (or read over 3 hours ago; [again]'s read anew), four at a time,
     * until [deadline]; returns how many were read.
     */
    private static int guides(XtreamAccount.Credentials a, Collection<String> fams, Collection<String> again, long deadline, int gen) {
        List<MatchCarriers.Ch> need = new ArrayList<>();
        Set<String> anew = new HashSet<>(again);
        long now = System.currentTimeMillis();
        for (MatchCarriers.Ch c : guideList(fams)) {
            Long at = GUIDE_AT.get(c.id);
            boolean renew = !anew.isEmpty() && anew.contains(MatchCarriers.family(c.name).isEmpty() ? MatchCarriers.catFamily(c) : MatchCarriers.family(c.name));
            if (at == null || now - at > 3 * 3600_000L || renew) need.add(c);
        }
        if (need.isEmpty()) return 0;
        int[] read = {0};
        ExecutorService pool = Executors.newFixedThreadPool(Math.min(4, need.size()));
        try {
            List<Future<?>> jobs = new ArrayList<>();
            for (MatchCarriers.Ch ch : need) jobs.add(pool.submit(() -> {
                try {
                    List<MatchCarriers.Prog> ps = readGuide(a, ch.id, deadline);
                    synchronized (MatchChannels.class) { if (gen != generation) return; GUIDES.put(ch.id, ps); GUIDE_AT.put(ch.id, System.currentTimeMillis()); }
                    synchronized (read) { read[0]++; }
                } catch (Throwable ignored) { }
            }));
            for (Future<?> j : jobs) {
                long left = deadline - System.currentTimeMillis();
                if (left <= 0) break;
                try { j.get(left, TimeUnit.MILLISECONDS); } catch (Throwable ignored) { }
            }
        } finally { pool.shutdownNow(); }
        synchronized (read) { return read[0]; }
    }

    /** A channel's next programmes, streamed (a guide of any size; titles are Base64 on most panels), at most 60. */
    private static List<MatchCarriers.Prog> readGuide(XtreamAccount.Credentials a, String id, long deadline) throws Exception {
        List<MatchCarriers.Prog> ps = new ArrayList<>();
        HttpURLConnection c = open(api(a, "get_short_epg&stream_id=" + enc(id) + "&limit=12"), deadline);
        try (JsonReader r = new JsonReader(new InputStreamReader(new BufferedInputStream(c.getInputStream()), "UTF-8"))) {
            r.setLenient(true);
            if (r.peek() != JsonToken.BEGIN_OBJECT) return ps;
            r.beginObject();
            while (r.hasNext()) {
                if (!r.nextName().equals("epg_listings") || r.peek() != JsonToken.BEGIN_ARRAY) { r.skipValue(); continue; }
                r.beginArray();
                while (r.hasNext()) {
                    inTime(deadline);
                    if (r.peek() != JsonToken.BEGIN_OBJECT || ps.size() >= 60) { r.skipValue(); continue; }
                    String title = "", start = "", stop = "";
                    r.beginObject();
                    while (r.hasNext()) { String k = r.nextName(); if (k.equals("title")) title = value(r); else if (k.equals("start_timestamp")) start = value(r); else if (k.equals("stop_timestamp")) stop = value(r); else r.skipValue(); }
                    r.endObject();
                    try { ps.add(new MatchCarriers.Prog(decode(title), Long.parseLong(start) * 1000, Long.parseLong(stop) * 1000)); } catch (NumberFormatException ignored) { }
                }
                r.endArray();
            }
        } finally { c.disconnect(); }
        return ps;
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

    /** What a press opens: the broadcaster's channels for Up and Down, the one to start on; or a message. */
    private static final class Plan {
        final List<LiveTvData.Channel> list; final int index; final String chosen, note, error; final boolean sure;
        /** No number from anywhere: the viewer picks among [list] ([labels]: each channel and what its guide says). */
        boolean pick; String[] labels; String broadcaster = "";
        Plan(List<LiveTvData.Channel> list, int index, String chosen, boolean sure, String note, String error) {
            this.list = list; this.index = index; this.chosen = chosen; this.sure = sure; this.note = note; this.error = error;
        }
        static Plan error(String message) { return new Plan(null, 0, "", false, "", message); }
    }

    /** The broadcaster's channels to pick from (one channel only: opened, not sure). */
    private static Plan picker(XtreamAccount.Credentials a, MatchCarriers.Match m, String fam, List<MatchCarriers.Ch> mine, String note) throws Exception {
        List<MatchCarriers.Ch> sisters = MatchCarriers.familyChannels(fam, mine);
        if (sisters.isEmpty()) {
            List<MatchCarriers.Ch> one = MatchCarriers.familyCopies(fam, mine);
            if (one.isEmpty()) return null;
            return plan(a, m, one, fam, mine, false, note);
        }
        List<LiveTvData.Channel> list = new ArrayList<>(); String[] labels = new String[sisters.size()];
        for (int i = 0; i < sisters.size(); i++) {
            List<MatchCarriers.Ch> copies = MatchCarriers.familyCopies(MatchCarriers.aliasKey(sisters.get(i).name), mine);
            list.add(toChannel(a, copies));
            labels[i] = MatchCarriers.shortArabic(sisters.get(i).name) + "   —   " + MatchCarriers.guideNote(copies, GUIDES, m, now());
        }
        if (list.size() == 1) return plan(a, m, MatchCarriers.familyCopies(MatchCarriers.aliasKey(sisters.get(0).name), mine), fam, mine, false, note);
        Plan p = new Plan(list, 0, sisters.get(0).name, false, note, null);
        p.pick = true; p.labels = labels; p.broadcaster = MatchCarriers.name(fam);
        return p;
    }

    // ---------------------------------------------------------------- the viewer's own choice for a match

    /** How long a channel reached with Up or Down must stay on to be kept for the match (shorter in the tests). */
    static volatile long rememberAfter = 60_000L;

    private static SharedPreferences choices(Context c) { return c.getApplicationContext().getSharedPreferences("match_choice", Context.MODE_PRIVATE); }

    /** Keeps [channelName]'s channel («thmanyah2») for the match [key]: opened at once next time. */
    static void remember(Context c, String key, String channelName) {
        try {
            String k = MatchCarriers.aliasKey(channelName);
            if (key == null || k.isEmpty()) return;
            choices(c).edit().putString(key, k).putString(key + "|name", MatchCarriers.shortArabic(channelName)).putLong(key + "|at", System.currentTimeMillis()).apply();
            PRESSED.put(key, "اختيارك المحفوظ: " + MatchCarriers.shortArabic(channelName));
            Log.i(TAG, "remembered " + key + " → " + k);
        } catch (Throwable ignored) { }
    }

    /** The channel kept for the match («thmanyah2»), or null; a choice older than a day is forgotten. */
    static String savedChoice(Context c, String key) {
        try {
            SharedPreferences p = choices(c);
            String k = p.getString(key, null);
            if (k == null) return null;
            if (System.currentTimeMillis() - p.getLong(key + "|at", 0) > 24 * 3600_000L) { p.edit().remove(key).remove(key + "|at").remove(key + "|name").apply(); return null; }
            return k;
        } catch (Throwable e) { return null; }
    }

    static void forgetChoicesForTest(Context c) { choices(c).edit().clear().commit(); }

    /** For the tests: the picker on screen (null: none), its lines, and choosing one. */
    static volatile android.app.AlertDialog pickerForTest;
    static volatile String[] pickerLabelsForTest;
    private static volatile java.util.function.IntConsumer pickerChoice;
    static void chooseForTest(int i) { java.util.function.IntConsumer c = pickerChoice; if (c != null) c.accept(i); }

    private static Plan plan(XtreamAccount.Credentials a, MatchCarriers.Match m, List<MatchCarriers.Ch> copies, String fam, List<MatchCarriers.Ch> mine, boolean sure, String note) throws Exception {
        String f = MatchCarriers.family(copies.get(0).name);
        if (f.isEmpty()) f = fam;
        List<MatchCarriers.Ch> sisters = MatchCarriers.familyChannels(f, mine);
        List<LiveTvData.Channel> list = new ArrayList<>(); int index = 0; boolean found = false;
        String chosenKey = MatchCarriers.aliasKey(copies.get(0).name);
        for (MatchCarriers.Ch s : sisters) {
            String k = MatchCarriers.aliasKey(s.name);
            if (k.equals(chosenKey)) { index = list.size(); list.add(toChannel(a, copies)); found = true; }
            else list.add(toChannel(a, MatchCarriers.familyCopies(k, mine)));
        }
        if (!found) { list.add(0, toChannel(a, copies)); index = 0; }
        return new Plan(list, index, copies.get(0).name, sure, note, null);
    }

    /** The press's work, off the main thread: the broadcasters' channels by 5.5 s, their guides by 7 s; [early] what to open if late. */
    private static Plan work(Context app, MatchCarriers.Match m, List<String> table, long wallStart, AtomicReference<Plan> early) throws Exception {
        XtreamAccount.Credentials a = XtreamAccount.load(app);
        if (a == null) return Plan.error("أضف حساب الاشتراك من إعدادات مركز البث المباشر لفتح قنوات المباريات.");
        int gen = fresh(a);
        try { loadFor(a, table, wallStart + 5500, gen); }
        catch (Exception e) { Log.w(TAG, "press: sections " + e); if (channels.isEmpty()) return Plan.error("تعذّر الوصول إلى أقسام اشتراكك: " + e.getMessage()); }
        List<MatchCarriers.Ch> mine = MatchCarriers.allowed(MatchCarriers.relevant(MatchCarriers.withoutHeadings(channels), table));
        String who = MatchCarriers.names(table);
        if (mine.isEmpty()) return Plan.error(System.currentTimeMillis() >= wallStart + 5500
            ? "لم يرسل اشتراكك قنوات " + who + " في الوقت؛ جرّب مرة ثانية بعد قليل."
            : "لا توجد قنوات " + who + " في أقسام الرياضة في اشتراكك.");
        // the viewer's own choice for this match first
        String saved = savedChoice(app, m.key);
        if (saved != null) {
            List<MatchCarriers.Ch> mineSaved = MatchCarriers.familyCopies(saved, mine);
            if (!mineSaved.isEmpty()) return plan(a, m, mineSaved, MatchCarriers.trimDigits(saved), mine, true, "اختيارك المحفوظ لهذه المباراة");
        }
        String firstFam = table.get(0);
        for (String f : table) if (!MatchCarriers.familyChannels(f, mine).isEmpty() || !MatchCarriers.familyCopies(f, mine).isEmpty()) { firstFam = f; break; }
        Plan late = picker(a, m, firstFam, mine, "لم يصل رقمها خلال ٨ ثوانٍ: اختر القناة");
        if (late != null) early.set(late);
        MatchCarriers.Options o = OPTIONS.get(m.key);
        if (o == null || !o.sure) {
            // the sites (with their own time) and the guides, at the same time
            Thread sites = new Thread(() -> { try { MatchSites.refresh(wallStart + 6500); } catch (Throwable ignored) { } }, "quswis-match-sites");
            java.util.concurrent.atomic.AtomicInteger got = new java.util.concurrent.atomic.AtomicInteger();
            Thread guide = new Thread(() -> { try { got.set(guides(a, table, Collections.<String>emptyList(), wallStart + 7000, gen)); } catch (Throwable ignored) { } }, "quswis-match-guides");
            sites.start(); guide.start();
            try {
                sites.join(Math.max(1, wallStart + 6600 - System.currentTimeMillis()));
                // a site named a channel: its guide only confirms or refuses it, so it is waited for two seconds at most
                boolean named = false; for (String[] x : MatchSites.forMatch(m)) if (!x[1].isEmpty()) named = true;
                long until = named ? Math.min(System.currentTimeMillis() + 2000, wallStart + 7000) : wallStart + 7000;
                guide.join(Math.max(1, until - System.currentTimeMillis()));
            } catch (InterruptedException ignored) { }
            int read = got.get();
            MatchCarriers.Options fresh = MatchCarriers.options(m, mine, GUIDES, now(), null, MatchSites.forMatch(m));   // (no stream is checked on a press)
            if (o == null || fresh.sure) { o = fresh; OPTIONS.put(m.key, o); }
            Log.i(TAG, "press " + m.key + ": " + mine.size() + " channels of " + who + ", " + read + " guides read now — " + fresh.trace);
        }
        if (o.copies.isEmpty() && "rejected".equals(o.source)) { Log.i(TAG, m.key + " " + o.trace); return Plan.error("كل قنوات " + who + " في اشتراكك تعرض غير هذه المباراة الآن."); }
        if (!o.copies.isEmpty() && o.sure && !o.guessed) return plan(a, m, o.copies, o.family.isEmpty() ? table.get(0) : o.family, mine, true, o.trace);
        // no number from the sites or the guides: the viewer picks
        Plan p = picker(a, m, o.family.isEmpty() ? firstFam : o.family, mine, o.trace);
        if (p == null) p = picker(a, m, firstFam, mine, o.trace);
        return p != null ? p : Plan.error("لا توجد قنوات " + who + " في اشتراكك.");
    }

    /**
     * Opens the match's channel in the center's player within eight seconds (nothing heavy on the main thread; no
     * stream checked on a press). Not sure of the number: the broadcaster's first channel, and Up and Down in the
     * player go through its channels. Anything that fails is a message.
     */
    static void open(MainActivity host, JSONObject row) {
        try {
            Context app = host.getApplicationContext();
            appContext = app;
            MatchCarriers.Match m = match(row);
            if (m == null) return;
            if (!XtreamAccount.has(app)) { toast(host, "أضف حساب الاشتراك من إعدادات مركز البث المباشر لفتح قنوات المباريات."); return; }
            loadOverrides(app);
            List<String> table = MatchCarriers.forCompetition(m.competition);
            seen(m);
            if (table.isEmpty()) { toast(host, "هذه البطولة ليست في جدول الناقلين؛ يمكنك إضافتها من إعدادات مركز البث المباشر."); return; }
            final int ticket = ++pressTicket;
            final long started = SystemClock.uptimeMillis(), wallStart = System.currentTimeMillis();
            final String who = MatchCarriers.names(table);
            final AtomicBoolean shown = new AtomicBoolean();
            final AtomicReference<Plan> early = new AtomicReference<>();
            toast(host, "جارٍ فتح قناة المباراة على " + who + "…");
            PRESS.execute(() -> {
                Plan p;
                try { p = work(app, m, table, wallStart, early); }
                catch (Throwable e) { Log.w(TAG, "press " + m.key, e); p = early.get() != null ? early.get() : Plan.error("تعذّر تجهيز قناة المباراة: " + e); }
                Plan done = p;
                MAIN.post(() -> deliver(host, m, ticket, shown, done, started));
            });
            MAIN.postDelayed(() -> {
                Plan e = early.get();
                deliver(host, m, ticket, shown, e != null ? e : Plan.error("لم يرسل اشتراكك قنوات " + who + " خلال ٨ ثوانٍ؛ جرّب مرة ثانية بعد قليل."), started);
            }, PRESS_LIMIT);
        } catch (Throwable e) {
            Log.w(TAG, "press", e);
            toast(host, "تعذّر فتح قناة المباراة: " + e);
        }
    }

    private static void deliver(MainActivity host, MatchCarriers.Match m, int ticket, AtomicBoolean shown, Plan p, long started) {
        if (ticket != pressTicket || shown.getAndSet(true)) return;
        long ms = SystemClock.uptimeMillis() - started;
        try {
            if (host.isFinishing() || host.isDestroyed()) return;
            if (p.error != null) {
                lastPressMillis = ms; lastPressNote = "error: " + p.error;
                PRESSED.put(m.key, "آخر ضغطة: " + p.error);
                Log.i(TAG, "press " + m.key + " — " + p.error + " (" + ms + " ms)");
                toast(host, p.error);
                return;
            }
            String title = MatchCenterData.teamName(m.homeEn) + " × " + MatchCenterData.teamName(m.awayEn);
            if (p.pick) { showPicker(host, m, p, title, ms); return; }
            String said = "آخر ضغطة: فُتحت " + MatchCarriers.shortArabic(p.chosen) + " خلال " + String.format(Locale.US, "%.1f", ms / 1000.0) + " ث" + (p.note.startsWith("اختيارك") ? " (اختيارك المحفوظ)" : p.sure ? " (مؤكدة)" : " (غير مؤكدة)");
            PRESSED.put(m.key, said);
            lastPressMillis = ms; lastPressNote = p.chosen + (p.sure ? " sure" : " unsure");
            Log.i(TAG, "open " + m.key + " → " + p.chosen + " in " + ms + " ms" + (p.sure ? "" : " (غير مؤكدة، الأعلى والأسفل بين قنوات الناقل)") + " — " + p.note);
            if (host.liveTvDialog == null) LiveTvDialog.open(host, host.getWindow().getDecorView());
            if (host.liveTvDialog != null) host.liveTvDialog.playMatch(p.list, p.index, title, m.key);
        } catch (Throwable e) {
            Log.w(TAG, "open " + m.key, e);
            lastPressMillis = ms; lastPressNote = "error: " + e;
            toast(host, "تعذّر فتح قناة المباراة: " + e.getMessage());
        }
    }

    /** No number from anywhere: a small list of the broadcaster's channels (and what each guide says); the one picked is kept for the match. */
    private static void showPicker(MainActivity host, MatchCarriers.Match m, Plan p, String title, long ms) {
        lastPressMillis = ms; lastPressNote = "picker " + p.list.size();
        PRESSED.put(m.key, "آخر ضغطة: لا رقم من المواقع ولا الدليل، فُتحت قائمة قنوات " + p.broadcaster + " للاختيار");
        Log.i(TAG, "press " + m.key + " → picker of " + p.list.size() + " channels in " + ms + " ms — " + p.note);
        android.app.AlertDialog.Builder b = new android.app.AlertDialog.Builder(host, android.R.style.Theme_DeviceDefault_Dialog_Alert);
        b.setTitle("اختر قناة " + p.broadcaster + " لمباراة " + title);
        java.util.function.IntConsumer choose = which -> {
            try {
                android.app.AlertDialog d = pickerForTest;
                pickerForTest = null; pickerLabelsForTest = null; pickerChoice = null;
                if (d != null && d.isShowing()) d.dismiss();
                if (which < 0 || which >= p.list.size() || host.isFinishing()) return;
                remember(host, m.key, p.list.get(which).sourceName);
                if (host.liveTvDialog == null) LiveTvDialog.open(host, host.getWindow().getDecorView());
                if (host.liveTvDialog != null) host.liveTvDialog.playMatch(p.list, which, title, m.key);
            } catch (Throwable e) { Log.w(TAG, "picker", e); toast(host, "تعذّر فتح القناة: " + e.getMessage()); }
        };
        b.setItems(p.labels, (d, which) -> choose.accept(which));
        b.setNegativeButton("إلغاء", (d, w) -> { pickerForTest = null; pickerLabelsForTest = null; pickerChoice = null; });
        android.app.AlertDialog dialog = b.create();
        pickerChoice = choose; pickerLabelsForTest = p.labels; pickerForTest = dialog;
        dialog.show();
    }

    private static void toast(Context c, String text) { try { Toast.makeText(c, text, Toast.LENGTH_LONG).show(); } catch (Throwable ignored) { } }

    /** For the tests: forget everything read. */
    static void resetForTest() {
        synchronized (MatchChannels.class) { generation++; accountKey = ""; accountAt = 0; sections = null; }
        DONE.clear(); channels = new ArrayList<>(); GUIDES.clear(); GUIDE_AT.clear(); OPTIONS.clear(); STAGE.clear(); PRESSED.clear(); REFUSED_SECTIONS.clear();
        synchronized (SEEN) { SEEN.clear(); }
        lastRun = 0; running = false; lastPressMillis = -1; lastPressNote = "";
        MatchSites.resetForTest();
        Context c = appContext; if (c != null) forgetChoicesForTest(c);
    }
}
