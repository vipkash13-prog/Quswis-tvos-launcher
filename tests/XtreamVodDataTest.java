package com.techgenius.tvoslauncher;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

/** Movies (VOD) parsing: adult hidden, dubbed/subtitled detection, details and play URL. Run with the fixtures folder. */
public final class XtreamVodDataTest {
    private static int checks;
    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); checks++; }
    private static String read(Path dir, String name) throws Exception { return new String(Files.readAllBytes(dir.resolve(name)), StandardCharsets.UTF_8); }

    public static void main(String[] args) throws Exception {
        Path dir = Paths.get(args.length > 0 ? args[0] : "tests/vod-fixtures");
        List<XtreamVodData.Category> cats = XtreamVodData.categories(read(dir, "vod_categories.json"));
        check(cats.size() == 3, "3 categories after hiding adult, empty id and duplicate, got " + cats.size());
        for (XtreamVodData.Category c : cats) check(!XtreamVodData.adult(c.name), "adult category leaked: " + c.name);
        check(cats.get(1).subtitled && !cats.get(1).dubbed, "translated category is subtitled");
        check(cats.get(2).dubbed, "dubbed category detected");

        List<XtreamVodData.Movie> movies = XtreamVodData.movies(read(dir, "vod_streams.json"), cats);
        check(movies.size() == 4, "4 movies (adult category, adult title, duplicate and bad id hidden), got " + movies.size());
        XtreamVodData.Movie blue = movies.get(0), inception = movies.get(1), toy = movies.get(2), matrix = movies.get(3);
        check("101".equals(blue.id) && blue.poster.startsWith("http://127.0.0.1"), "poster kept");
        check("mkv".equals(inception.extension) && inception.subtitled && !inception.dubbed, "subtitled from category");
        check(toy.dubbed && !toy.subtitled, "dubbed from title and category");
        check(toy.poster.isEmpty(), "unsafe poster URL dropped");
        check("mp4".equals(toy.extension), "bad extension falls back to mp4");
        check(matrix.subtitled && matrix.rating.isEmpty(), "multi sub detected; rating out of range dropped");
        check("7.8".equals(blue.rating), "rating formatted");

        check(XtreamVodData.filter(movies, "10", XtreamVodData.ALL, "").size() == 2, "category filter");
        check(XtreamVodData.filter(movies, XtreamVodData.ALL_ID, XtreamVodData.DUBBED, "").size() == 1, "dubbed filter");
        check(XtreamVodData.filter(movies, XtreamVodData.ALL_ID, XtreamVodData.SUBTITLED, "").size() == 2, "subtitled filter");
        check(XtreamVodData.filter(movies, XtreamVodData.ALL_ID, XtreamVodData.ALL, "الفيل").size() == 1, "Arabic search");
        check(XtreamVodData.filter(movies, XtreamVodData.ALL_ID, XtreamVodData.ALL, "incep").size() == 1, "English search");
        List<XtreamVodData.Movie> recent = XtreamVodData.filter(movies, XtreamVodData.RECENT_ID, XtreamVodData.ALL, "");
        check("103".equals(recent.get(0).id) && "108".equals(recent.get(recent.size() - 1).id), "recent sorted newest first");

        XtreamVodData.Info info = XtreamVodData.info(read(dir, "vod_info.json"), inception);
        check("2010".equals(info.year), "year");
        check("2 س 28 د".equals(info.duration), "duration " + info.duration);
        check(info.plot.equals("لص يسرق الأسرار من الأحلام."), "plot cleaned");
        check(info.backdrop.endsWith("back.jpg") && info.poster.endsWith("poster.jpg"), "images");
        check("8.8".equals(info.rating) && "mkv".equals(info.extension), "rating and extension");
        check(XtreamVodData.playUrl("http://h:80", "u ser", "p&ss", inception, info).equals("http://h:80/movie/u%20ser/p%26ss/102.mkv"), "play URL");
        XtreamVodData.Info empty = XtreamVodData.info("{\"info\":[],\"movie_data\":null}", blue);
        check("الفيل الأزرق".equals(empty.name) && empty.poster.equals(blue.poster), "missing info falls back to list data");

        check("1:02:03".equals(XtreamVodData.clock(3723000)) && "0:59".equals(XtreamVodData.clock(59999)), "clock");
        XtreamVodData.Movie copy = XtreamVodData.Movie.from(toy.json());
        check(copy.id.equals(toy.id) && copy.dubbed && copy.name.equals(toy.name), "cache round trip");
        System.out.println("XtreamVodDataTest OK " + checks + " checks");
    }
}
