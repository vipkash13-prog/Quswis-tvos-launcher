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
 * Emulator test of the «الأفلام» tab against tests/fake_xtream_server.py (10.0.2.2:8765): the tab name, film
 * categories in the subscription's order, adult categories and films hidden, posters shown, films arriving in parts,
 * BACK to the categories, a list larger than 20 MB, and a film opening in the player with its film link.
 */
public final class MoviesTabInstrumentation extends Instrumentation {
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
    private String names() {
        StringBuilder out = new StringBuilder();
        runOnMainSync(() -> { for (int i = 0; i < dialog.adapter.getCount(); i++) out.append(i == 0 ? "" : " | ").append(dialog.adapter.getItem(i).name); });
        return out.toString();
    }
    private int count() { int[] n = {0}; runOnMainSync(() -> n[0] = dialog.adapter.getCount()); return n[0]; }
    /** Main thread only. */
    private String shown() { return dialog.empty.getVisibility() == View.VISIBLE ? dialog.empty.getText().toString() : ""; }
    private String emptyText() { String[] t = {""}; runOnMainSync(() -> t[0] = shown()); return t[0]; }
    /** Main thread only: how many visible rows already show their poster. */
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
    private void openCategory(String name) {
        int[] index = {-1};
        runOnMainSync(() -> { for (int i = 0; i < dialog.adapter.getCount(); i++) if (dialog.adapter.getItem(i).name.equals(name)) index[0] = i; });
        check(index[0] >= 0, "Category not listed: " + name + " in " + names());
        runOnMainSync(() -> dialog.openLiveCategory(dialog.adapter.getItem(index[0]), index[0]));
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            android.content.Context app = getTargetContext();
            app.getSharedPreferences("setup", 0).edit().putBoolean("setup_done", true).commit();
            Profiles.homePrefs(app).edit().putBoolean("asked_default_home", true).commit();
            app.getSharedPreferences("live_tv_center", 0).edit().putInt("section", 7).commit();
            XtreamAccount.save(app, SERVER, "tester", "secret");
            Intent launch = new Intent(app, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            host = (MainActivity) startActivitySync(launch); waitForIdleSync();
            runOnMainSync(() -> { LiveTvDialog.open(host, host.getWindow().getDecorView()); dialog = host.liveTvDialog; });
            check(dialog != null && dialog.isShowing(), "Live TV center did not open");
            progress("MOVIES_TAB_OPENED");

            String[] tab = {""};
            runOnMainSync(() -> tab[0] = dialog.tabs[7].getText().toString());
            check(tab[0].contains("الأفلام") && !tab[0].contains("الآسيوية") && !tab[0].contains("المسلسلات"), "Tab 7 name is: " + tab[0]);
            check(dialog.section == 7, "The center did not open on the films tab");

            check(waitFor(() -> dialog.adapter.getCount() > 0 && XtreamLiveCatalog.isCategory(dialog.adapter.getItem(0)), 30000),
                    "Film categories did not load: " + emptyText());
            String categories = names();
            check(categories.equals("أفلام عربية | أفلام أجنبية | مكتبة أفلام كبيرة"), "Film categories (order or adult filter) wrong: " + categories);
            progress("MOVIES_TAB_CATEGORIES " + categories);
            shot("movies-tab-categories.png");

            openCategory("أفلام عربية");
            check(waitFor(() -> dialog.liveCategory != null && dialog.adapter.getCount() == 6 && dialog.snapshot.message.isEmpty() && !dialog.footer.getText().toString().contains("حتى الآن"), 30000),
                    "Arabic films should show 6, got " + count() + ": " + names() + " / " + emptyText());
            String films = names();
            check(!films.contains("XXX") && !films.contains("Private film"), "An adult film is visible: " + films);
            check(XtreamLiveCatalog.isMovie(dialog.adapter.getItem(0)), "Rows are not films");
            check(waitFor(() -> postersShown() >= 6, 20000), "Posters not shown on the film rows");
            progress("MOVIES_TAB_FILMS_WITH_POSTERS " + films);
            shot("movies-tab-films.png");

            LiveTvData.Channel[] first = {null};
            runOnMainSync(() -> { first[0] = dialog.adapter.getItem(0); dialog.channelList.setSelection(0); dialog.channelList.requestFocus(); });
            runOnMainSync(() -> dialog.channelList.performItemClick(dialog.channelList.getChildAt(0), 0, dialog.adapter.getItemId(0)));
            check(waitFor(() -> dialog.playing == first[0] && dialog.engine.endpoint != null, 10000), "The film did not open in the player");
            String[] url = {""};
            runOnMainSync(() -> url[0] = dialog.engine.endpoint.url);
            check(url[0].equals(SERVER + "/movie/tester/secret/5000.mp4"), "Player opened the wrong link: " + url[0]);
            progress("MOVIES_TAB_PLAYER_OPENED");
            SystemClock.sleep(2500);

            sendKeyDownUpSync(KeyEvent.KEYCODE_BACK); SystemClock.sleep(500); waitForIdleSync();
            check(dialog.isShowing(), "BACK closed the whole center instead of returning to the film categories");
            check(dialog.liveCategory == null && names().equals(categories), "BACK did not return to the film categories: " + names());
            progress("MOVIES_TAB_BACK_TO_CATEGORIES");

            openCategory("مكتبة أفلام كبيرة");
            check(waitFor(() -> dialog.adapter.getCount() > 0 && dialog.adapter.getCount() < 20000, 60000), "The large film list showed nothing in parts first: " + emptyText());
            progress("MOVIES_TAB_LARGE_FIRST_PART " + count());
            check(waitFor(() -> dialog.adapter.getCount() == 20000 && dialog.snapshot.message.isEmpty(), 180000),
                    "Large film list (over 20 MB) did not load completely: " + count() + " / " + emptyText());
            progress("MOVIES_TAB_LARGE_COMPLETE 20000");
            shot("movies-tab-large.png");

            XtreamAccount.clear(app);
            runOnMainSync(() -> dialog.dismiss());
            result.putString("stream", "MOVIES_TAB_OK: name, categories, adult filter, posters, parts, player link, BACK and 20 MB+ list passed\n");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable error) {
            result.putString("stream", "MOVIES_TAB_FAILED: " + error + "\n");
            finish(Activity.RESULT_CANCELED, result);
        }
    }
}
