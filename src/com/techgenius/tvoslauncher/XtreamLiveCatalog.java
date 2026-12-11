package com.techgenius.tvoslauncher;

import android.content.Context;
import android.util.JsonReader;
import android.util.JsonToken;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The subscription's own live channels for the «البث المباشر» tab, organised by the subscription's categories.
 * Lists are read as a stream, item by item, and handed over in parts, so a large subscription is never
 * held as one big text and is never refused because of its size. Adult categories and channels are always hidden.
 */
final class XtreamLiveCatalog {
    private XtreamLiveCatalog() {}

    static final String CATEGORY_PREFIX = "xtream-cat:";
    static final String MOVIE_CATEGORY_PREFIX = "xtream-vodcat:";
    static final String MOVIE_PREFIX = "xtream-vod:";
    static final String SERIES_CATEGORY_PREFIX = "xtream-sercat:";
    static final String SERIES_PREFIX = "xtream-series:";
    static final String SEASON_PREFIX = "xtream-season:";
    static final String EPISODE_PREFIX = "xtream-ep:";

    /** A readable failure for the viewer; its message is shown as it is. */
    static final class Failure extends IOException { Failure(String message, Throwable cause) { super(message, cause); } }

    interface Parts { boolean part(List<LiveTvData.Channel> channels); }

    private static final Pattern ADULT = Pattern.compile(
            "(?:\\badult(?! ?swim)|\\bxxx|\\bporn|\\bsexy?\\b|\\berotic|\\bnsfw\\b|\\bplayboy\\b|\\bhustler\\b|\\bbrazzers\\b|\\bredlight\\b|\\bpenthouse\\b"
            + "|\\+ ?18\\b|\\b18 ?\\+|\\(18\\)|\\[18\\]|for adults|للكبار|اباحي|اباحيه|سكس)");

    static boolean adult(String text) {
        if (text == null || text.isEmpty()) return false;
        return ADULT.matcher(LiveTvData.normalize(text)).find();
    }

    static boolean isCategory(LiveTvData.Channel c) { return c != null && (c.id.startsWith(CATEGORY_PREFIX) || c.id.startsWith(MOVIE_CATEGORY_PREFIX) || c.id.startsWith(SERIES_CATEGORY_PREFIX)); }
    static boolean isSeries(LiveTvData.Channel c) { return c != null && c.id.startsWith(SERIES_PREFIX); }
    static boolean isSeason(LiveTvData.Channel c) { return c != null && c.id.startsWith(SEASON_PREFIX); }
    static boolean isEpisode(LiveTvData.Channel c) { return c != null && c.id.startsWith(EPISODE_PREFIX); }
    static boolean isMovie(LiveTvData.Channel c) { return c != null && c.id.startsWith(MOVIE_PREFIX); }
    static String categoryId(LiveTvData.Channel c) { return c.id.substring(c.id.indexOf(':') + 1); }

    private static String enc(String value) throws Exception { return URLEncoder.encode(value, "UTF-8").replace("+", "%20"); }

    private static HttpURLConnection open(XtreamAccount.Credentials account, String action) throws Exception {
        String endpoint = account.server + "/player_api.php?username=" + enc(account.username)
                + "&password=" + enc(account.password) + "&action=" + action;
        HttpURLConnection connection = (HttpURLConnection) new URL(endpoint).openConnection();
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(30000);
        connection.setRequestProperty("Accept", "application/json");
        connection.setRequestProperty("User-Agent", "Quswis-LiveTV/1.0");
        int code;
        try { code = connection.getResponseCode(); }
        catch (java.net.UnknownHostException e) { connection.disconnect(); throw new Failure("تعذّر الوصول إلى سيرفر الاشتراك: اسم السيرفر غير معروف أو لا يوجد اتصال بالإنترنت.", e); }
        catch (java.net.SocketTimeoutException e) { connection.disconnect(); throw new Failure("سيرفر الاشتراك لم يرد في الوقت المحدد. حاول التحديث بعد قليل.", e); }
        catch (IOException e) { connection.disconnect(); throw new Failure("تعذّر الاتصال بسيرفر الاشتراك. تحقق من رابط السيرفر والشبكة.", e); }
        if (code == 401 || code == 403) { connection.disconnect(); throw new Failure("رفض سيرفر الاشتراك الدخول (رمز " + code + "). تحقق من اسم المستخدم وكلمة المرور أو صلاحية الاشتراك.", null); }
        if (code != 200) { connection.disconnect(); throw new Failure("رد سيرفر الاشتراك برمز " + code + " بدل القائمة.", null); }
        return connection;
    }

    private static Failure notAList(JsonReader reader) throws IOException {
        // Xtream panels answer a rejected login with an object (user_info.auth = 0) instead of a list.
        return new Failure("رفض سيرفر الاشتراك اسم المستخدم أو كلمة المرور، أو أن الاشتراك منتهٍ.", null);
    }

    private static String value(JsonReader reader) throws IOException {
        JsonToken token = reader.peek();
        if (token == JsonToken.NULL) { reader.nextNull(); return ""; }
        if (token == JsonToken.STRING || token == JsonToken.NUMBER) return reader.nextString();
        if (token == JsonToken.BOOLEAN) return reader.nextBoolean() ? "1" : "0";
        reader.skipValue();
        return "";
    }

    private static boolean truthy(String v) { return v.equals("1") || v.equalsIgnoreCase("true"); }

    /** The subscription's categories in the subscription's own order, as rows that open their channels. */
    static List<LiveTvData.Channel> categories(Context context) throws Exception { return categories(context, false); }

    /** {@code movies} selects the subscription's film (VOD) categories instead of its live ones. */
    static List<LiveTvData.Channel> categories(Context context, boolean movies) throws Exception {
        return categoryList(context, movies ? "get_vod_categories" : "get_live_categories",
                movies ? MOVIE_CATEGORY_PREFIX : CATEGORY_PREFIX, movies ? "Xtream Movie Category" : "Xtream Category");
    }

    /** The subscription's series categories, in the subscription's order. */
    static List<LiveTvData.Channel> seriesCategories(Context context) throws Exception {
        return categoryList(context, "get_series_categories", SERIES_CATEGORY_PREFIX, "Xtream Series Category");
    }

    private static List<LiveTvData.Channel> categoryList(Context context, String action, String prefix, String groups) throws Exception {
        XtreamAccount.Credentials account = XtreamAccount.load(context);
        if (account == null) return new ArrayList<>();
        HttpURLConnection connection = open(account, action);
        List<LiveTvData.Channel> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        try (InputStream in = new BufferedInputStream(connection.getInputStream(), 32768);
             JsonReader reader = new JsonReader(new InputStreamReader(in, "UTF-8"))) {
            reader.setLenient(true);
            if (reader.peek() != JsonToken.BEGIN_ARRAY) throw notAList(reader);
            reader.beginArray();
            while (reader.hasNext()) {
                if (reader.peek() != JsonToken.BEGIN_OBJECT) { reader.skipValue(); continue; }
                String id = "", name = "", adultFlag = "";
                reader.beginObject();
                while (reader.hasNext()) {
                    String key = reader.nextName();
                    if (key.equals("category_id")) id = value(reader).trim();
                    else if (key.equals("category_name")) name = value(reader).trim();
                    else if (key.equals("is_adult")) adultFlag = value(reader);
                    else reader.skipValue();
                }
                reader.endObject();
                if (id.isEmpty() || name.isEmpty() || !seen.add(id) || truthy(adultFlag) || adult(name)) continue;
                LiveTvData.Channel row = new LiveTvData.Channel();
                row.id = prefix + id;
                row.name = name;
                row.sourceName = name;
                row.groups = groups;
                row.website = account.server;
                out.add(row);
            }
            reader.endArray();
        } catch (Failure f) {
            throw f;
        } catch (java.net.SocketTimeoutException e) {
            throw new Failure("انقطع رد سيرفر الاشتراك أثناء تحميل الأقسام. حاول التحديث.", e);
        } catch (IllegalStateException | IOException e) {
            throw new Failure("وصل رد غير مفهوم من سيرفر الاشتراك بدل قائمة الأقسام.", e);
        } finally {
            connection.disconnect();
        }
        return out;
    }

    /**
     * Streams one category's channels, handing them over in parts of {@code partSize}.
     * Returns how many channels were delivered. {@code parts} returns false to stop early.
     */
    static int channels(Context context, String categoryId, String categoryName, int partSize, Parts parts) throws Exception {
        return items(context, false, categoryId, categoryName, partSize, parts);
    }

    /** Films of one VOD category, with their posters, handed over in parts like the live channels. */
    static int movies(Context context, String categoryId, String categoryName, int partSize, Parts parts) throws Exception {
        return items(context, true, categoryId, categoryName, partSize, parts);
    }

    private static int items(Context context, boolean movies, String categoryId, String categoryName, int partSize, Parts parts) throws Exception {
        XtreamAccount.Credentials account = XtreamAccount.load(context);
        if (account == null) return 0;
        HttpURLConnection connection = open(account, (movies ? "get_vod_streams" : "get_live_streams") + "&category_id=" + enc(categoryId));
        int delivered = 0;
        List<LiveTvData.Channel> part = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        String user = enc(account.username), pass = enc(account.password);
        try (InputStream in = new BufferedInputStream(connection.getInputStream(), 65536);
             JsonReader reader = new JsonReader(new InputStreamReader(in, "UTF-8"))) {
            reader.setLenient(true);
            if (reader.peek() != JsonToken.BEGIN_ARRAY) throw notAList(reader);
            reader.beginArray();
            while (reader.hasNext()) {
                if (Thread.currentThread().isInterrupted()) return delivered;
                if (reader.peek() != JsonToken.BEGIN_OBJECT) { reader.skipValue(); continue; }
                String id = "", name = "", icon = "", extension = "", adultFlag = "", category = "";
                reader.beginObject();
                while (reader.hasNext()) {
                    String key = reader.nextName();
                    switch (key) {
                        case "stream_id": id = value(reader).trim(); break;
                        case "name": name = value(reader).trim(); break;
                        case "stream_icon": case "cover": if (icon.isEmpty()) icon = value(reader); else reader.skipValue(); break;
                        case "container_extension": extension = value(reader).trim().toLowerCase(Locale.ROOT); break;
                        case "is_adult": adultFlag = value(reader); break;
                        case "category_id": category = value(reader).trim(); break;
                        default: reader.skipValue();
                    }
                }
                reader.endObject();
                // Some panels ignore category_id and send everything: keep only this category.
                if (!category.isEmpty() && !category.equals(categoryId)) continue;
                if (!id.matches("[0-9]+") || name.isEmpty() || !seen.add(id) || truthy(adultFlag) || adult(name)) continue;
                if (!extension.matches("[a-z0-9]{1,8}")) extension = movies ? "mp4" : "m3u8";
                LiveTvData.Channel channel = new LiveTvData.Channel();
                channel.id = (movies ? MOVIE_PREFIX : "xtream:") + id;
                channel.name = name;
                channel.sourceName = name;
                channel.logo = LiveTvData.web(icon);
                channel.groups = categoryName;
                channel.website = account.server;
                LiveTvData.Endpoint primary = new LiveTvData.Endpoint();
                primary.url = account.server + (movies ? "/movie/" : "/live/") + user + "/" + pass + "/" + id + "." + extension;
                primary.feed = movies ? "Xtream Movie" : "Xtream Live";
                channel.streams.add(primary);
                if (!movies && !extension.equals("ts")) {
                    LiveTvData.Endpoint fallback = new LiveTvData.Endpoint();
                    fallback.url = account.server + "/live/" + user + "/" + pass + "/" + id + ".ts";
                    fallback.feed = "Xtream Live fallback";
                    channel.streams.add(fallback);
                }
                part.add(channel);
                if (part.size() >= partSize) {
                    delivered += part.size();
                    if (!parts.part(part)) return delivered;
                    part = new ArrayList<>();
                }
            }
            reader.endArray();
        } catch (Failure f) {
            throw f;
        } catch (java.net.SocketTimeoutException e) {
            if (!part.isEmpty()) { delivered += part.size(); parts.part(part); }
            throw new Failure("انقطع رد سيرفر الاشتراك أثناء تحميل " + (movies ? "أفلام" : "قنوات") + " القسم. ما وصل منها معروض، ويمكنك التحديث.", e);
        } catch (IllegalStateException | IOException e) {
            if (!part.isEmpty()) { delivered += part.size(); parts.part(part); }
            throw new Failure("وصل رد غير مفهوم من سيرفر الاشتراك أثناء تحميل " + (movies ? "أفلام" : "قنوات") + " القسم.", e);
        } finally {
            connection.disconnect();
        }
        if (!part.isEmpty()) { delivered += part.size(); parts.part(part); }
        return delivered;
    }

    /** One series category's series, with their covers, handed over in parts. Each row opens its seasons. */
    static int series(Context context, String categoryId, String categoryName, int partSize, Parts parts) throws Exception {
        XtreamAccount.Credentials account = XtreamAccount.load(context);
        if (account == null) return 0;
        HttpURLConnection connection = open(account, "get_series&category_id=" + enc(categoryId));
        int delivered = 0;
        List<LiveTvData.Channel> part = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        try (InputStream in = new BufferedInputStream(connection.getInputStream(), 65536);
             JsonReader reader = new JsonReader(new InputStreamReader(in, "UTF-8"))) {
            reader.setLenient(true);
            if (reader.peek() != JsonToken.BEGIN_ARRAY) throw notAList(reader);
            reader.beginArray();
            while (reader.hasNext()) {
                if (Thread.currentThread().isInterrupted()) return delivered;
                if (reader.peek() != JsonToken.BEGIN_OBJECT) { reader.skipValue(); continue; }
                String id = "", name = "", cover = "", adultFlag = "", category = "";
                reader.beginObject();
                while (reader.hasNext()) {
                    String key = reader.nextName();
                    switch (key) {
                        case "series_id": id = value(reader).trim(); break;
                        case "name": name = value(reader).trim(); break;
                        case "cover": case "stream_icon": if (cover.isEmpty()) cover = value(reader); else reader.skipValue(); break;
                        case "is_adult": adultFlag = value(reader); break;
                        case "category_id": category = value(reader).trim(); break;
                        default: reader.skipValue();
                    }
                }
                reader.endObject();
                if (!category.isEmpty() && !category.equals(categoryId)) continue;
                if (!id.matches("[0-9]+") || name.isEmpty() || !seen.add(id) || truthy(adultFlag) || adult(name)) continue;
                LiveTvData.Channel row = new LiveTvData.Channel();
                row.id = SERIES_PREFIX + id;
                row.name = name;
                row.sourceName = name;
                row.logo = LiveTvData.web(cover);
                row.groups = categoryName;
                row.website = account.server;
                part.add(row);
                if (part.size() >= partSize) {
                    delivered += part.size();
                    if (!parts.part(part)) return delivered;
                    part = new ArrayList<>();
                }
            }
            reader.endArray();
        } catch (Failure f) {
            throw f;
        } catch (java.net.SocketTimeoutException e) {
            if (!part.isEmpty()) { delivered += part.size(); parts.part(part); }
            throw new Failure("انقطع رد سيرفر الاشتراك أثناء تحميل مسلسلات القسم. ما وصل منها معروض، ويمكنك التحديث.", e);
        } catch (IllegalStateException | IOException e) {
            if (!part.isEmpty()) { delivered += part.size(); parts.part(part); }
            throw new Failure("وصل رد غير مفهوم من سيرفر الاشتراك أثناء تحميل مسلسلات القسم.", e);
        } finally {
            connection.disconnect();
        }
        if (!part.isEmpty()) { delivered += part.size(); parts.part(part); }
        return delivered;
    }

    /** A series' seasons in order; each season holds its episodes, ready for the player. */
    static final class Season {
        final String number; String name, cover = "";
        final List<LiveTvData.Channel> episodes = new ArrayList<>();
        Season(String number) { this.number = number; name = "الموسم " + number; }
    }

    private static int number(String text) {
        try { return Integer.parseInt(text.replaceAll("[^0-9]", "")); } catch (Exception e) { return Integer.MAX_VALUE; }
    }

    /** Reads one series' seasons and episodes (get_series_info). Seasons without episodes are left out. */
    static List<Season> seasons(Context context, String seriesId, String seriesName, String seriesCover) throws Exception {
        return seriesInfo(context, seriesId, seriesName, seriesCover).seasons;
    }

    /** What the subscription says about one film or series, for the info card. Empty fields stay empty. */
    static final class Info {
        String title = "", year = "", rating = "", duration = "", genre = "", plot = "", poster = "";
        boolean adult;
        List<Season> seasons;
    }

    private static final java.util.Map<String, Info> INFO = java.util.Collections.synchronizedMap(
            new java.util.LinkedHashMap<String, Info>(64, .75f, true) {
                @Override protected boolean removeEldestEntry(java.util.Map.Entry<String, Info> eldest) { return size() > 300; }
            });

    /** Already-fetched details for a row (its id), so nothing is asked for twice. */
    static Info cachedInfo(String rowId) { return INFO.get(rowId); }

    /** Details of one film (get_vod_info), asked for only when the viewer stops on it. */
    static Info movieInfo(Context context, String vodId) throws Exception {
        Info hit = INFO.get(MOVIE_PREFIX + vodId);
        if (hit != null) return hit;
        XtreamAccount.Credentials account = XtreamAccount.load(context);
        Info info = new Info();
        if (account == null) return info;
        HttpURLConnection connection = open(account, "get_vod_info&vod_id=" + enc(vodId));
        try (InputStream in = new BufferedInputStream(connection.getInputStream(), 32768);
             JsonReader reader = new JsonReader(new InputStreamReader(in, "UTF-8"))) {
            reader.setLenient(true);
            if (reader.peek() != JsonToken.BEGIN_OBJECT) { reader.skipValue(); }
            else {
                reader.beginObject();
                while (reader.hasNext()) {
                    String key = reader.nextName();
                    if (key.equals("info") && reader.peek() == JsonToken.BEGIN_OBJECT) readInfo(reader, info);
                    else reader.skipValue();
                }
                reader.endObject();
            }
        } catch (java.net.SocketTimeoutException e) {
            throw new Failure("سيرفر الاشتراك لم يرسل معلومات الفيلم في الوقت المحدد.", e);
        } catch (IllegalStateException | IOException e) {
            throw new Failure("وصل رد غير مفهوم من سيرفر الاشتراك بدل معلومات الفيلم.", e);
        } finally {
            connection.disconnect();
        }
        INFO.put(MOVIE_PREFIX + vodId, info);
        return info;
    }

    private static String clean(String text) { return text == null ? "" : text.replaceAll("\\s+", " ").trim(); }

    /** Reads the "info" object; only real values are kept, "0" ratings and missing fields stay empty. */
    private static void readInfo(JsonReader reader, Info info) throws IOException {
        String name = "", original = "", big = "", image = "", cover = "", release = "", year = "", rating = "",
                duration = "", seconds = "", runTime = "", genre = "", plot = "", description = "", adultFlag = "";
        reader.beginObject();
        while (reader.hasNext()) {
            String k = reader.nextName();
            switch (k) {
                case "name": name = clean(value(reader)); break;
                case "o_name": original = clean(value(reader)); break;
                case "cover_big": big = value(reader).trim(); break;
                case "movie_image": image = value(reader).trim(); break;
                case "cover": cover = value(reader).trim(); break;
                case "releasedate": case "releaseDate": case "release_date": { String v = value(reader).trim(); if (release.isEmpty()) release = v; break; }
                case "year": year = value(reader).trim(); break;
                case "rating": rating = value(reader).trim(); break;
                case "duration": duration = value(reader).trim(); break;
                case "duration_secs": seconds = value(reader).trim(); break;
                case "episode_run_time": runTime = value(reader).trim(); break;
                case "genre": genre = clean(value(reader)); break;
                case "plot": plot = clean(value(reader)); break;
                case "description": description = clean(value(reader)); break;
                case "is_adult": case "adult": adultFlag = value(reader); break;
                default: reader.skipValue();
            }
        }
        reader.endObject();
        info.title = !name.isEmpty() ? name : original;
        for (String candidate : new String[]{big, image, cover}) { String web = LiveTvData.web(candidate); if (!web.isEmpty()) { info.poster = web; break; } }
        if (year.matches("(19|20)\\d\\d")) info.year = year;
        else { java.util.regex.Matcher m = java.util.regex.Pattern.compile("(19|20)\\d\\d").matcher(release); if (m.find()) info.year = m.group(); }
        try { double r = Double.parseDouble(rating.replace(',', '.')); if (r > 0 && r <= 10) info.rating = (r == Math.floor(r) ? String.valueOf((int) r) : String.format(Locale.US, "%.1f", r)); } catch (Exception ignored) { }
        int minutes = 0;
        try { int secs = Integer.parseInt(seconds); if (secs > 0) minutes = Math.round(secs / 60f); } catch (Exception ignored) { }
        if (minutes == 0 && duration.matches("\\d{1,2}:\\d{2}(:\\d{2})?")) { String[] parts = duration.split(":"); minutes = Integer.parseInt(parts[0]) * 60 + Integer.parseInt(parts[1]); }
        if (minutes > 0) info.duration = (minutes >= 60 ? (minutes / 60) + " س " + (minutes % 60 > 0 ? (minutes % 60) + " د" : "") : minutes + " د").trim();
        else { try { int run = Integer.parseInt(runTime.replaceAll("[^0-9]", "")); if (run > 0) info.duration = run + " د للحلقة"; } catch (Exception ignored) { } }
        info.genre = genre;
        info.plot = !plot.isEmpty() ? plot : description;
        info.adult = truthy(adultFlag) || adult(genre) || adult(info.title);
    }

    /** One series' details and its seasons (get_series_info), kept so opening the series does not ask again. */
    static Info seriesInfo(Context context, String seriesId, String seriesName, String seriesCover) throws Exception {
        Info hit = INFO.get(SERIES_PREFIX + seriesId);
        if (hit != null && hit.seasons != null) return hit;
        Info info = new Info();
        info.seasons = new ArrayList<>();
        XtreamAccount.Credentials account = XtreamAccount.load(context);
        if (account == null) return info;
        HttpURLConnection connection = open(account, "get_series_info&series_id=" + enc(seriesId));
        java.util.Map<String, Season> seasons = new java.util.LinkedHashMap<>();
        String user = enc(account.username), pass = enc(account.password);
        try (InputStream in = new BufferedInputStream(connection.getInputStream(), 65536);
             JsonReader reader = new JsonReader(new InputStreamReader(in, "UTF-8"))) {
            reader.setLenient(true);
            if (reader.peek() != JsonToken.BEGIN_OBJECT) throw new Failure("وصل رد غير مفهوم من سيرفر الاشتراك بدل مواسم المسلسل.", null);
            reader.beginObject();
            while (reader.hasNext()) {
                String key = reader.nextName();
                if (key.equals("seasons") && reader.peek() == JsonToken.BEGIN_ARRAY) {
                    reader.beginArray();
                    while (reader.hasNext()) {
                        if (reader.peek() != JsonToken.BEGIN_OBJECT) { reader.skipValue(); continue; }
                        String number = "", name = "", cover = "";
                        reader.beginObject();
                        while (reader.hasNext()) {
                            String k = reader.nextName();
                            if (k.equals("season_number")) number = value(reader).trim();
                            else if (k.equals("name")) name = value(reader).trim();
                            else if (k.equals("cover") || k.equals("cover_big")) { String v = value(reader); if (cover.isEmpty()) cover = v; }
                            else reader.skipValue();
                        }
                        reader.endObject();
                        if (number.isEmpty()) continue;
                        Season season = seasons.get(number);
                        if (season == null) { season = new Season(number); seasons.put(number, season); }
                        if (!name.isEmpty() && !adult(name)) season.name = name;
                        season.cover = LiveTvData.web(cover);
                    }
                    reader.endArray();
                } else if (key.equals("info") && reader.peek() == JsonToken.BEGIN_OBJECT) {
                    readInfo(reader, info);
                } else if (key.equals("episodes") && reader.peek() == JsonToken.BEGIN_OBJECT) {
                    reader.beginObject();
                    while (reader.hasNext()) {
                        String number = reader.nextName().trim();
                        readEpisodes(reader, number, seasons, account, user, pass, seriesName, seriesCover);
                    }
                    reader.endObject();
                } else if (key.equals("episodes") && reader.peek() == JsonToken.BEGIN_ARRAY) {
                    // Some panels send the seasons as a list of lists.
                    reader.beginArray();
                    int index = 1;
                    while (reader.hasNext()) readEpisodes(reader, String.valueOf(index++), seasons, account, user, pass, seriesName, seriesCover);
                    reader.endArray();
                } else reader.skipValue();
            }
            reader.endObject();
        } catch (Failure f) {
            throw f;
        } catch (java.net.SocketTimeoutException e) {
            throw new Failure("انقطع رد سيرفر الاشتراك أثناء تحميل مواسم المسلسل. حاول مرة ثانية.", e);
        } catch (IllegalStateException | IOException e) {
            throw new Failure("وصل رد غير مفهوم من سيرفر الاشتراك بدل مواسم المسلسل.", e);
        } finally {
            connection.disconnect();
        }
        List<Season> out = new ArrayList<>();
        for (Season season : seasons.values()) if (!season.episodes.isEmpty()) {
            if (season.cover.isEmpty()) season.cover = seriesCover;
            season.episodes.sort((a, b) -> Integer.compare(number(a.country), number(b.country)));
            out.add(season);
        }
        out.sort((a, b) -> Integer.compare(number(a.number), number(b.number)));
        info.seasons = out;
        INFO.put(SERIES_PREFIX + seriesId, info);
        return info;
    }

    private static void readEpisodes(JsonReader reader, String seasonNumber, java.util.Map<String, Season> seasons,
                                     XtreamAccount.Credentials account, String user, String pass,
                                     String seriesName, String seriesCover) throws IOException {
        if (reader.peek() != JsonToken.BEGIN_ARRAY) { reader.skipValue(); return; }
        reader.beginArray();
        while (reader.hasNext()) {
            if (reader.peek() != JsonToken.BEGIN_OBJECT) { reader.skipValue(); continue; }
            String id = "", title = "", episode = "", extension = "", season = seasonNumber, image = "";
            reader.beginObject();
            while (reader.hasNext()) {
                String k = reader.nextName();
                switch (k) {
                    case "id": id = value(reader).trim(); break;
                    case "title": title = value(reader).trim(); break;
                    case "episode_num": episode = value(reader).trim(); break;
                    case "container_extension": extension = value(reader).trim().toLowerCase(Locale.ROOT); break;
                    case "season": { String v = value(reader).trim(); if (!v.isEmpty()) season = v; break; }
                    case "info":
                        if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                            reader.beginObject();
                            while (reader.hasNext()) {
                                String ik = reader.nextName();
                                if (ik.equals("movie_image") || ik.equals("cover_big")) { String v = value(reader); if (image.isEmpty()) image = v; }
                                else reader.skipValue();
                            }
                            reader.endObject();
                        } else reader.skipValue();
                        break;
                    default: reader.skipValue();
                }
            }
            reader.endObject();
            if (!id.matches("[0-9]+") || adult(title)) continue;
            if (!extension.matches("[a-z0-9]{1,8}")) extension = "mp4";
            Season target = seasons.get(season);
            if (target == null) { target = new Season(season); seasons.put(season, target); }
            LiveTvData.Channel ep = new LiveTvData.Channel();
            ep.id = EPISODE_PREFIX + id;
            String label = "الحلقة " + (episode.isEmpty() ? String.valueOf(target.episodes.size() + 1) : episode);
            ep.name = title.isEmpty() || title.equals(seriesName) ? label : label + " — " + title;
            ep.sourceName = seriesName;
            ep.country = episode; // episode number, used only to keep the episodes in order
            ep.logo = LiveTvData.web(image).isEmpty() ? seriesCover : LiveTvData.web(image);
            ep.groups = seriesName + " • " + target.name;
            ep.website = account.server;
            LiveTvData.Endpoint primary = new LiveTvData.Endpoint();
            primary.url = account.server + "/series/" + user + "/" + pass + "/" + id + "." + extension;
            primary.feed = "Xtream Episode";
            ep.streams.add(primary);
            target.episodes.add(ep);
        }
        reader.endArray();
    }
}
