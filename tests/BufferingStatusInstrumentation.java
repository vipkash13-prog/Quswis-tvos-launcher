package com.techgenius.tvoslauncher;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import java.io.File;
import java.io.FileOutputStream;

/**
 * Emulator test with a film served slower than its bitrate (6012.mkv from tests/fake_xtream_server.py), so the player
 * has to stop and wait for data: while waiting, nothing is written on the picture (no «متوقف مؤقتًا», no status band),
 * a small spinner appears only after more than a second of waiting; «متوقف مؤقتًا» shows only after the viewer
 * pauses and stays without blinking, even while moving through the film; live channels keep their old status line.
 */
public final class BufferingStatusInstrumentation extends Instrumentation {
    private static final String SERVER = "http://10.0.2.2:8765";
    private MainActivity host;
    private LiveTvDialog dialog;

    @Override public void onCreate(Bundle arguments) { super.onCreate(arguments); start(); }
    private void check(boolean value, String message) { if (!value) throw new AssertionError(message); }
    private void progress(String stage) { Bundle b = new Bundle(); b.putString("stream", stage + "\n"); sendStatus(1, b); }
    private void shot(String name) throws Exception {
        waitForIdleSync();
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

    /** One look at the screen, taken on the main thread. */
    private static final class Look { boolean waiting, spinner, band, paused, rendered, playing; String text; long at, spinnerDelay; int spinnerShows; }
    private Look look() {
        Look l = new Look();
        runOnMainSync(() -> { l.waiting = dialog.waitingForData(); l.spinner = dialog.spinner.getVisibility() == View.VISIBLE;
            l.band = dialog.status.getVisibility() == View.VISIBLE; l.text = dialog.status.getText().toString(); l.paused = dialog.engine.userPaused;
            l.rendered = dialog.engine.rendered; l.playing = dialog.engine.player.isPlaying(); l.at = SystemClock.uptimeMillis();
            l.spinnerDelay = dialog.lastSpinnerDelay; l.spinnerShows = dialog.spinnerShows; });
        return l;
    }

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

            LiveTvData.Channel slow = channel("xtream-ep:6012", "حلقة بطيئة التحميل", SERVER + "/movie/tester/secret/6012.mkv", "Xtream Episode");
            runOnMainSync(() -> { dialog.play(slow, 0); dialog.setFull(true); });

            // Watch until the film has played and then had to wait for data mid-way with the spinner showing.
            long end = SystemClock.uptimeMillis() + 120000, waitStart = -1;
            int waitsAfterPlay = 0, spinnerShows = 0, looks = 0;
            boolean wasWaiting = false, wasSpinner = false, played = false, shotTaken = false;
            while (SystemClock.uptimeMillis() < end && !(played && waitsAfterPlay >= 1 && spinnerShows >= 2)) {
                Look l = look(); looks++;
                check(!l.paused, "The film counts as paused by the viewer without any press");
                check(!l.band, "Text shown on the picture while the viewer did not pause: '" + l.text + "' (waiting=" + l.waiting + ")");
                if (l.waiting && !wasWaiting) { waitStart = l.at; if (played) waitsAfterPlay++; }
                if (l.spinner && !wasSpinner) {
                    // Measured by the app itself: from the moment the wait began to the moment the spinner was shown.
                    check(l.spinnerDelay >= 1000, "Spinner appeared after only " + l.spinnerDelay + " ms of waiting (app's own times)");
                    spinnerShows++;
                    if (played && !shotTaken) { shot("buffering-spinner.png"); shotTaken = true; }
                }
                if (l.playing && l.rendered) played = true;
                wasWaiting = l.waiting; wasSpinner = l.spinner;
                SystemClock.sleep(60);
            }
            check(played, "The slow film never started playing");
            check(waitsAfterPlay >= 1, "The film never had to wait for data after it started; the test film is not slow enough");
            check(spinnerShows >= 2, "The spinner did not show while waiting more than a second (" + spinnerShows + ")");
            check(shotTaken, "No screenshot of the spinner during playback");
            Look summary = look();
            check(summary.spinnerShows >= spinnerShows, "App counted fewer spinners than were seen");
            progress("BUFFERING_QUIET waits_after_play=" + waitsAfterPlay + " spinner_shows=" + spinnerShows + " last_delay_ms=" + summary.spinnerDelay + " looks=" + looks);

            // Spinner goes away as soon as the film plays again, with no text.
            long until = SystemClock.uptimeMillis() + 60000; boolean resumed = false;
            while (SystemClock.uptimeMillis() < until) {
                Look l = look();
                check(!l.band, "Text shown after waiting: '" + l.text + "'");
                if (l.playing) { SystemClock.sleep(250); Look after = look(); check(!after.spinner || after.waiting, "Spinner stayed while playing"); resumed = true; break; }
                SystemClock.sleep(60);
            }
            check(resumed, "The film did not play again after waiting");
            progress("BUFFERING_SPINNER_GONE_ON_PLAY");

            // The viewer pauses: «متوقف مؤقتًا» shows and stays steady, also while moving through the film.
            runOnMainSync(() -> dialog.play.performClick());
            SystemClock.sleep(400);
            long steadyEnd = SystemClock.uptimeMillis() + 4000; int steady = 0; boolean seeked = false;
            while (SystemClock.uptimeMillis() < steadyEnd) {
                Look l = look();
                check(l.paused, "Pause press not recorded");
                check(l.band && l.text.equals("متوقف مؤقتًا"), "Paused text not steady: band=" + l.band + " text='" + l.text + "'");
                check(!l.spinner, "Spinner shown while paused");
                steady++;
                if (!seeked && steady > 15) { runOnMainSync(() -> dialog.engine.seekBy(20000)); seeked = true; }
                SystemClock.sleep(50);
            }
            progress("BUFFERING_PAUSED_STEADY looks=" + steady);
            shot("buffering-paused.png");

            runOnMainSync(() -> dialog.play.performClick());
            SystemClock.sleep(300);
            Look after = look();
            check(!after.paused && !after.band, "After play the paused text did not go: band=" + after.band + " text='" + after.text + "'");
            progress("BUFFERING_RESUMED");

            // Live channels keep the old status line (connecting / errors are still written).
            LiveTvData.Channel live = channel("xtream:778", "قناة مباشرة", SERVER + "/live/tester/secret/778.ts", "Xtream Live");
            runOnMainSync(() -> dialog.play(live, 0));
            SystemClock.sleep(300);
            Look liveLook = look();
            check(liveLook.band && !liveLook.text.isEmpty() && !liveLook.spinner, "Live status line changed: band=" + liveLook.band + " text='" + liveLook.text + "'");
            progress("BUFFERING_LIVE_UNCHANGED " + liveLook.text.replace('\n', ' '));

            runOnMainSync(() -> dialog.dismiss());
            result.putString("stream", "BUFFERING_OK: no text while waiting, spinner after a second, paused text only on press and steady, live unchanged\n");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable error) {
            result.putString("stream", "BUFFERING_FAILED: " + error + "\n");
            finish(Activity.RESULT_CANCELED, result);
        }
    }
}
