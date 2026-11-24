package com.techgenius.tvoslauncher;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.View;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import java.util.concurrent.Callable;

/**
 * Drives the real launcher on Android 14 against a local Xtream-style server (127.0.0.1:8099):
 * the new "أفلام ومسلسلات" lens in the classic look and in the night-scenes look, posters, filters,
 * details, real playback, Arabic sound / Arabic subtitles defaults, the sound and subtitle menu,
 * remote seeking and resume.
 */
@androidx.media3.common.util.UnstableApi
public final class VodInstrumentation extends Instrumentation {
    private MainActivity host;
    private String size = "1080";

    private void check(boolean ok, String msg) { if (!ok) throw new AssertionError(msg); }
    private void progress(String s) { Bundle b = new Bundle(); b.putString("stream", s + "\n"); sendStatus(1, b); android.util.Log.i("VodTest", s); }
    private boolean waitFor(Callable<Boolean> c, int seconds) throws Exception {
        long end = SystemClock.uptimeMillis() + seconds * 1000L;
        while (SystemClock.uptimeMillis() < end) {
            final boolean[] r = {false}; final Throwable[] err = {null};
            runOnMainSync(() -> { try { r[0] = c.call(); } catch (Throwable t) { err[0] = t; } });
            if (err[0] == null && r[0]) return true;
            SystemClock.sleep(250);
        }
        return false;
    }
    private <T> T main(Callable<T> c) {
        Object[] r = {null}; Throwable[] err = {null};
        runOnMainSync(() -> { try { r[0] = c.call(); } catch (Throwable t) { err[0] = t; } });
        if (err[0] != null) throw new RuntimeException(err[0]);
        @SuppressWarnings("unchecked") T t = (T) r[0];
        return t;
    }
    private void key(int code) { sendKeyDownUpSync(code); waitForIdleSync(); SystemClock.sleep(250); }
    private void shot(String name) {
        try {
            SystemClock.sleep(700);
            Bitmap b = getUiAutomation().takeScreenshot();
            if (b == null) { progress("VOD_SHOT_MISSING " + name); return; }
            File f = new File(getTargetContext().getExternalFilesDir(null), "vod-" + name + "-" + size + ".png");
            try (FileOutputStream out = new FileOutputStream(f)) { b.compress(Bitmap.CompressFormat.PNG, 100, out); }
            progress("VOD_SHOT " + f.getName());
        } catch (Throwable t) { progress("VOD_SHOT_FAILED " + name + " " + t); }
    }
    private VodDialog dialog() { return host.vodDialog; }
    private View focus() { return main(() -> dialog() != null ? dialog().getCurrentFocus() : host.getCurrentFocus()); }

    private MainActivity launch(String look) throws Exception {
        Context ctx = getTargetContext();
        Scenes.setLook(ctx, look);
        Intent i = new Intent(ctx, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        MainActivity a = (MainActivity) startActivitySync(i);
        waitForIdleSync();
        SystemClock.sleep(2500);
        return a;
    }

    /** Lens exists, sits directly under the live lens with the same size, and is visible. */
    private void checkLens(String look) throws Exception {
        check(waitFor(() -> host.vodShortcut != null && host.vodShortcut.getVisibility() == View.VISIBLE && host.vodShortcut.isAttachedToWindow(), 15),
                look + ": movies lens is not visible");
        int[] live = main(() -> { int[] p = new int[2]; host.liveShortcut.getLocationOnScreen(p); return new int[]{p[0], p[1], host.liveShortcut.getWidth(), host.liveShortcut.getHeight()}; });
        int[] vod = main(() -> { int[] p = new int[2]; host.vodShortcut.getLocationOnScreen(p); return new int[]{p[0], p[1], host.vodShortcut.getWidth(), host.vodShortcut.getHeight()}; });
        String label = main(() -> String.valueOf(((TextView) ((android.widget.LinearLayout) host.vodShortcut).getChildAt(0)).getText()));
        progress("VOD_LENS " + look + " live=" + java.util.Arrays.toString(live) + " vod=" + java.util.Arrays.toString(vod) + " label=" + label);
        check("أفلام ومسلسلات".equals(label), "lens label");
        check(vod[0] == live[0] && vod[2] == live[2] && vod[3] == live[3], look + ": lens must match the live lens size and column");
        check(vod[1] > live[1] + live[3] - 2, look + ": lens must be directly under the live lens");
        int screenH = main(() -> host.getWindow().getDecorView().getHeight());
        check(vod[1] + vod[3] < screenH, look + ": lens must be fully on screen");
    }

    /**
     * Focus the live lens the way the launcher itself does when a window closes, then make sure Home's own
     * start-up focus (slower at 4K) has not moved it again before the test presses a key.
     */
    private void focusLive() throws Exception {
        long end = SystemClock.uptimeMillis() + 20_000;
        while (SystemClock.uptimeMillis() < end) {
            runOnMainSync(() -> host.liveShortcut.requestFocusFromTouch());
            waitForIdleSync();
            SystemClock.sleep(1500);
            if (main(() -> host.getCurrentFocus() == host.liveShortcut && host.visibleClassicFocus(host.liveShortcut) && host.visibleClassicFocus(host.vodShortcut))) return;
        }
        throw new AssertionError("live lens could not keep focus: " + main(() -> "focus=" + host.getCurrentFocus() + " touch=" + host.liveShortcut.isInTouchMode()
                + " liveAlpha=" + host.liveShortcut.getAlpha() + " vodAlpha=" + host.vodShortcut.getAlpha()));
    }

    private String state() {
        return main(() -> dialog() == null ? "no window" : "player=" + (dialog().playerLayer != null) + " details=" + (dialog().details != null)
                + " tracks=" + (dialog().tracksPanel != null) + " focus=" + dialog().getCurrentFocus() + " windowFocus=" + dialog().getWindow().getDecorView().hasWindowFocus()
                + " homeFocus=" + host.hasWindowFocus());
    }

    /** On-screen box of a view: left, top, right, bottom. */
    private int[] box(View v) {
        return main(() -> { int[] p = new int[2]; v.getLocationOnScreen(p); return new int[]{p[0], p[1], p[0] + v.getWidth(), p[1] + v.getHeight()}; });
    }

    /**
     * Every lens that is switched on is shown, one column, in order, with no empty place between two lenses,
     * fully on screen and never over the app strip (its measured top and its first app tile).
     */
    private void checkColumn(String look, boolean vodOn) throws Exception {
        boolean scenes = Scenes.LOOK_SCENES.equals(look);
        java.util.List<View> expected = new java.util.ArrayList<>();
        java.util.List<String> names = new java.util.ArrayList<>();
        if (!scenes) { expected.add(host.weatherCard); names.add("weather"); }
        expected.add(host.prayerCard); names.add("prayer");
        expected.add(host.footballShortcut); names.add("matches");
        expected.add(host.newsShortcut); names.add("news");
        expected.add(host.liveShortcut); names.add("live");
        if (vodOn) { expected.add(host.vodShortcut); names.add("movies"); }
        check(waitFor(() -> { for (View v : expected) if (v == null || !v.isShown()) return false; return !vodOn || host.vodShortcut.isShown(); }, 15),
                look + ": a switched-on lens is not shown: " + main(() -> { StringBuilder b = new StringBuilder(); for (int i = 0; i < expected.size(); i++) b.append(names.get(i)).append('=').append(expected.get(i) != null && expected.get(i).isShown()).append(' '); return b.toString(); }));
        if (!vodOn) check(waitFor(() -> host.vodShortcut.getVisibility() != View.VISIBLE, 10), look + ": movies lens must disappear when switched off");
        SystemClock.sleep(800);
        waitForIdleSync();
        int stripTop = main(() -> host.appStripTop());
        int firstTile = main(() -> {
            View t = scenes ? (host.sceneHome.dockTiles.isEmpty() ? null : host.sceneHome.dockTiles.get(0)) : (host.tiles.isEmpty() ? null : host.tiles.get(0));
            if (t == null) return Integer.MAX_VALUE;
            int[] p = new int[2]; t.getLocationOnScreen(p); return p[1];
        });
        int screenH = main(() -> host.getWindow().getDecorView().getHeight());
        int pill = main(() -> host.dp(WeatherView.COMPACT_H));
        StringBuilder where = new StringBuilder();
        int[] prev = null;
        for (int i = 0; i < expected.size(); i++) {
            int[] b = box(expected.get(i));
            where.append(names.get(i)).append(java.util.Arrays.toString(b)).append(' ');
            check(b[1] >= 0 && b[3] <= screenH, look + ": " + names.get(i) + " must be fully on screen " + where);
            check(b[3] <= stripTop && b[3] <= firstTile, look + ": " + names.get(i) + " must be above the app strip (strip=" + stripTop + " tile=" + firstTile + ") " + where);
            if (prev != null) {
                check(b[0] == prev[0], look + ": " + names.get(i) + " must be in the same column " + where);
                check(b[1] >= prev[3], look + ": " + names.get(i) + " overlaps the lens above " + where);
                check(b[1] - prev[3] < pill, look + ": empty place above " + names.get(i) + " " + where);
            }
            prev = b;
        }
        progress("VOD_COLUMN " + look + (vodOn ? "" : " movies-off") + " strip=" + stripTop + " tile=" + firstTile + " " + where);
    }

    private int count() { return main(() -> dialog().adapter.items.size()); }

    @Override public void onCreate(Bundle args) { super.onCreate(args); if (args != null && args.getString("size") != null) size = args.getString("size"); start(); }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            Context ctx = getTargetContext();
            ctx.getSharedPreferences("setup", 0).edit().putBoolean("setup_done", true).commit();
            Profiles.homePrefs(ctx).edit().putBoolean("asked_default_home", true).commit();
            ctx.getSharedPreferences("livestream", 0).edit().putBoolean("enabled", true).commit();
            // All lenses on together, as on the viewer's TV: prayer, matches, news, live and movies (and weather in classic).
            PrayerTimes.setEnabled(ctx, true);
            FootballScores.setEnabled(ctx, true);
            WorldNews.setEnabled(ctx, true);
            XtreamVodSource.setEnabled(ctx, true);
            Weather.prefs(ctx).edit().remove("enabled").commit();
            ctx.getSharedPreferences("vod_progress", 0).edit().clear().commit();
            new File(ctx.getFilesDir(), "vod/movies.json").delete();
            XtreamAccount.save(ctx, "http://127.0.0.1:8099", "test", "secret");

            // ---- Classic look ----
            // Movies switched off in Settings: the lens is gone and the others close up.
            XtreamVodSource.setEnabled(ctx, false);
            host = launch(Scenes.LOOK_CLASSIC);
            checkColumn(Scenes.LOOK_CLASSIC, false);
            XtreamVodSource.setEnabled(ctx, true);
            host = launch(Scenes.LOOK_CLASSIC);
            checkColumn(Scenes.LOOK_CLASSIC, true);
            checkLens("classic");
            shot("home-classic");
            focusLive();
            String beforeDown = main(() -> "before=" + host.getCurrentFocus() + " info=" + host.classicInfoViews().size() + " liveIn=" + host.classicInfoViews().contains(host.liveShortcut)
                    + " vodIn=" + host.classicInfoViews().contains(host.vodShortcut) + " scenes=" + Scenes.isScenesLook(host) + " folder=" + host.folderMode + " resumed=" + host.resumed);
            key(KeyEvent.KEYCODE_DPAD_DOWN);
            check(main(() -> host.getCurrentFocus() == host.vodShortcut), "classic: DPAD_DOWN from live must reach the movies lens, got " + main(() -> host.getCurrentFocus()) + " " + beforeDown);
            key(KeyEvent.KEYCODE_DPAD_CENTER);
            check(waitFor(() -> dialog() != null && dialog().isShowing(), 10), "classic: OK on the lens must open the movies window");
            progress("VOD_OPEN_CLASSIC_OK");

            // ---- Library, adult hidden, posters ----
            check(waitFor(() -> dialog().library != null && dialog().adapter.items.size() > 0, 60), "movies did not load");
            progress("VOD_MOVIES " + count());
            check(count() == 4, "4 movies expected (adult hidden), got " + count());
            for (XtreamVodData.Category c : dialog().categories.items) check(!XtreamVodData.adult(c.name), "adult category shown: " + c.name);
            check(waitFor(() -> {
                int ready = 0;
                for (int i = 0; i < dialog().grid.getChildCount(); i++) {
                    View card = dialog().grid.getChildAt(i);
                    if (card instanceof android.widget.FrameLayout && LiveTvImages.ready((android.widget.ImageView) ((android.widget.FrameLayout) card).getChildAt(0))) ready++;
                }
                return ready >= 3;
            }, 30), "posters did not load");
            runOnMainSync(() -> dialog().grid.requestFocus());
            waitForIdleSync();
            int[] firstCard = main(() -> { View v = dialog().grid.getChildAt(dialog().adapter.positionOf(0)); int[] a = new int[2]; v.getLocationOnScreen(a); return new int[]{a[0], v.getWidth()}; });
            int[] lastCard = main(() -> { View v = dialog().grid.getChildAt(dialog().adapter.positionOf(3)); int[] a = new int[2]; v.getLocationOnScreen(a); return new int[]{a[0], v.getWidth()}; });
            int categoriesLeft = main(() -> { int[] a = new int[2]; dialog().categoryList.getLocationOnScreen(a); return a[0]; });
            progress("VOD_GRID_ORDER first=" + firstCard[0] + " last=" + lastCard[0] + " categories=" + categoriesLeft);
            check(firstCard[0] > lastCard[0] && categoriesLeft - (firstCard[0] + firstCard[1]) < categoriesLeft / 10, "first movie must be at the right, next to the categories");
            check(main(() -> dialog().grid.getSelectedItemPosition() == dialog().adapter.positionOf(0)), "the first movie must be selected");
            key(KeyEvent.KEYCODE_DPAD_LEFT);
            check(main(() -> dialog().adapter.getItem(dialog().grid.getSelectedItemPosition()) == dialog().adapter.items.get(1)), "LEFT must move to the next movie");
            key(KeyEvent.KEYCODE_DPAD_LEFT); key(KeyEvent.KEYCODE_DPAD_LEFT); key(KeyEvent.KEYCODE_DPAD_LEFT);
            check(main(() -> dialog().adapter.getItem(dialog().grid.getSelectedItemPosition()) == dialog().adapter.items.get(3)), "LEFT must stop at the last movie, never on an empty place");
            runOnMainSync(() -> dialog().grid.setSelection(dialog().adapter.positionOf(0)));
            key(KeyEvent.KEYCODE_DPAD_RIGHT);
            check(main(() -> dialog().getCurrentFocus() == dialog().categoryList), "RIGHT from the first movie must reach the categories");
            key(KeyEvent.KEYCODE_DPAD_LEFT);
            check(main(() -> dialog().getCurrentFocus() == dialog().grid), "LEFT from the categories must return to the movies");
            progress("VOD_GRID_ORDER_OK");
            shot("grid");

            // ---- Filters ----
            runOnMainSync(() -> dialog().filterDub.performClick());
            check(count() == 1 && main(() -> dialog().adapter.items.get(0).dubbed), "dubbed filter");
            runOnMainSync(() -> dialog().filterSub.performClick());
            check(count() == 2, "subtitled filter, got " + count());
            runOnMainSync(() -> dialog().filterAll.performClick());
            check(count() == 4, "all filter");
            progress("VOD_FILTERS_OK");

            // ---- Movie with one English sound and an Arabic subtitle: original sound + Arabic subtitles ----
            int blue = main(() -> { for (int i = 0; i < dialog().adapter.items.size(); i++) if ("101".equals(dialog().adapter.items.get(i).id)) return dialog().adapter.positionOf(i); return -1; });
            check(blue >= 0, "movie 101 listed");
            runOnMainSync(() -> { dialog().grid.requestFocus(); dialog().grid.setSelection(blue); });
            waitForIdleSync();
            key(KeyEvent.KEYCODE_DPAD_CENTER);
            check(waitFor(() -> dialog().details != null, 10), "details did not open");
            View play = focus();
            check(play instanceof TextView && String.valueOf(((TextView) play).getText()).contains("تشغيل"), "Play must have focus, got " + play);
            key(KeyEvent.KEYCODE_DPAD_CENTER);
            check(waitFor(() -> dialog().player != null && dialog().player.rendered, 90), "movie 101 did not render a frame; status=" + main(() -> dialog().playerStatus == null ? "" : String.valueOf(dialog().playerStatus.getText())));
            check(waitFor(() -> dialog().player.subtitlesOn() && dialog().player.choices(androidx.media3.common.C.TRACK_TYPE_TEXT).size() == 1
                    && dialog().player.choices(androidx.media3.common.C.TRACK_TYPE_TEXT).get(0).selected, 20), "Arabic subtitles must be on for a file without Arabic sound");
            check(waitFor(() -> dialog().subtitle != null && dialog().subtitle.getText().toString().contains("مرحبا"), 20), "Arabic subtitle text did not show");
            progress("VOD_ARABIC_SUBTITLES_OK audio=" + main(() -> dialog().player.selectedAudio()));
            // Pause: the emulator has no sound card, so playback can run faster than real time and reach the end on the slow 4K run.
            key(KeyEvent.KEYCODE_DPAD_CENTER);
            check(waitFor(() -> !dialog().player.playing(), 10), "OK must pause the movie");
            shot("player-subtitles");
            key(KeyEvent.KEYCODE_DPAD_DOWN);
            check(waitFor(() -> dialog().tracksPanel != null, 15), "sound/subtitle menu did not open; focus=" + focus() + " player=" + main(() -> dialog().playerLayer != null));
            String menu = main(() -> allText(dialog().tracksPanel));
            progress("VOD_MENU_101 " + menu.replace('\n', '|'));
            check(menu.contains("صوت واحد فقط"), "single-sound file must say there are no other options");
            check(menu.contains("العربية") && menu.contains("الإنجليزية"), "menu lists languages by name");
            key(KeyEvent.KEYCODE_BACK);
            check(waitFor(() -> dialog().tracksPanel == null, 5), "menu did not close");
            key(KeyEvent.KEYCODE_BACK);
            check(waitFor(() -> dialog().playerLayer == null && dialog().details != null, 20), "BACK must return from the player to the details: " + state());
            key(KeyEvent.KEYCODE_BACK);
            check(waitFor(() -> dialog().details == null, 5), "BACK must close the details");

            // ---- Movie with Arabic + English sound: Arabic sound, no subtitles; menu; seek; resume ----
            int inception = main(() -> { for (int i = 0; i < dialog().adapter.items.size(); i++) if ("102".equals(dialog().adapter.items.get(i).id)) return dialog().adapter.positionOf(i); return -1; });
            runOnMainSync(() -> { dialog().grid.requestFocus(); dialog().grid.setSelection(inception); });
            waitForIdleSync();
            key(KeyEvent.KEYCODE_DPAD_CENTER);
            check(waitFor(() -> dialog().details != null && dialog().currentInfo != null, 20), "details with info did not open");
            shot("details");
            String detailText = main(() -> allText(dialog().details));
            check(detailText.contains("2010") && detailText.contains("خيال علمي") && detailText.contains("لص يسرق"), "details text: " + detailText.replace('\n', '|'));
            key(KeyEvent.KEYCODE_DPAD_CENTER);
            check(waitFor(() -> dialog().player != null && dialog().player.rendered, 90), "movie 102 did not render");
            check(waitFor(() -> VodPlayer.arabic(dialog().player.selectedAudio()), 20), "Arabic sound must be chosen by default, got " + main(() -> dialog().player.selectedAudio()));
            check(!main(() -> dialog().player.subtitlesOn()), "no subtitles over Arabic sound by default");
            progress("VOD_ARABIC_AUDIO_DEFAULT_OK");

            // Pause first so the checks measure the seek itself, not playback moving on (the 4K emulator is slow).
            key(KeyEvent.KEYCODE_DPAD_CENTER);
            check(waitFor(() -> !dialog().player.playing(), 10), "OK must pause the movie");
            long before = main(() -> dialog().player.position());
            for (int i = 0; i < 4; i++) key(KeyEvent.KEYCODE_DPAD_RIGHT);
            check(waitFor(() -> dialog().player.position() >= before + 35_000, 15), "RIGHT must seek forward; before=" + before + " now=" + main(() -> dialog().player.position()));
            long ahead = main(() -> dialog().player.position());
            key(KeyEvent.KEYCODE_DPAD_LEFT);
            check(waitFor(() -> dialog().player.position() <= ahead - 5_000, 15), "LEFT must seek back; ahead=" + ahead + " now=" + main(() -> dialog().player.position()));
            key(KeyEvent.KEYCODE_DPAD_RIGHT);
            check(waitFor(() -> dialog().progressFill.getWidth() > 0 && dialog().progressFill.getLeft() == 0, 5), "progress bar must fill from the left");
            key(KeyEvent.KEYCODE_DPAD_CENTER);
            check(waitFor(() -> dialog().player.playing(), 10), "OK must resume the movie");
            // Pause again for the menu checks (no sound card in the emulator: playback can run ahead and end the movie).
            key(KeyEvent.KEYCODE_DPAD_CENTER);
            check(waitFor(() -> !dialog().player.playing(), 10), "OK must pause the movie again");
            progress("VOD_SEEK_OK pos=" + main(() -> dialog().player.position()) + " fill=" + main(() -> dialog().progressFill.getWidth()));
            shot("player-controls");

            key(KeyEvent.KEYCODE_DPAD_DOWN);
            check(waitFor(() -> dialog().tracksPanel != null && dialog().player.choices(androidx.media3.common.C.TRACK_TYPE_AUDIO).size() == 2, 15), "menu with 2 sounds");
            shot("tracks");
            VodPlayer.Choice english = main(() -> { for (VodPlayer.Choice c : dialog().player.choices(androidx.media3.common.C.TRACK_TYPE_AUDIO)) if (!VodPlayer.arabic(c.language)) return c; return null; });
            check(english != null, "English sound listed");
            runOnMainSync(() -> dialog().player.choose(english));
            check(waitFor(() -> !VodPlayer.arabic(dialog().player.selectedAudio()), 15), "choosing English sound must switch the sound");
            check("eng".equals(VodProgress.audio(ctx)) || "en".equals(VodProgress.audio(ctx)), "the pick must be remembered, got " + VodProgress.audio(ctx));
            VodPlayer.Choice arabic = main(() -> { for (VodPlayer.Choice c : dialog().player.choices(androidx.media3.common.C.TRACK_TYPE_AUDIO)) if (VodPlayer.arabic(c.language)) return c; return null; });
            runOnMainSync(() -> dialog().player.choose(arabic));
            check(waitFor(() -> VodPlayer.arabic(dialog().player.selectedAudio()), 15), "switch back to Arabic sound");
            key(KeyEvent.KEYCODE_BACK);
            progress("VOD_TRACK_MENU_OK");

            long stopped = main(() -> dialog().player.position());
            key(KeyEvent.KEYCODE_BACK);
            check(waitFor(() -> dialog().playerLayer == null && dialog().details != null, 10), "back to details");
            long saved = VodProgress.resume(ctx, VodDialog.KIND, "102");
            String resume = String.valueOf(((TextView) focus()).getText());
            progress("VOD_RESUME saved=" + saved + " stopped=" + stopped + " button=" + resume);
            check(saved > 30_000 && resume.contains("متابعة من"), "resume must be offered");
            key(KeyEvent.KEYCODE_BACK);
            key(KeyEvent.KEYCODE_BACK);
            check(waitFor(() -> host.vodDialog == null, 10), "BACK must close the movies window");
            boolean back = waitFor(() -> host.getCurrentFocus() == host.vodShortcut, 10);
            check(back, "focus must return to the movies lens: " + main(() -> "focus=" + host.getCurrentFocus() + " alpha=" + host.vodShortcut.getAlpha()
                    + " visible=" + host.visibleClassicFocus(host.vodShortcut) + " shown=" + host.vodShortcut.isShown() + " window=" + host.hasWindowFocus()
                    + " resumed=" + host.resumed + " touch=" + host.vodShortcut.isInTouchMode() + " focusable=" + host.vodShortcut.isFocusable()));
            progress("VOD_CLASSIC_OK");

            // ---- Night-scenes look ----
            XtreamVodSource.setEnabled(ctx, false);
            host = launch(Scenes.LOOK_SCENES);
            checkColumn(Scenes.LOOK_SCENES, false);
            XtreamVodSource.setEnabled(ctx, true);
            host = launch(Scenes.LOOK_SCENES);
            checkColumn(Scenes.LOOK_SCENES, true);
            checkLens("scenes");
            shot("home-scenes");
            focusLive();
            key(KeyEvent.KEYCODE_DPAD_DOWN);
            check(main(() -> host.getCurrentFocus() == host.vodShortcut), "scenes: DPAD_DOWN from live must reach the movies lens, got " + main(() -> host.getCurrentFocus()));
            key(KeyEvent.KEYCODE_DPAD_CENTER);
            check(waitFor(() -> dialog() != null && dialog().isShowing() && dialog().adapter.items.size() == 4, 30), "scenes: the lens must open the movies window");
            shot("grid-scenes");
            runOnMainSync(() -> dialog().tabSeries.performClick());
            check(main(() -> dialog().empty.getVisibility() == View.VISIBLE && String.valueOf(dialog().empty.getText()).contains("المرحلة الثانية")), "series tab explains phase 2");
            key(KeyEvent.KEYCODE_BACK);
            check(waitFor(() -> host.vodDialog == null, 10), "scenes: BACK closes the window");
            progress("VOD_SCENES_OK");

            Scenes.setLook(ctx, Scenes.LOOK_CLASSIC);
            progress("VOD_UI_OK");
            result.putString("VOD", "OK");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable t) {
            progress("VOD_FAILED " + t);
            android.util.Log.e("VodTest", "failed", t);
            shot("failure");
            result.putString("VOD", "FAILED " + t);
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    private static String allText(View v) {
        StringBuilder b = new StringBuilder();
        if (v instanceof TextView) b.append(((TextView) v).getText()).append('\n');
        if (v instanceof android.view.ViewGroup) for (int i = 0; i < ((android.view.ViewGroup) v).getChildCount(); i++) b.append(allText(((android.view.ViewGroup) v).getChildAt(i)));
        return b.toString();
    }
}
