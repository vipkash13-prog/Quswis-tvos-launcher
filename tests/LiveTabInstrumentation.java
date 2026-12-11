package com.techgenius.tvoslauncher;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.KeyEvent;
import java.io.File;
import java.io.FileOutputStream;

/**
 * Emulator test of the «البث المباشر» tab against tests/fake_xtream_server.py on the host (10.0.2.2:8765):
 * the tab name, categories in the subscription's order, adult categories and channels hidden, channels arriving
 * in parts, BACK returning to the categories, a list larger than 20 MB accepted, and a connection error staying on screen.
 */
public final class LiveTabInstrumentation extends Instrumentation {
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
    private String shown() { return dialog.empty.getVisibility() == android.view.View.VISIBLE ? dialog.empty.getText().toString() : ""; }
    private String emptyText() { String[] t = {""}; runOnMainSync(() -> t[0] = shown()); return t[0]; }
    private void shot(String name) throws Exception {
        SystemClock.sleep(700); waitForIdleSync();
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
            app.getSharedPreferences("live_tv_center", 0).edit().putInt("section", 6).commit();
            XtreamAccount.save(app, SERVER, "tester", "secret");
            Intent launch = new Intent(app, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            host = (MainActivity) startActivitySync(launch); waitForIdleSync();
            runOnMainSync(() -> { LiveTvDialog.open(host, host.getWindow().getDecorView()); dialog = host.liveTvDialog; });
            check(dialog != null && dialog.isShowing(), "Live TV center did not open");
            progress("LIVE_TAB_OPENED");

            String[] tab = {""};
            runOnMainSync(() -> tab[0] = dialog.tabs[6].getText().toString());
            check(tab[0].contains("البث المباشر") && !tab[0].contains("الكرتون"), "Tab 6 name is: " + tab[0]);
            check(dialog.section == 6, "The center did not open on the live tab");

            check(waitFor(() -> dialog.adapter.getCount() > 0 && XtreamLiveCatalog.isCategory(dialog.adapter.getItem(0)), 30000),
                    "Categories did not load: " + emptyText());
            String categories = names();
            check(categories.equals("القنوات السعودية | الرياضة | قسم كبير جدًا"), "Categories (order or adult filter) wrong: " + categories);
            progress("LIVE_TAB_CATEGORIES " + categories);
            shot("live-tab-categories.png");

            openCategory("القنوات السعودية");
            check(waitFor(() -> dialog.liveCategory != null && dialog.adapter.getCount() == 10 && dialog.snapshot.message.isEmpty() && !dialog.footer.getText().toString().contains("حتى الآن"), 30000),
                    "Saudi category should show 10 channels, got " + count() + ": " + names() + " / " + emptyText());
            String channels = names();
            check(!channels.contains("+18") && !channels.contains("Late show"), "An adult channel is visible: " + channels);
            check(channels.contains("Essex TV"), "A normal channel was hidden by mistake: " + channels);
            progress("LIVE_TAB_CHANNELS " + channels);
            shot("live-tab-channels.png");

            sendKeyDownUpSync(KeyEvent.KEYCODE_BACK); SystemClock.sleep(500); waitForIdleSync();
            check(dialog.isShowing(), "BACK closed the whole center instead of returning to the categories");
            check(dialog.liveCategory == null && names().equals(categories), "BACK did not return to the categories: " + names());
            progress("LIVE_TAB_BACK_TO_CATEGORIES");

            openCategory("قسم كبير جدًا");
            check(waitFor(() -> dialog.adapter.getCount() > 0 && dialog.adapter.getCount() < 30000, 60000), "The large category showed nothing in parts first: " + emptyText());
            progress("LIVE_TAB_LARGE_FIRST_PART " + count());
            check(waitFor(() -> dialog.adapter.getCount() == 30000 && dialog.snapshot.message.isEmpty(), 180000),
                    "Large category (over 20 MB) did not load completely: " + count() + " / " + emptyText());
            progress("LIVE_TAB_LARGE_COMPLETE 30000");
            shot("live-tab-large.png");
            sendKeyDownUpSync(KeyEvent.KEYCODE_BACK); SystemClock.sleep(500); waitForIdleSync();

            XtreamAccount.save(app, "http://10.0.2.2:8799", "tester", "secret");
            runOnMainSync(() -> { dialog.snapshots.remove(6); dialog.load(true); });
            check(waitFor(() -> !shown().isEmpty() && !shown().startsWith("جارٍ"), 40000), "No message after a failed connection");
            String error = emptyText();
            check(error.contains("تعذّر") && !error.contains("أضف بيانات"), "The connection error was replaced: " + error);
            progress("LIVE_TAB_ERROR_KEPT " + error);
            shot("live-tab-error.png");

            XtreamAccount.save(app, SERVER, "tester", "wrong");
            runOnMainSync(() -> { dialog.snapshots.remove(6); dialog.load(true); });
            check(waitFor(() -> !shown().isEmpty() && !shown().startsWith("جارٍ"), 40000), "No message after a rejected login");
            check(emptyText().contains("اسم المستخدم") && !emptyText().contains("أضف بيانات"), "Rejected login message: " + emptyText());
            progress("LIVE_TAB_LOGIN_ERROR_KEPT");

            XtreamAccount.clear(app);
            runOnMainSync(() -> dialog.dismiss());
            result.putString("stream", "LIVE_TAB_OK: name, categories, adult filter, parts, BACK, 20 MB+ list and kept errors passed\n");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable error) {
            result.putString("stream", "LIVE_TAB_FAILED: " + error + "\n");
            finish(Activity.RESULT_CANCELED, result);
        }
    }
}
