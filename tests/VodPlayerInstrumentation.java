package com.techgenius.tvoslauncher;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.View;
import androidx.media3.common.C;
import java.io.File;
import java.io.FileOutputStream;

/**
 * Emulator test of the films/episodes player with real test films (tests/make_test_films.sh) served by
 * tests/fake_xtream_server.py: ▶ forward and ◀ back in full screen, the progress bar filling from the left,
 * Arabic sound by default when present, otherwise the original sound with Arabic subtitles shown, the
 * ▼ sound/subtitle menu, and live channels keeping ◀ ▶ for the buttons with no progress bar.
 */
public final class VodPlayerInstrumentation extends Instrumentation {
    private static final String SERVER = "http://10.0.2.2:8765";
    private MainActivity host;
    private LiveTvDialog dialog;

    @Override public void onCreate(Bundle arguments) { super.onCreate(arguments); start(); }
    private void check(boolean value, String message) { if (!value) throw new AssertionError(message); }
    private void progress(String stage) { Bundle b = new Bundle(); b.putString("stream", stage + "\n"); sendStatus(1, b); }
    private interface Condition { boolean ok(); }
    private boolean waitFor(Condition condition, long millis) {
        long end = SystemClock.uptimeMillis() + millis;
        while (SystemClock.uptimeMillis() < end) {
            boolean[] ok = {false};
            runOnMainSync(() -> ok[0] = condition.ok());
            if (ok[0]) return true;
            SystemClock.sleep(250);
        }
        return false;
    }
    private void shot(String name) throws Exception {
        SystemClock.sleep(600); waitForIdleSync();
        Bitmap screenshot = getUiAutomation().takeScreenshot();
        check(screenshot != null, "No screenshot for " + name);
        File file = new File(getTargetContext().getExternalFilesDir(null), name);
        try (FileOutputStream output = new FileOutputStream(file)) { screenshot.compress(Bitmap.CompressFormat.PNG, 100, output); }
        screenshot.recycle();
    }
    private LiveTvData.Channel channel(String id, String name, String url, String feed) {
        LiveTvData.Channel c = new LiveTvData.Channel();
        c.id = id; c.name = name; c.sourceName = name; c.website = SERVER;
        LiveTvData.Endpoint e = new LiveTvData.Endpoint(); e.url = url; e.feed = feed; c.streams.add(e);
        return c;
    }
    /** Main thread only: language of the selected track of a type, "" when none. */
    private String selected(int type) {
        for (LiveTvPlayer.Choice c : dialog.engine.choices(type)) if (c.selected) return c.label;
        return "";
    }
    private long position() { long[] p = {0}; runOnMainSync(() -> p[0] = dialog.engine.player.getCurrentPosition()); return p[0]; }
    private void key(int code) { sendKeyDownUpSync(code); SystemClock.sleep(400); waitForIdleSync(); }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            android.content.Context app = getTargetContext();
            app.getSharedPreferences("setup", 0).edit().putBoolean("setup_done", true).commit();
            Profiles.homePrefs(app).edit().putBoolean("asked_default_home", true).commit();
            app.getSharedPreferences("live_tv_center", 0).edit().putInt("section", 7).commit();
            Intent launch = new Intent(app, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            host = (MainActivity) startActivitySync(launch); waitForIdleSync();
            runOnMainSync(() -> { LiveTvDialog.open(host, host.getWindow().getDecorView()); dialog = host.liveTvDialog; });
            check(dialog != null && dialog.isShowing(), "Live TV center did not open");

            // 1) A film with English sound first and Arabic sound second: Arabic sound, no subtitles.
            LiveTvData.Channel arabic = channel("xtream-vod:6001", "فيلم بصوت عربي", SERVER + "/movie/tester/secret/6001.mkv", "Xtream Movie");
            runOnMainSync(() -> { dialog.play(arabic, 0); dialog.setFull(true); });
            check(waitFor(() -> dialog.engine.rendered && dialog.engine.player.getDuration() > 0, 90000), "The film did not start playing");
            String[] sound = {""}, subtitle = {""};
            check(waitFor(() -> { sound[0] = selected(C.TRACK_TYPE_AUDIO); subtitle[0] = selected(C.TRACK_TYPE_TEXT); return sound[0].equals("العربية"); }, 15000),
                    "Arabic sound was not chosen by default: sound=" + sound[0]);
            check(subtitle[0].isEmpty(), "Subtitles should be off with Arabic sound: " + subtitle[0]);
            progress("VOD_PLAYER_ARABIC_SOUND_DEFAULT");

            long before = position();
            key(KeyEvent.KEYCODE_DPAD_RIGHT);
            check(waitFor(() -> dialog.engine.player.getCurrentPosition() >= before + 8000, 10000), "▶ did not move forward: " + before + " → " + position());
            long ahead = position();
            key(KeyEvent.KEYCODE_DPAD_RIGHT);
            check(waitFor(() -> dialog.engine.player.getCurrentPosition() >= ahead + 8000, 10000), "Second ▶ did not move forward: " + ahead + " → " + position());
            long further = position();
            key(KeyEvent.KEYCODE_DPAD_LEFT);
            check(waitFor(() -> dialog.engine.player.getCurrentPosition() <= further - 8000, 10000), "◀ did not move back: " + further + " → " + position());
            progress("VOD_PLAYER_SEEK " + before + " → " + ahead + " → " + further + " → " + position());

            boolean[] bar = {false};
            int[] fill = {0, 0, 0};
            runOnMainSync(() -> { dialog.updateProgress(); bar[0] = dialog.progressBox.getVisibility() == View.VISIBLE;
                fill[0] = dialog.progressFill.getLeft(); fill[1] = dialog.progressFill.getWidth(); fill[2] = dialog.progressBox.getWidth(); });
            SystemClock.sleep(300);
            runOnMainSync(() -> { fill[0] = dialog.progressFill.getLeft(); fill[1] = dialog.progressFill.getWidth(); fill[2] = dialog.progressBox.getWidth(); });
            check(bar[0], "The progress bar is not shown for a film");
            check(fill[1] > 0 && fill[0] < fill[2] / 10, "The progress bar does not fill from the left: left=" + fill[0] + " width=" + fill[1] + " of " + fill[2]);
            progress("VOD_PLAYER_PROGRESS_FROM_LEFT left=" + fill[0] + " width=" + fill[1] + "/" + fill[2]);
            shot("vod-player-seek.png");

            key(KeyEvent.KEYCODE_DPAD_DOWN);
            String[] menu = {""};
            check(waitFor(() -> dialog.panel != null, 5000), "▼ did not open the sound and subtitles menu");
            runOnMainSync(() -> { StringBuilder b = new StringBuilder(); collect(dialog.panel, b); menu[0] = b.toString(); });
            check(menu[0].contains("الصوت والترجمة") && menu[0].contains("✓ العربية") && menu[0].contains("الإنجليزية") && menu[0].contains("✓ بدون ترجمة") && menu[0].contains("حجم خط الترجمة") && menu[0].contains("✓ كبير"),
                    "Menu content: " + menu[0]);
            progress("VOD_PLAYER_MENU");
            shot("vod-player-menu.png");
            key(KeyEvent.KEYCODE_BACK);
            check(dialog.panel == null && dialog.full, "BACK did not close only the menu");

            // 2) A film with English sound only: original sound and Arabic subtitles on screen.
            LiveTvData.Channel original = channel("xtream-ep:6002", "حلقة بصوت أصلي", SERVER + "/movie/tester/secret/6002.mkv", "Xtream Episode");
            runOnMainSync(() -> dialog.play(original, 0));
            check(waitFor(() -> dialog.engine.rendered && dialog.engine.channel == original, 90000), "The second film did not start playing");
            check(waitFor(() -> { sound[0] = selected(C.TRACK_TYPE_AUDIO); subtitle[0] = selected(C.TRACK_TYPE_TEXT); return subtitle[0].equals("العربية"); }, 15000),
                    "Arabic subtitles were not chosen: sound=" + sound[0] + " subtitles=" + subtitle[0]);
            check(sound[0].equals("الإنجليزية"), "Original sound expected: " + sound[0]);
            check(waitFor(() -> dialog.subtitles.getVisibility() == View.VISIBLE && dialog.subtitles.getText().toString().contains("ترجمة عربية"), 20000),
                    "Arabic subtitles are not shown on screen: '" + dialog.subtitles.getText() + "'");
            progress("VOD_PLAYER_ORIGINAL_SOUND_ARABIC_SUBTITLES");

            // Subtitle size: large by default, readable from a sofa (at least 5% of the screen height), above the progress bar.
            float[] size = {0}; int[] place = {0, 0, 0};
            runOnMainSync(() -> { dialog.showControlsForTest(); size[0] = dialog.subtitles.getTextSize(); place[2] = dialog.getWindow().getDecorView().getHeight(); });
            SystemClock.sleep(400); waitForIdleSync();
            runOnMainSync(() -> { int[] a = new int[2], b = new int[2]; dialog.subtitles.getLocationOnScreen(a); dialog.progressBox.getLocationOnScreen(b);
                place[0] = a[1] + dialog.subtitles.getHeight(); place[1] = dialog.progressBox.getVisibility() == View.VISIBLE ? b[1] : Integer.MAX_VALUE; });
            check(size[0] >= place[2] * 0.05f, "Subtitles too small: " + size[0] + "px on a " + place[2] + "px screen");
            check(place[0] <= place[1], "Subtitles cover the progress bar: subtitle bottom " + place[0] + ", bar top " + place[1]);
            progress("VOD_PLAYER_SUBTITLE_LARGE " + size[0] + "px of " + place[2] + "px, bottom " + place[0] + " above bar " + place[1]);
            shot("vod-player-subtitles.png");
            SystemClock.sleep(4800); waitForIdleSync();
            int[] low = {0};
            runOnMainSync(() -> { int[] a = new int[2]; dialog.subtitles.getLocationOnScreen(a); low[0] = a[1] + dialog.subtitles.getHeight(); });
            check(low[0] < place[2] && place[2] - low[0] >= place[2] * 0.015f, "With the buttons hidden, subtitles should sit a little above the edge: bottom " + low[0]);
            progress("VOD_PLAYER_SUBTITLE_NEAR_EDGE bottom " + low[0]);
            shot("vod-player-subtitles-clean.png");

            float[] medium = {0}; int[] saved = {0};
            runOnMainSync(() -> { dialog.subtitleSize(1); medium[0] = dialog.subtitles.getTextSize(); saved[0] = dialog.repository.prefs.getInt("subtitle_size", -1); });
            check(medium[0] < size[0] && saved[0] == 1, "Medium size not applied or not saved: " + medium[0] + " / saved " + saved[0]);
            runOnMainSync(() -> dialog.subtitleSize(2));
            progress("VOD_PLAYER_SUBTITLE_SIZE_SAVED");

            // 3) A live channel keeps ◀ ▶ for the buttons, with no progress bar or subtitles.
            LiveTvData.Channel live = channel("xtream:777", "قناة مباشرة", SERVER + "/live/tester/secret/777.ts", "Xtream Live");
            runOnMainSync(() -> { dialog.play(live, 0); dialog.play.requestFocus(); });
            SystemClock.sleep(800); waitForIdleSync();
            runOnMainSync(() -> dialog.updateProgress());
            check(dialog.progressBox.getVisibility() != View.VISIBLE && dialog.subtitles.getVisibility() != View.VISIBLE, "Live channel shows the film progress bar or subtitles");
            View[] focused = {null};
            key(KeyEvent.KEYCODE_DPAD_RIGHT);
            runOnMainSync(() -> focused[0] = dialog.getCurrentFocus());
            check(focused[0] == dialog.favorite, "▶ on a live channel should still move between the buttons, focus=" + focused[0]);
            progress("VOD_PLAYER_LIVE_UNCHANGED");

            runOnMainSync(() -> dialog.dismiss());
            result.putString("stream", "VOD_PLAYER_OK: Arabic sound default, seek forward/back, progress from the left, menu, original sound with Arabic subtitles, live unchanged\n");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable error) {
            result.putString("stream", "VOD_PLAYER_FAILED: " + error + "\n");
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    private static void collect(View v, StringBuilder out) {
        if (v instanceof android.widget.TextView) out.append(((android.widget.TextView) v).getText()).append(" | ");
        if (v instanceof android.view.ViewGroup) for (int i = 0; i < ((android.view.ViewGroup) v).getChildCount(); i++) collect(((android.view.ViewGroup) v).getChildAt(i), out);
    }
}
