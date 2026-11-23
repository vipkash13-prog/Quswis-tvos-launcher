package com.techgenius.tvoslauncher;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONObject;

/** Where the viewer stopped in each movie, plus the last chosen sound and subtitle languages. */
final class VodProgress {
    private VodProgress() {}
    private static SharedPreferences prefs(Context c) { return c.getApplicationContext().getSharedPreferences("vod_progress", Context.MODE_PRIVATE); }

    /** Saved position in ms, or 0 when the movie was not started, barely started or already finished. */
    static long resume(Context c, String kind, String id) {
        try {
            JSONObject o = new JSONObject(prefs(c).getString(kind + ":" + id, "{}"));
            long pos = o.optLong("pos"), dur = o.optLong("dur");
            if (pos < 30_000L) return 0;
            if (dur > 0 && dur - pos < 90_000L) return 0;
            return pos;
        } catch (Exception e) { return 0; }
    }

    static void save(Context c, String kind, String id, String name, String poster, long pos, long dur) {
        if (id == null || id.isEmpty() || pos < 0) return;
        try {
            JSONObject o = new JSONObject().put("pos", pos).put("dur", Math.max(0, dur)).put("name", name).put("poster", poster)
                    .put("updated", System.currentTimeMillis());
            prefs(c).edit().putString(kind + ":" + id, o.toString()).apply();
        } catch (Exception ignored) {}
    }

    static String audio(Context c) { return prefs(c).getString("audio_lang", ""); }
    static String text(Context c) { return prefs(c).getString("text_lang", ""); }
    static void audio(Context c, String lang) { prefs(c).edit().putString("audio_lang", lang == null ? "" : lang).apply(); }
    /** {@code "off"} means the viewer turned subtitles off. */
    static void text(Context c, String lang) { prefs(c).edit().putString("text_lang", lang == null ? "" : lang).apply(); }
}
