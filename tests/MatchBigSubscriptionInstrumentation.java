package com.techgenius.tvoslauncher;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.Debug;
import android.os.SystemClock;
import org.json.JSONObject;
import java.io.File;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.*;

/**
 * A press on a match with a big subscription (tests/fake_xtream_server.py's «big» account: about 30,000 channels in
 * 211 sections, a big guide for every channel, a server slow to answer), pressed at once while the center is still
 * working the channels out (as on the device): the channel opens within eight seconds and the app stays up.
 * Al Qadsiah × Al Fateh opens Thmanyah 2, its guide's channel. With «bigslow» (guides that take 12 seconds) the press
 * still opens within eight seconds: Thmanyah's first channel, not sure. Run on an emulator with little memory.
 */
public final class MatchBigSubscriptionInstrumentation extends Instrumentation {
    private static final String SERVER = "http://10.0.2.2:8765";
    private MainActivity host;
    private MatchCenterDialog center;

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
            SystemClock.sleep(100);
        }
        return false;
    }
    private void shot(String name) throws Exception {
        SystemClock.sleep(700); waitForIdleSync();
        Bitmap screenshot = getUiAutomation().takeScreenshot();
        check(screenshot != null, "No screenshot for " + name);
        File file = new File(getTargetContext().getExternalFilesDir(null), name);
        try (FileOutputStream output = new FileOutputStream(file)) { screenshot.compress(Bitmap.CompressFormat.PNG, 100, output); }
        screenshot.recycle();
    }
    private static String iso(long at) { SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mmXXX", Locale.US); f.setTimeZone(TimeZone.getTimeZone("UTC")); return f.format(new Date(at)); }
    private static JSONObject match(String id, long at) throws Exception {
        JSONObject f = new JSONObject().put("id", id).put("date", iso(at)).put("leagueId", "ksa.1").put("state", "pre").put("statusCode", "STATUS_SCHEDULED")
            .put("completed", false).put("hasScore", false).put("clock", "").put("status", "قادمة");
        JSONObject teams = new JSONObject().put("home", new JSONObject().put("id", id + "h").put("name", "Al Qadsiah").put("logo", ""))
            .put("away", new JSONObject().put("id", id + "a").put("name", "Al Fateh").put("logo", ""));
        return new JSONObject().put("fixture", f).put("teams", teams).put("league", new JSONObject().put("name", "دوري روشن السعودي").put("logo", "")).put("goals", new JSONObject());
    }
    private String playingUrl() { String[] u = {""}; runOnMainSync(() -> u[0] = host.liveTvDialog == null || host.liveTvDialog.engine.endpoint == null ? "" : host.liveTvDialog.engine.endpoint.url); return u[0]; }
    private String memory() {
        ActivityManager am = (ActivityManager) getTargetContext().getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo(); am.getMemoryInfo(mi);
        Runtime rt = Runtime.getRuntime();
        return "device RAM " + (mi.totalMem >> 20) + " MB, app heap limit " + (rt.maxMemory() >> 20) + " MB (memoryClass " + am.getMemoryClass() +
            "), heap used " + ((rt.totalMemory() - rt.freeMemory()) >> 20) + " MB, native " + (Debug.getNativeHeapAllocatedSize() >> 20) + " MB";
    }

    /** Opens the center with Al Qadsiah × Al Fateh 20 minutes ahead and presses it at once; returns the app's own time to the player. */
    private long pressAtOnce(String user, String id, String sites) throws Exception {
        Context app = getTargetContext();
        XtreamAccount.save(app, SERVER, user, "secret");
        MatchChannels.resetForTest();
        MatchChannels.forgetChoicesForTest(app);
        MatchSites.testBase = sites;
        List<JSONObject> matches = new ArrayList<>();
        matches.add(match(id, System.currentTimeMillis() + 20 * 60_000L));
        runOnMainSync(() -> { MatchCenterDialog.open(host, host.getWindow().getDecorView()); center = host.matchCenterDialog; });
        check(center != null && center.isShowing(), "Match center did not open");
        runOnMainSync(() -> { center.showMatchesForTest(matches); center.selectTabForTest(MatchCenterData.LEAGUE_TAB); });
        check(waitFor(() -> center.rowTextForTest(0).contains("القادسية"), 5000), "No card for Al Qadsiah");
        // pressed at once: the center is still reading the subscription in the background
        long t0 = SystemClock.uptimeMillis();
        runOnMainSync(() -> center.rowViewForTest(0).performClick());
        boolean opened = waitFor(() -> host.liveTvDialog != null && host.liveTvDialog.engine.endpoint != null || MatchChannels.pickerForTest != null && MatchChannels.pickerForTest.isShowing(), 12000);
        long seen = SystemClock.uptimeMillis() - t0;
        progress("MATCH_BIG_PRESS " + user + ": app " + MatchChannels.lastPressMillis + " ms, seen " + seen + " ms, " + MatchChannels.lastPressNote + " → " + playingUrl());
        check(opened, "No channel opened within 12 s (" + user + "): " + MatchChannels.lastPressNote);
        check(MatchChannels.lastPressMillis >= 0 && MatchChannels.lastPressMillis <= 8000, "The press took " + MatchChannels.lastPressMillis + " ms (" + user + ")");
        check(seen <= 8500, "The player or the picker appeared after " + seen + " ms (" + user + ")");
        progress("MATCH_BIG_LOG " + user + ": " + MatchChannels.trace(matches.get(0)));
        return MatchChannels.lastPressMillis;
    }

    private void closeAll() {
        runOnMainSync(() -> { if (host.liveTvDialog != null) host.liveTvDialog.dismiss(); });
        waitFor(() -> host.liveTvDialog == null, 5000);
        runOnMainSync(() -> { if (center != null && center.isShowing()) center.dismiss(); });
        waitFor(() -> center == null || !center.isShowing(), 5000);
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            Context app = getTargetContext();
            app.getSharedPreferences("setup", 0).edit().putBoolean("setup_done", true).commit();
            Profiles.homePrefs(app).edit().putBoolean("asked_default_home", true).commit();
            Set<String> leagues = new HashSet<>(); for (String[] l : MatchCenterData.LEAGUES) leagues.add(l[0]);
            app.getSharedPreferences("match_center", 0).edit().putStringSet("selected", leagues).commit();
            app.getSharedPreferences("match_carriers", 0).edit().clear().commit();
            progress("MATCH_BIG_MEMORY " + memory());

            Intent launch = new Intent(app, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            host = (MainActivity) startActivitySync(launch); waitForIdleSync();

            // 1) the guides answer: Thmanyah 2, sure
            long ms = pressAtOnce("big", "q1", SERVER);
            check(playingUrl().contains("/big/secret/900002."), "Al Qadsiah × Al Fateh should open Thmanyah 2: " + playingUrl() + " — " + MatchChannels.lastPressNote);
            check(MatchChannels.lastPressNote.endsWith(" sure"), "Thmanyah 2 should be sure: " + MatchChannels.lastPressNote);
            shot("match-big-player.png");
            closeAll();
            // the card writes it too, once the background work is done
            List<JSONObject> again = new ArrayList<>(); again.add(match("q1", System.currentTimeMillis() + 20 * 60_000L));
            runOnMainSync(() -> { MatchCenterDialog.open(host, host.getWindow().getDecorView()); center = host.matchCenterDialog; });
            runOnMainSync(() -> { center.showMatchesForTest(again); center.selectTabForTest(MatchCenterData.LEAGUE_TAB); });
            check(waitFor(() -> center.rowTextForTest(0).contains("ثمانية ٢"), 90000), "Card: " + center.rowTextForTest(0));
            progress("MATCH_BIG_CARD " + center.rowTextForTest(0));
            shot("match-big-card.png");
            closeAll();
            progress("MATCH_BIG_THMANYAH_2 in " + ms + " ms; " + memory());

            // 2) the guides take 12 seconds (an empty, slow guide, as on the device), Yallakora says Thmanyah 2: opened at once, sure
            long slow = pressAtOnce("bigslow", "q2", SERVER);
            check(playingUrl().contains("/bigslow/secret/900002."), "Yallakora's Thmanyah 2 without a guide: " + playingUrl() + " — " + MatchChannels.lastPressNote);
            check(MatchChannels.lastPressNote.endsWith(" sure"), "From the site: sure: " + MatchChannels.lastPressNote);
            check(MatchChannels.trace(match("q2", 0)).contains("يلا كورة: «ثمانية 2» → ✓ اختيرت"), "Log: " + MatchChannels.trace(match("q2", 0)));
            closeAll();
            progress("MATCH_BIG_SITE_NO_GUIDE in " + slow + " ms; " + memory());

            // 3) no site and no guide: the list to pick from, within eight seconds
            long none = pressAtOnce("bigslow", "q3", SERVER + "/empty");
            check(MatchChannels.pickerForTest != null && MatchChannels.pickerLabelsForTest.length == 4, "Picker: " + MatchChannels.lastPressNote);
            progress("MATCH_BIG_PICKER " + Arrays.toString(MatchChannels.pickerLabelsForTest));
            runOnMainSync(() -> MatchChannels.chooseForTest(1));
            check(waitFor(() -> host.liveTvDialog != null && host.liveTvDialog.engine.endpoint != null, 10000), "The picked channel did not open");
            check(playingUrl().contains("/bigslow/secret/900002."), "Picked Thmanyah 2: " + playingUrl());
            closeAll();
            progress("MATCH_BIG_SLOW_GUIDE in " + none + " ms; " + memory());

            XtreamAccount.clear(app);
            MatchSites.testBase = null;
            result.putString("stream", "MATCH_BIG_OK: 30,000 channels, within 8 s (" + ms + " ms with the guide, " + slow + " ms from the site without a guide, " + none + " ms to the picker), no crash; " + memory() + "\n");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable error) {
            result.putString("stream", "MATCH_BIG_FAILED: " + error + "\n");
            finish(Activity.RESULT_CANCELED, result);
        }
    }
}
