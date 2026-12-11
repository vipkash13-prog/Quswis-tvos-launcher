package com.techgenius.tvoslauncher;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import java.io.File;
import java.io.FileOutputStream;

/**
 * Emulator test of the «المسلسلات» tab against tests/fake_xtream_server.py (10.0.2.2:8765): the new tab beside
 * «الأفلام», series categories in order with adult ones hidden, series with covers and the adult one hidden,
 * series → seasons → episodes in order, an episode opening in the player with its episode link, BACK one level at
 * a time, and a series list larger than 20 MB arriving in parts.
 */
public final class SeriesTabInstrumentation extends Instrumentation {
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
    /** Main thread only. */
    private String namesNow() {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < dialog.adapter.getCount(); i++) out.append(i == 0 ? "" : " | ").append(dialog.adapter.getItem(i).name);
        return out.toString();
    }
    private String names() { String[] t = {""}; runOnMainSync(() -> t[0] = namesNow()); return t[0]; }
    private int count() { int[] n = {0}; runOnMainSync(() -> n[0] = dialog.adapter.getCount()); return n[0]; }
    /** Main thread only. */
    private String shown() { return dialog.empty.getVisibility() == View.VISIBLE ? dialog.empty.getText().toString() : ""; }
    private String emptyText() { String[] t = {""}; runOnMainSync(() -> t[0] = shown()); return t[0]; }
    /** Main thread only. */
    private int postersShown() {
        int shown = 0;
        for (int i = 0; i < dialog.channelList.getChildCount(); i++) {
            View row = dialog.channelList.getChildAt(i);
            if (row instanceof ViewGroup && ((ViewGroup) row).getChildAt(0) instanceof ImageView
                    && ((ImageView) ((ViewGroup) row).getChildAt(0)).getDrawable() != null) shown++;
        }
        return shown;
    }
    private void shot(String name) throws Exception {
        SystemClock.sleep(900); waitForIdleSync();
        Bitmap screenshot = getUiAutomation().takeScreenshot();
        check(screenshot != null, "No screenshot for " + name);
        File file = new File(getTargetContext().getExternalFilesDir(null), name);
        try (FileOutputStream output = new FileOutputStream(file)) { screenshot.compress(Bitmap.CompressFormat.PNG, 100, output); }
        screenshot.recycle();
    }
    private void click(String name) {
        int[] index = {-1};
        runOnMainSync(() -> { for (int i = 0; i < dialog.adapter.getCount(); i++) if (dialog.adapter.getItem(i).name.equals(name)) index[0] = i; });
        check(index[0] >= 0, "Row not listed: " + name + " in " + names());
        runOnMainSync(() -> {
            dialog.channelList.setSelection(index[0]);
            dialog.channelList.performItemClick(null, index[0], dialog.adapter.getItemId(index[0]));
        });
    }
    private void back() { sendKeyDownUpSync(KeyEvent.KEYCODE_BACK); SystemClock.sleep(500); waitForIdleSync(); check(dialog.isShowing(), "BACK closed the whole center"); }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            android.content.Context app = getTargetContext();
            app.getSharedPreferences("setup", 0).edit().putBoolean("setup_done", true).commit();
            Profiles.homePrefs(app).edit().putBoolean("asked_default_home", true).commit();
            app.getSharedPreferences("live_tv_center", 0).edit().putInt("section", 8).commit();
            XtreamAccount.save(app, SERVER, "tester", "secret");
            Intent launch = new Intent(app, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            host = (MainActivity) startActivitySync(launch); waitForIdleSync();
            runOnMainSync(() -> { LiveTvDialog.open(host, host.getWindow().getDecorView()); dialog = host.liveTvDialog; });
            check(dialog != null && dialog.isShowing(), "Live TV center did not open");
            progress("SERIES_TAB_OPENED");

            check(dialog.tabs.length == 9, "Expected 9 tabs, got " + dialog.tabs.length);
            String[] tab = {"", ""};
            int[] edges = {0, 0, 0};
            runOnMainSync(() -> { tab[0] = dialog.tabs[8].getText().toString(); tab[1] = dialog.tabs[7].getText().toString();
                edges[0] = dialog.tabs[8].getRight(); edges[1] = dialog.tabs[7].getLeft(); edges[2] = dialog.tabs[8].getHeight() - dialog.tabs[7].getHeight(); });
            check(tab[0].contains("المسلسلات") && tab[1].contains("الأفلام"), "Tabs 8/7 are: " + tab[0] + " / " + tab[1]);
            check(edges[0] <= edges[1] && edges[1] - edges[0] < 80, "«المسلسلات» is not right beside «الأفلام»: " + edges[0] + " / " + edges[1]);
            check(edges[2] == 0, "«المسلسلات» tab has a different height");
            check(dialog.section == 8, "The center did not open on the series tab");

            check(waitFor(() -> dialog.adapter.getCount() > 0 && XtreamLiveCatalog.isCategory(dialog.adapter.getItem(0)), 30000),
                    "Series categories did not load: " + emptyText());
            String categories = names();
            check(categories.equals("مسلسلات خليجية | مسلسلات تركية | مكتبة مسلسلات كبيرة"), "Series categories (order or adult filter) wrong: " + categories);
            progress("SERIES_TAB_CATEGORIES " + categories);
            shot("series-tab-categories.png");

            click("مسلسلات خليجية");
            check(waitFor(() -> dialog.adapter.getCount() == 4 && dialog.snapshot.message.isEmpty() && !dialog.footer.getText().toString().contains("حتى الآن"), 30000),
                    "Gulf series should show 4, got " + count() + ": " + names() + " / " + emptyText());
            String series = names();
            check(series.equals("طاش ما طاش | درب الزلق | العاصوف | خيوط المعازيب"), "Series list (adult filter or order) wrong: " + series);
            check(waitFor(() -> postersShown() >= 4, 20000), "Series covers not shown");
            progress("SERIES_TAB_SERIES_WITH_COVERS " + series);
            shot("series-tab-series.png");

            click("طاش ما طاش");
            check(waitFor(() -> dialog.adapter.getCount() == 2 && XtreamLiveCatalog.isSeason(dialog.adapter.getItem(0)), 30000),
                    "Seasons did not load: " + names() + " / " + emptyText());
            check(names().equals("الموسم 1 | الموسم 2"), "Seasons wrong or out of order: " + names());
            check(waitFor(() -> postersShown() >= 2, 20000), "Season covers not shown");
            progress("SERIES_TAB_SEASONS " + names());
            shot("series-tab-seasons.png");

            click("الموسم 1");
            check(waitFor(() -> dialog.adapter.getCount() == 3 && XtreamLiveCatalog.isEpisode(dialog.adapter.getItem(0)), 10000), "Episodes did not open: " + names());
            String episodes = names();
            check(episodes.equals("الحلقة 1 — البداية | الحلقة 2 | الحلقة 3 — الختام"), "Episodes wrong or out of order: " + episodes);
            check(waitFor(() -> postersShown() >= 3, 20000), "Episode pictures not shown");
            progress("SERIES_TAB_EPISODES " + episodes);
            shot("series-tab-episodes.png");

            LiveTvData.Channel[] first = {null};
            runOnMainSync(() -> first[0] = dialog.adapter.getItem(0));
            click("الحلقة 1 — البداية");
            check(waitFor(() -> dialog.playing == first[0] && dialog.engine.endpoint != null, 10000), "The episode did not open in the player");
            String[] url = {""};
            runOnMainSync(() -> url[0] = dialog.engine.endpoint.url);
            check(url[0].equals(SERVER + "/series/tester/secret/9001.mkv"), "Player opened the wrong link: " + url[0]);
            progress("SERIES_TAB_PLAYER_OPENED");
            SystemClock.sleep(2500);

            back();
            check(names().equals("الموسم 1 | الموسم 2"), "BACK from episodes did not return to the seasons: " + names());
            back();
            check(names().equals(series), "BACK from seasons did not return to the series: " + names());
            back();
            check(dialog.liveCategory == null && names().equals(categories), "BACK from series did not return to the categories: " + names());
            progress("SERIES_TAB_BACK_EACH_LEVEL");

            click("مكتبة مسلسلات كبيرة");
            check(waitFor(() -> dialog.adapter.getCount() > 0 && dialog.adapter.getCount() < 15000, 60000), "The large series list showed nothing in parts first: " + emptyText());
            progress("SERIES_TAB_LARGE_FIRST_PART " + count());
            check(waitFor(() -> dialog.adapter.getCount() == 15000 && dialog.snapshot.message.isEmpty(), 180000),
                    "Large series list (over 20 MB) did not load completely: " + count() + " / " + emptyText());
            progress("SERIES_TAB_LARGE_COMPLETE 15000");

            XtreamAccount.clear(app);
            runOnMainSync(() -> dialog.dismiss());
            result.putString("stream", "SERIES_TAB_OK: tab beside films, categories, adult filter, covers, seasons, episodes, player link, BACK per level and 20 MB+ list passed\n");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable error) {
            result.putString("stream", "SERIES_TAB_FAILED: " + error + "\n");
            finish(Activity.RESULT_CANCELED, result);
        }
    }
}
