package com.techgenius.tvoslauncher;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Which channel shows a match, as three sites write it: Yallakora first, then Kooora's broadcast schedule, then
 * FotMob's TV guide (ported from OUSWIS Glass TV's ChannelHints, read only there; FotMob's reader is new). Only read
 * on background threads, each address at most once in 30 minutes (failures too); anything that goes wrong only means
 * the site gave nothing, and the log says so.
 */
final class MatchSites {
    private MatchSites() {}

    static final String YALLA = "يلا كورة", KOOORA = "كووورة", FOTMOB = "فوت موب";
    static final String[] SITES = {YALLA, KOOORA, FOTMOB};
    private static final long TTL = 30 * 60_000L;
    private static final int MAX_BYTES = 3_000_000;

    /** One match of a site: the teams as the site writes them, the channel text, the kickoff (0 when not known). */
    static final class Row {
        final String site, home, away, channel; final long kickoff;
        Row(String site, String home, String away, String channel, long kickoff) { this.site = site; this.home = home; this.away = away; this.channel = channel == null ? "" : channel.trim(); this.kickoff = kickoff; }
    }

    /** For the emulator test: a stand-in for the three sites (http://10.0.2.2:port); null for the real sites. */
    static volatile String testBase;
    private static volatile List<Row> rows = new ArrayList<>();
    private static final Map<String, Long> FETCHED = new ConcurrentHashMap<>();
    /** Each address's last problem («HTTP 403», «الصفحة لم تُفهم»), for the log. */
    private static final Map<String, String> PROBLEM = new ConcurrentHashMap<>();
    private static final ReentrantLock LOCK = new ReentrantLock();

    static void resetForTest() { rows = new ArrayList<>(); FETCHED.clear(); PROBLEM.clear(); }

    // ---------------------------------------------------------------- reading (background threads only)

    /** Reads what is older than 30 minutes, until [deadline]; another thread reading meanwhile is waited for until then. */
    static void refresh(long deadline) {
        try {
            long left = deadline - System.currentTimeMillis();
            if (left <= 0 || !LOCK.tryLock(left, TimeUnit.MILLISECONDS)) return;
        } catch (InterruptedException e) { return; }
        try {
            String base = testBase;
            List<Row> all = new ArrayList<>(rows);
            boolean changed = false;
            for (String site : SITES) {
                for (String day : site.equals(YALLA) ? days() : Collections.singletonList("")) {
                    String key = site + "|" + day + "|" + base;
                    Long at = FETCHED.get(key);
                    if (at != null && System.currentTimeMillis() - at < TTL) continue;
                    if (System.currentTimeMillis() >= deadline) return;
                    FETCHED.put(key, System.currentTimeMillis());
                    try {
                        String html = get(url(site, day, base), deadline);
                        List<Row> parsed = site.equals(YALLA) ? parseYalla(html, day) : site.equals(KOOORA) ? parseKooora(html) : parseFotmob(html);
                        if (parsed.isEmpty()) { PROBLEM.put(site, "لم تُفهم الصفحة أو لا مباريات فيها"); continue; }
                        PROBLEM.remove(site);
                        all.removeIf(r -> r.site.equals(site) && (!site.equals(YALLA) || sameDay(r, day)));
                        all.addAll(parsed);
                        changed = true;
                    } catch (Throwable t) {
                        String m = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
                        PROBLEM.put(site, "تعذّرت القراءة (" + (m.length() > 40 ? m.substring(0, 40) : m) + ")");
                    }
                }
            }
            if (changed) rows = all;
        } finally { LOCK.unlock(); }
    }

    private static boolean sameDay(Row r, String day) {
        if (r.kickoff <= 0) return false;
        Calendar c = Calendar.getInstance(TimeZone.getTimeZone("Africa/Cairo")); c.setTimeInMillis(r.kickoff);
        return String.format(Locale.US, "%04d-%02d-%02d", c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH)).equals(day);
    }

    /** Today and tomorrow (Riyadh). */
    private static List<String> days() {
        List<String> out = new ArrayList<>();
        Calendar cal = Calendar.getInstance(TimeZone.getTimeZone("Asia/Riyadh"));
        for (int i = 0; i < 2; i++) {
            out.add(String.format(Locale.US, "%04d-%02d-%02d", cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH)));
            cal.add(Calendar.DAY_OF_MONTH, 1);
        }
        return out;
    }

    private static String url(String site, String day, String base) {
        if (site.equals(YALLA)) {
            String u = base != null ? base + "/yallakora/match-center" : "https://www.yallakora.com/match-center";
            return u + "?date=" + day.substring(5, 7) + "/" + day.substring(8, 10) + "/" + day.substring(0, 4);
        }
        if (site.equals(KOOORA)) return base != null ? base + "/kooora/schedule"
            : "https://www.kooora.com/%D8%A3%D8%AD%D8%AF%D8%A7%D8%AB-%D8%B1%D9%8A%D8%A7%D8%B6%D9%8A%D8%A9/%D9%83%D8%B1%D8%A9-%D8%A7%D9%84%D9%82%D8%AF%D9%85"; // «جدول البث»
        return base != null ? base + "/fotmob/tv-guide" : "https://www.fotmob.com/ar/tv-guide/me";
    }

    private static String get(String address, long deadline) throws Exception {
        long left = deadline - System.currentTimeMillis();
        if (left <= 0) throw new java.io.IOException("out of time");
        HttpURLConnection c = (HttpURLConnection) new URL(address).openConnection();
        c.setConnectTimeout((int) Math.min(8000, left));
        c.setReadTimeout((int) Math.min(12000, left));
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14; TV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36");
        c.setRequestProperty("Accept-Language", "ar,en;q=0.8");
        try {
            int code = c.getResponseCode();
            if (code != 200) throw new java.io.IOException("HTTP " + code);
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[16384]; int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    if (out.size() > MAX_BYTES) throw new java.io.IOException("too large");
                    if (System.currentTimeMillis() > deadline) throw new java.io.IOException("out of time");
                }
                return new String(out.toByteArray(), StandardCharsets.UTF_8);
            }
        } finally { c.disconnect(); }
    }

    // ---------------------------------------------------------------- for a match

    /** What each site says of this match, in the order to trust them: {site, channel text, note}; the channel empty when it names none. */
    static List<String[]> forMatch(MatchCarriers.Match m) {
        List<String[]> out = new ArrayList<>();
        List<Row> snapshot = rows;
        for (String site : SITES) {
            Row found = null;
            for (Row r : snapshot) if (r.site.equals(site) && sameMatch(r, m)) { found = r; if (!r.channel.isEmpty()) break; }
            String problem = PROBLEM.get(site);
            if (found == null) out.add(new String[]{site, "", problem != null ? problem : "لم تُذكر المباراة"});
            else if (found.channel.isEmpty()) out.add(new String[]{site, "", "المباراة بلا قناة"});
            else out.add(new String[]{site, found.channel, ""});
        }
        return out;
    }

    private static boolean sameMatch(Row r, MatchCarriers.Match m) {
        if (r.kickoff > 0 && m.kickoff > 0 && Math.abs(r.kickoff - m.kickoff) > 3 * 3600_000L) return false;
        boolean straight = team(r.home, m.homeAr, m.homeEn) && team(r.away, m.awayAr, m.awayEn);
        return straight || team(r.home, m.awayAr, m.awayEn) && team(r.away, m.homeAr, m.homeEn);
    }

    private static boolean team(String written, String ar, String en) {
        String w = norm(written);
        if (w.isEmpty()) return false;
        for (String n : new String[]{ar, en}) {
            String x = norm(n);
            if (x.isEmpty()) continue;
            if (same(w, x)) return true;
            if (Math.min(w.length(), x.length()) >= 4 && (w.contains(x) || x.contains(w))) return true;
        }
        return false;
    }

    /** A team's name for comparing: no «ال», «FC», marks or spaces; one alef, «ة» as «ه». */
    static String norm(String s) {
        if (s == null) return "";
        String t = s.replaceAll("[\\u064b-\\u065f\\u0640]", "").toLowerCase(Locale.ROOT)
            .replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا').replace('ة', 'ه').replace('ى', 'ي').replace('ئ', 'ي').replace('ؤ', 'و');
        StringBuilder b = new StringBuilder();
        for (String w : t.split("[^\\p{L}\\p{Nd}]+")) {
            if (w.isEmpty() || w.equals("al") || w.equals("fc") || w.equals("sc") || w.equals("club") || w.equals("نادي")) continue;
            if (w.startsWith("ال") && w.length() > 3) w = w.substring(2);
            b.append(w);
        }
        return b.toString();
    }

    /** Two spellings of one team (one or two letters apart: القادسيه / القادسية, فاروه / فارو). */
    static boolean same(String x, String y) {
        if (x.isEmpty() || y.isEmpty()) return false;
        if (x.equals(y)) return true;
        int limit = Math.max(x.length(), y.length()) < 9 ? 1 : 2;
        return distance(x, y, limit) <= limit;
    }

    private static int distance(String a, String b, int cap) {
        if (Math.abs(a.length() - b.length()) > cap) return cap + 1;
        int[] prev = new int[b.length() + 1], cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) cur[j] = Math.min(Math.min(cur[j - 1], prev[j]) + 1, prev[j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
            int[] t = prev; prev = cur; cur = t;
        }
        return prev[b.length()];
    }

    // ---------------------------------------------------------------- the pages

    private static final Pattern YALLA_CHANNEL = Pattern.compile("<div class=\"channel[^\"]*\">([^<]*)</div>");
    private static final Pattern P = Pattern.compile("<p>([^<]+)</p>");
    private static final Pattern CARD = Pattern.compile("<div class=\"(\\d+) matchCard[^\"]*\">");
    private static final Pattern TIME = Pattern.compile("class=\"time\">([^<]*)<");

    /** Yallakora's match center of one day (as OUSWIS Glass TV reads it): each match's teams, channel and time (Cairo time). */
    static List<Row> parseYalla(String html, String day) {
        List<Row> out = new ArrayList<>();
        if (html == null) return out;
        List<Integer> starts = new ArrayList<>();
        Matcher cm = CARD.matcher(html);
        while (cm.find()) starts.add(cm.start());
        if (starts.isEmpty()) starts.add(0);
        for (int c = 0; c < starts.size(); c++) {
            String card = html.substring(starts.get(c), c + 1 < starts.size() ? starts.get(c + 1) : html.length());
            String[] blocks = card.split("liveScoreMatchId=");
            for (int i = 1; i < blocks.length; i++) {
                String b = blocks[i];
                List<String> names = new ArrayList<>();
                Matcher p = P.matcher(b);
                while (p.find() && names.size() < 2) names.add(unescape(p.group(1)).replaceAll("\\s+", " ").trim());
                if (names.size() < 2) continue;
                Matcher ch = YALLA_CHANNEL.matcher(b);
                long kickoff = 0;
                Matcher t = TIME.matcher(b);
                if (t.find()) kickoff = cairo(day, t.group(1).trim());
                out.add(new Row(YALLA, names.get(0), names.get(1), ch.find() ? unescape(ch.group(1)).trim() : "", kickoff));
            }
        }
        return out;
    }

    private static long cairo(String day, String hhmm) {
        try {
            String[] p = hhmm.split(":");
            Calendar c = Calendar.getInstance(TimeZone.getTimeZone("Africa/Cairo"));
            c.clear();
            c.set(Integer.parseInt(day.substring(0, 4)), Integer.parseInt(day.substring(5, 7)) - 1, Integer.parseInt(day.substring(8, 10)), Integer.parseInt(p[0].trim()), Integer.parseInt(p[1].trim()));
            return c.getTimeInMillis();
        } catch (Exception e) { return 0; }
    }

    private static final Pattern NEXT_DATA = Pattern.compile("<script id=\"__NEXT_DATA__\"[^>]*>(.*?)</script>", Pattern.DOTALL);

    /** Kooora's broadcast schedule («جدول البث», as OUSWIS Glass TV reads it): "A ضد B", its start, the platforms that show it. */
    static List<Row> parseKooora(String html) {
        List<Row> out = new ArrayList<>();
        Matcher m = NEXT_DATA.matcher(html == null ? "" : html);
        if (!m.find()) return out;
        try {
            JSONObject data = new JSONObject(m.group(1)).getJSONObject("props").getJSONObject("pageProps").getJSONObject("data");
            JSONArray groups = data.optJSONArray("scheduleGroups");
            for (int g = 0; groups != null && g < groups.length(); g++) {
                JSONArray events = groups.getJSONObject(g).optJSONArray("events");
                for (int i = 0; events != null && i < events.length(); i++) {
                    JSONObject e = events.getJSONObject(i);
                    String[] teams = e.optString("name").split(" ضد ");
                    JSONArray sch = e.optJSONArray("schedule");
                    if (teams.length != 2 || sch == null) continue;
                    List<String> names = new ArrayList<>();
                    for (int k = 0; k < sch.length(); k++) { String n = sch.getJSONObject(k).optString("name").trim(); if (!n.isEmpty() && !names.contains(n)) names.add(n); }
                    out.add(new Row(KOOORA, teams[0].trim(), teams[1].trim(), String.join(" / ", names), iso(e.optString("startDate"))));
                }
            }
        } catch (Exception ignored) { }
        return out;
    }

    private static long iso(String s) {
        try {
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US);
            f.setTimeZone(TimeZone.getTimeZone("UTC"));
            return f.parse(s.length() >= 19 ? s.substring(0, 19) : s).getTime();
        } catch (Exception e) { return 0; }
    }

    /**
     * FotMob's TV guide (its page's own data, in __NEXT_DATA__): every object that names a home and an away team and
     * lists stations is a match, wherever it sits in the data (the page's layout is not relied on).
     */
    static List<Row> parseFotmob(String html) {
        List<Row> out = new ArrayList<>();
        Matcher m = NEXT_DATA.matcher(html == null ? "" : html);
        if (!m.find()) return out;
        try { walk(new JSONObject(m.group(1)), out, 0); } catch (Exception ignored) { }
        return out;
    }

    private static void walk(Object node, List<Row> out, int depth) {
        if (depth > 25 || out.size() > 3000) return;
        if (node instanceof JSONArray) { JSONArray a = (JSONArray) node; for (int i = 0; i < a.length(); i++) walk(a.opt(i), out, depth + 1); return; }
        if (!(node instanceof JSONObject)) return;
        JSONObject o = (JSONObject) node;
        String home = teamName(o.opt("home")), away = teamName(o.opt("away"));
        if (home.isEmpty()) home = teamName(o.opt("homeTeam"));
        if (away.isEmpty()) away = teamName(o.opt("awayTeam"));
        if (!home.isEmpty() && !away.isEmpty()) {
            List<String> stations = new ArrayList<>();
            for (String k : new String[]{"stations", "tvStations", "channels", "broadcasters", "tv"}) stationNames(o.opt(k), stations);
            if (!stations.isEmpty()) {
                long at = 0;
                Object st = o.opt("status");
                for (Object t : new Object[]{o.opt("time"), o.opt("utcTime"), o.opt("startTime"), o.opt("startDate"), st instanceof JSONObject ? ((JSONObject) st).opt("utcTime") : null}) {
                    if (at == 0 && t instanceof String) at = iso((String) t);
                    if (at == 0 && t instanceof Number) { long v = ((Number) t).longValue(); at = v < 10_000_000_000L ? v * 1000 : v; }
                }
                out.add(new Row(FOTMOB, home, away, String.join(" / ", stations), at));
                return;
            }
        }
        for (Iterator<String> it = o.keys(); it.hasNext(); ) walk(o.opt(it.next()), out, depth + 1);
    }

    private static String teamName(Object t) {
        if (t instanceof String) return ((String) t).trim();
        if (t instanceof JSONObject) { JSONObject o = (JSONObject) t; for (String k : new String[]{"name", "longName", "shortName"}) { String v = o.optString(k).trim(); if (!v.isEmpty()) return v; } }
        return "";
    }

    private static void stationNames(Object s, List<String> out) {
        if (s instanceof String && !((String) s).trim().isEmpty()) { if (!out.contains(((String) s).trim())) out.add(((String) s).trim()); return; }
        if (s instanceof JSONArray) { JSONArray a = (JSONArray) s; for (int i = 0; i < a.length(); i++) stationNames(a.opt(i), out); return; }
        if (s instanceof JSONObject) { JSONObject o = (JSONObject) s; for (String k : new String[]{"name", "stationName", "channelName", "title"}) { String v = o.optString(k).trim(); if (!v.isEmpty()) { if (!out.contains(v)) out.add(v); return; } } }
    }

    private static final Pattern ENTITY = Pattern.compile("&(#x?[0-9a-fA-F]+|[a-zA-Z]+);");
    static String unescape(String s) {
        Matcher m = ENTITY.matcher(s);
        StringBuffer out = new StringBuffer();
        while (m.find()) {
            String e = m.group(1), r;
            try {
                if (e.startsWith("#x") || e.startsWith("#X")) r = new String(Character.toChars(Integer.parseInt(e.substring(2), 16)));
                else if (e.startsWith("#")) r = new String(Character.toChars(Integer.parseInt(e.substring(1))));
                else if (e.equals("amp")) r = "&"; else if (e.equals("quot")) r = "\""; else if (e.equals("apos")) r = "'";
                else if (e.equals("lt")) r = "<"; else if (e.equals("gt")) r = ">"; else if (e.equals("nbsp")) r = " ";
                else r = m.group();
            } catch (RuntimeException bad) { r = m.group(); }
            m.appendReplacement(out, Matcher.quoteReplacement(r));
        }
        m.appendTail(out);
        return out.toString().trim();
    }

    /** For the rules' test: these rows as they are. */
    static void setRowsForTest(List<Row> list) { rows = new ArrayList<>(list); }
}
