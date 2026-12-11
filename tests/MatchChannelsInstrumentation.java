package com.techgenius.tvoslauncher;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.KeyEvent;
import org.json.JSONObject;
import java.io.File;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.*;

/**
 * The match center's channels on the emulator: first every rule (MatchCarriersRules: the table, the six broadcasters'
 * spellings, guides, sections, one check per broadcaster, dead and silent streams, films and platforms, one channel per
 * time), then the real screens against tests/fake_xtream_server.py's «sport» account: the cards write each match's
 * channel, a press opens it in full screen, Up and Down go through the broadcaster's channels, a dead copy is skipped.
 */
public final class MatchChannelsInstrumentation extends Instrumentation {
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
            SystemClock.sleep(250);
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
    private static JSONObject match(String id, String league, String leagueName, long at, String state, String home, String away) throws Exception {
        JSONObject f = new JSONObject().put("id", id).put("date", iso(at)).put("leagueId", league).put("state", state).put("statusCode", "in".equals(state) ? "STATUS_IN_PROGRESS" : "STATUS_SCHEDULED")
            .put("completed", false).put("hasScore", "in".equals(state)).put("clock", "in".equals(state) ? "10'" : "").put("status", "in".equals(state) ? "مباشر" : "قادمة");
        JSONObject teams = new JSONObject().put("home", new JSONObject().put("id", id + "h").put("name", home).put("logo", "")).put("away", new JSONObject().put("id", id + "a").put("name", away).put("logo", ""));
        JSONObject goals = new JSONObject(); if ("in".equals(state)) { goals.put("home", 0); goals.put("away", 0); }
        return new JSONObject().put("fixture", f).put("teams", teams).put("league", new JSONObject().put("name", leagueName).put("logo", "")).put("goals", goals);
    }
    private String row(int i) { String[] t = {""}; runOnMainSync(() -> t[0] = center.rowTextForTest(i)); return t[0]; }
    private String playingUrl() { String[] u = {""}; runOnMainSync(() -> u[0] = host.liveTvDialog == null || host.liveTvDialog.engine.endpoint == null ? "" : host.liveTvDialog.engine.endpoint.url); return u[0]; }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            // 1) the rules, one by one
            for (String passed : MatchCarriersRules.runAll()) progress("MATCH_RULE_OK " + passed);

            // 2) the real screens
            android.content.Context app = getTargetContext();
            app.getSharedPreferences("setup", 0).edit().putBoolean("setup_done", true).commit();
            Profiles.homePrefs(app).edit().putBoolean("asked_default_home", true).commit();
            Set<String> leagues = new HashSet<>(); for (String[] l : MatchCenterData.LEAGUES) leagues.add(l[0]);
            app.getSharedPreferences("match_center", 0).edit().putStringSet("selected", leagues).commit();
            app.getSharedPreferences("match_carriers", 0).edit().clear().commit();
            XtreamAccount.save(app, SERVER, "sport", "secret");
            MatchSites.testBase = SERVER;          // the three sites' stand-ins (tests/fake_xtream_server.py)
            MatchChannels.rememberAfter = 1500;    // (a minute on the device)
            MatchChannels.resetForTest();
            MatchChannels.forgetChoicesForTest(app);
            long now = System.currentTimeMillis();
            List<JSONObject> matches = new ArrayList<>();
            matches.add(match("t1", "ksa.1", "دوري روشن السعودي", now + 20 * 60_000L, "pre", "Al Hilal", "Al Nassr"));
            matches.add(match("t2", "ita.1", "الدوري الإيطالي", now - 10 * 60_000L, "in", "Juventus", "Roma"));
            matches.add(match("t3", "eng.1", "الدوري الإنجليزي الممتاز", now + 180 * 60_000L, "pre", "Arsenal", "Chelsea"));

            Intent launch = new Intent(app, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            host = (MainActivity) startActivitySync(launch); waitForIdleSync();
            runOnMainSync(() -> { MatchCenterDialog.open(host, host.getWindow().getDecorView()); center = host.matchCenterDialog; });
            check(center != null && center.isShowing(), "Match center did not open");
            runOnMainSync(() -> center.showMatchesForTest(matches));
            // (the leagues tab lists every coming match, not only today's: the test may run near midnight in Riyadh)
            runOnMainSync(() -> center.selectTabForTest(MatchCenterData.LEAGUE_TAB));

            // upcoming: Thmanyah 2 (its guide names the match; Thmanyah 1 shows another match; its HD copy refuses, the SD copy answers)
            check(waitFor(() -> center.rowTextForTest(0).contains("ثمانية ٢"), 90000), "Al Hilal card: " + row(0));
            String hilal = row(0);
            check(hilal.contains("تبدأ الساعة") && hilal.contains("على ثمانية ٢"), "Upcoming card wording: " + hilal);
            String hilalTrace = MatchChannels.trace(matches.get(0));
            check(hilalTrace.contains("الناقل: ثمانية") && hilalTrace.contains("يعرض غيرها") && hilalTrace.contains("✓ يعرضها") && hilalTrace.contains("لا تعمل"), "Al Hilal log: " + hilalTrace);
            boolean[] cut = {true};
            runOnMainSync(() -> cut[0] = center.stateCutForTest(0));
            check(!cut[0], "The card's channel line is cut: " + hilal);
            // the log writes what each channel's guide says at the match
            check(hilalTrace.contains("✓ يعرضها: «Roshn League: Al Hilal vs Al Nassr»") && hilalTrace.contains("يعرض غيرها: «Al Ahli vs Al Fateh»"), "The guides' words in the log: " + hilalTrace);
            // Yallakora says Thmanyah 1, whose guide shows another match: refused, the guide's channel stays
            check(hilalTrace.contains("يلا كورة: «ثمانية 1» → مرفوضة: دليلها يعرض «Al Ahli vs Al Fateh»") && hilalTrace.contains("كووورة: ") && hilalTrace.contains("فوت موب: "), "The sites in the log: " + hilalTrace);
            progress("MATCH_CARD_THMANYAH " + hilal + " || " + hilalTrace);
            shot("match-card-upcoming.png");

            // beIN: Arabic copies only; the Turkish copy and the French section are refused, and the log says so
            check(waitFor(() -> MatchChannels.options(matches.get(2)) != null, 60000), "No channel worked out for Arsenal");
            MatchCarriers.Options ao = MatchChannels.options(matches.get(2));
            String arsenalTrace = MatchChannels.trace(matches.get(2));
            check("121".equals(ao.copies.get(0).id) && !MatchCarriersRules.ids(ao.copies).contains("152"), "Arsenal copies: " + ao.copies);
            check(arsenalTrace.contains("TR: beIN SPORTS 1 [قسم: AR| beIN SPORTS] — مرفوضة: تركية") && arsenalTrace.contains("[قسم: AR| beIN SPORTS]") && arsenalTrace.contains("FR| beIN SPORTS — مرفوض: فرنسية"), "Arsenal log: " + arsenalTrace);
            progress("MATCH_ARABIC_ONLY " + arsenalTrace);

            // a long press on OK over the card opens its details and its log; a short one still opens the channel (below)
            runOnMainSync(() -> center.rowViewForTest(0).requestFocus());
            waitForIdleSync();
            long down = SystemClock.uptimeMillis();
            sendKeySync(new KeyEvent(down, down, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER, 0));
            for (int r = 1; r <= 8; r++) { SystemClock.sleep(100); sendKeySync(new KeyEvent(down, SystemClock.uptimeMillis(), KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER, r)); }
            sendKeySync(new KeyEvent(down, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER, 0));
            waitForIdleSync();
            check(waitFor(() -> center.detailsTextForTest().contains("سجل الفحص"), 5000), "Long OK did not open the details");
            String details = center.detailsTextForTest();
            check(details.contains("الدليل") && host.liveTvDialog == null, "Details: " + details);
            progress("MATCH_LONG_OK_DETAILS");
            shot("match-details.png");
            runOnMainSync(() -> center.closeDetailsForTest());

            // live: FotMob names STARZPLAY SPORTS 2, whose guide is empty: opened, sure (STC's channels show rugby and another match)
            runOnMainSync(() -> center.selectTabForTest(MatchCenterData.LIVE));
            check(waitFor(() -> center.rowTextForTest(0).contains("Juventus") || center.rowTextForTest(0).contains("يوفنتوس"), 10000), "Live tab: " + row(0));
            check(waitFor(() -> center.rowTextForTest(0).contains("ستارز بلاي ٢"), 30000), "Juventus card: " + row(0));
            String juve = row(0), juveTrace = MatchChannels.trace(matches.get(1));
            check(juveTrace.contains("فوت موب: «STARZPLAY SPORTS 2» → ✓ اختيرت") && juveTrace.contains("(من فوت موب)") && juveTrace.contains("رياضة أخرى"), "Juventus log: " + juveTrace);
            MatchCarriers.Options jo = MatchChannels.options(matches.get(1));
            check(jo != null && "132".equals(jo.copies.get(0).id) && jo.sure, "Juventus chose " + (jo == null ? "nothing" : jo.copies));
            runOnMainSync(() -> cut[0] = center.stateCutForTest(0));
            check(!cut[0], "The live card's channel line is cut: " + juve);
            progress("MATCH_SITE_FOTMOB " + juve + " || " + juveTrace);
            shot("match-card-live.png");

            // a press opens the site's channel at once in full screen; Up and Down go through STARZPLAY's channels
            runOnMainSync(() -> center.rowViewForTest(0).performClick());
            check(waitFor(() -> host.liveTvDialog != null && host.liveTvDialog.full && host.liveTvDialog.engine.endpoint != null, 15000), "The player did not open in full screen");
            check(playingUrl().contains("/sport/secret/132."), "Opened " + playingUrl());
            progress("MATCH_OPENED " + playingUrl());
            shot("match-player.png");
            sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_UP); SystemClock.sleep(500); waitForIdleSync();
            check(playingUrl().contains("/sport/secret/131."), "Up should open STARZPLAY SPORTS 1: " + playingUrl());
            // staying on it (a minute on the device) keeps it for this match
            check(waitFor(() -> "starzplay1".equals(MatchChannels.savedChoice(app, "ita.1:t2")), 8000), "Not kept: " + MatchChannels.savedChoice(app, "ita.1:t2"));
            sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN); SystemClock.sleep(500); waitForIdleSync();
            check(playingUrl().contains("/sport/secret/132."), "Down should return to STARZPLAY SPORTS 2: " + playingUrl());
            runOnMainSync(() -> host.liveTvDialog.dismiss());
            waitFor(() -> host.liveTvDialog == null, 5000);
            // (Down then closed at once: not kept) the kept one opens at once next time
            check("starzplay1".equals(MatchChannels.savedChoice(app, "ita.1:t2")), "The quick Down replaced the kept channel");
            runOnMainSync(() -> center.rowViewForTest(0).performClick());
            check(waitFor(() -> host.liveTvDialog != null && host.liveTvDialog.engine.endpoint != null, 15000), "The player did not open again");
            check(playingUrl().contains("/sport/secret/131."), "The kept channel should open: " + playingUrl());
            progress("MATCH_KEPT_BY_ARROWS " + playingUrl());
            runOnMainSync(() -> host.liveTvDialog.dismiss());
            waitFor(() -> host.liveTvDialog == null, 5000);

            // no number from any site or guide (Kooora names beIN without its number): a list to pick from, the pick kept
            runOnMainSync(() -> center.selectTabForTest(MatchCenterData.LEAGUE_TAB));
            int[] ars = {-1};
            check(waitFor(() -> { for (int i = 0; i < 5; i++) if (center.rowTextForTest(i).contains("أرسنال")) { ars[0] = i; return true; } return false; }, 10000), "No Arsenal card");
            String arsTrace0 = MatchChannels.trace(matches.get(2));
            check(arsTrace0.contains("كووورة: «beIN SPORTS» → الناقل بلا رقم القناة"), "Arsenal log: " + arsTrace0);
            runOnMainSync(() -> center.rowViewForTest(ars[0]).performClick());
            check(waitFor(() -> MatchChannels.pickerForTest != null && MatchChannels.pickerForTest.isShowing(), 9000), "No picker for Arsenal: " + MatchChannels.lastPressNote);
            String[] labels = MatchChannels.pickerLabelsForTest;
            check(labels != null && labels.length == 2 && labels[0].contains("بي إن سبورت ١") && labels[1].contains("بي إن سبورت ٢") && host.liveTvDialog == null, "Picker: " + Arrays.toString(labels));
            progress("MATCH_PICKER " + Arrays.toString(labels));
            shot("match-picker.png");
            runOnMainSync(() -> MatchChannels.chooseForTest(1));
            check(waitFor(() -> host.liveTvDialog != null && host.liveTvDialog.engine.endpoint != null, 15000), "The picked channel did not open");
            check(playingUrl().contains("/sport/secret/122."), "Picked beIN 2: " + playingUrl());
            check("bein2".equals(MatchChannels.savedChoice(app, "eng.1:t3")), "The pick was not kept");
            runOnMainSync(() -> host.liveTvDialog.dismiss());
            waitFor(() -> host.liveTvDialog == null, 5000);
            runOnMainSync(() -> center.rowViewForTest(ars[0]).performClick());
            check(waitFor(() -> host.liveTvDialog != null && host.liveTvDialog.engine.endpoint != null, 15000), "The kept pick did not open");
            check(playingUrl().contains("/sport/secret/122.") && MatchChannels.pickerForTest == null, "The kept pick should open at once: " + playingUrl());
            runOnMainSync(() -> center.showMatchesForTest(matches));
            check(waitFor(() -> center.rowTextForTest(ars[0]).contains("بي إن سبورت ٢"), 5000), "The card should write the kept pick: " + center.rowTextForTest(ars[0]));
            progress("MATCH_PICK_KEPT " + playingUrl());
            runOnMainSync(() -> host.liveTvDialog.dismiss());
            waitFor(() -> host.liveTvDialog == null, 5000);

            // the upcoming match opens its channel's working copy (the HD copy refused)
            runOnMainSync(() -> center.selectTabForTest(MatchCenterData.LEAGUE_TAB));
            check(waitFor(() -> center.rowTextForTest(0).contains("ثمانية ٢"), 10000), "Upcoming tab again: " + row(0));
            runOnMainSync(() -> center.rowViewForTest(0).requestFocus());
            waitForIdleSync();
            sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER);   // a short OK opens the channel
            check(waitFor(() -> host.liveTvDialog != null && host.liveTvDialog.engine.endpoint != null, 15000), "The player did not open for Al Hilal");
            check(playingUrl().contains("/sport/secret/103."), "Al Hilal should open the copy that answers: " + playingUrl());
            progress("MATCH_DEAD_COPY_SKIPPED " + playingUrl());
            // «سجل المباريات» in the live center's settings
            runOnMainSync(() -> { host.liveTvDialog.setFull(false); host.liveTvDialog.showMatchLog(); });
            waitForIdleSync();
            String[] log = {""};
            runOnMainSync(() -> log[0] = host.liveTvDialog.matchLogText == null ? "" : host.liveTvDialog.matchLogText.getText().toString());
            check(log[0].contains("الهلال × النصر") && log[0].contains("يوفنتوس") && log[0].contains("الدليل") && log[0].contains("مرفوضة: تركية"), "Match log: " + log[0]);
            progress("MATCH_LOG_IN_SETTINGS");
            shot("match-log.png");
            runOnMainSync(() -> host.liveTvDialog.dismiss());

            // the table changed in Settings applies to the cards
            MatchChannels.setRow(app, "italy", Arrays.asList("starzplay"));
            check(MatchCarriers.forCompetition("الدوري الإيطالي ita.1").equals(Arrays.asList("starzplay")), "Settings change not applied");
            MatchChannels.setRow(app, "italy", null);
            check(MatchCarriers.forCompetition("الدوري الإيطالي ita.1").equals(Arrays.asList("stctv", "starzplay")), "Settings reset not applied");
            progress("MATCH_TABLE_SETTINGS");

            runOnMainSync(() -> center.dismiss());
            XtreamAccount.clear(app);
            MatchSites.testBase = null;
            result.putString("stream", "MATCH_CHANNELS_OK: rules (six broadcasters), sites first (a guide showing another match refuses), picker, choices kept, cards, press opens in full screen, Up/Down, dead copy skipped, Arabic copies only, long OK details, match log, table settings\n");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable error) {
            result.putString("stream", "MATCH_CHANNELS_FAILED: " + error + "\n");
            finish(Activity.RESULT_CANCELED, result);
        }
    }
}
