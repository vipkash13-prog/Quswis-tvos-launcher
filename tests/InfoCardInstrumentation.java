package com.techgenius.tvoslauncher;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.widget.ImageView;
import java.io.File;
import java.io.FileOutputStream;

/**
 * Emulator test of the info card in «الأفلام» and «المسلسلات» against tests/fake_xtream_server.py: stopping on a
 * row shows its poster (whole, not cropped), name, year, rating, duration, genre and story from the subscription,
 * missing details are left out, details are fetched once per row and only after half a second, a playing film keeps
 * playing while browsing, adult titles found in the details are removed, and a series shows its season count.
 */
public final class InfoCardInstrumentation extends Instrumentation {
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
            SystemClock.sleep(200);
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
    /** Main thread only. */
    private String cardNow() {
        return (dialog.infoCard.getVisibility() == View.VISIBLE ? "shown" : "hidden") + " | " + dialog.infoTitle.getText()
                + " | meta=" + (dialog.infoMeta.getVisibility() == View.VISIBLE ? dialog.infoMeta.getText() : "-")
                + " | seasons=" + (dialog.infoSeasons.getVisibility() == View.VISIBLE ? dialog.infoSeasons.getText() : "-")
                + " | plot=" + (dialog.infoPlot.getVisibility() == View.VISIBLE ? dialog.infoPlot.getText() : "-");
    }
    private String card() { String[] t = {""}; runOnMainSync(() -> t[0] = cardNow()); return t[0]; }
    private void shot(String name) throws Exception {
        SystemClock.sleep(700); waitForIdleSync();
        Bitmap screenshot = getUiAutomation().takeScreenshot();
        check(screenshot != null, "No screenshot for " + name);
        File file = new File(getTargetContext().getExternalFilesDir(null), name);
        try (FileOutputStream output = new FileOutputStream(file)) { screenshot.compress(Bitmap.CompressFormat.PNG, 100, output); }
        screenshot.recycle();
    }
    private int indexOf(String name) {
        int[] index = {-1};
        runOnMainSync(() -> { for (int i = 0; i < dialog.adapter.getCount(); i++) if (dialog.adapter.getItem(i).name.equals(name)) index[0] = i; });
        check(index[0] >= 0, "Row not listed: " + name + " in " + names());
        return index[0];
    }
    private void stopOn(String name) { int i = indexOf(name); runOnMainSync(() -> { dialog.channelList.requestFocus(); dialog.channelList.setSelection(i); }); waitForIdleSync(); }
    private void press(String name) {
        int i = indexOf(name);
        runOnMainSync(() -> dialog.channelList.setSelection(i)); waitForIdleSync(); SystemClock.sleep(150); waitForIdleSync();
        runOnMainSync(() -> dialog.channelList.performItemClick(null, i, dialog.adapter.getItemId(i))); waitForIdleSync();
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

            check(waitFor(() -> dialog.adapter.getCount() > 0 && XtreamLiveCatalog.isCategory(dialog.adapter.getItem(0)), 30000), "Film categories did not load");
            check(card().startsWith("hidden"), "The card shows on a category row: " + card());
            press("أفلام عربية");
            check(waitFor(() -> dialog.adapter.getCount() == 6 && dialog.snapshot.message.isEmpty() && !dialog.footer.getText().toString().contains("حتى الآن"), 30000), "Films did not load: " + names());

            // A film with every detail.
            stopOn("الرسالة");
            check(waitFor(() -> dialog.infoMeta.getVisibility() == View.VISIBLE, 8000), "Film details did not appear: " + card());
            String full = card();
            check(full.contains("shown | الرسالة") && full.contains("1976") && full.contains("★ 8.2") && full.contains("2 س 57 د") && full.contains("دراما، تاريخ")
                    && full.contains("قصة بداية الدعوة"), "Film card content: " + full);
            check(waitFor(() -> dialog.infoPoster.getDrawable() != null, 10000), "Film poster not shown");
            check(dialog.infoPoster.getScaleType() == ImageView.ScaleType.FIT_CENTER, "Poster may be cropped: " + dialog.infoPoster.getScaleType());
            boolean[] whole = {false};
            runOnMainSync(() -> { android.graphics.drawable.Drawable d = dialog.infoPoster.getDrawable(); android.graphics.RectF r = new android.graphics.RectF(0, 0, d.getIntrinsicWidth(), d.getIntrinsicHeight());
                dialog.infoPoster.getImageMatrix().mapRect(r); whole[0] = r.left >= -1 && r.top >= -1 && r.right <= dialog.infoPoster.getWidth() + 1 && r.bottom <= dialog.infoPoster.getHeight() + 1 && r.height() > dialog.infoPoster.getHeight() * 0.9f; });
            check(whole[0], "Poster is not whole and large in its box");
            progress("INFO_CARD_FILM_FULL " + full);
            shot("info-card-film.png");

            // A film with only a name and a year: nothing else is written.
            stopOn("عمر المختار");
            check(waitFor(() -> dialog.infoMeta.getVisibility() == View.VISIBLE && dialog.infoMeta.getText().toString().equals("1981"), 8000), "Sparse film card: " + card());
            check(card().endsWith("plot=-") && card().contains("seasons=-"), "Missing details were filled in: " + card());
            progress("INFO_CARD_FILM_SPARSE " + card());

            // Back on the first film: shown from what was kept, straight away.
            stopOn("الرسالة");
            check(waitFor(() -> cardNow().contains("★ 8.2"), 300), "Kept details were not reused at once: " + card());

            // Passing quickly over a row does not ask for it.
            int quick = indexOf("الكيف"), next = indexOf("الإرهاب والكباب");
            runOnMainSync(() -> dialog.channelList.setSelection(quick));
            SystemClock.sleep(150);
            runOnMainSync(() -> dialog.channelList.setSelection(next));
            check(waitFor(() -> cardNow().contains("1992") && cardNow().contains("★ 8.1"), 8000), "Card for the row stopped on: " + card());
            progress("INFO_CARD_QUICK_PASS");

            // OK plays the film; stopping on another film does not stop it.
            LiveTvData.Channel[] first = {null};
            int message = indexOf("الرسالة");
            runOnMainSync(() -> first[0] = dialog.adapter.getItem(message));
            press("الرسالة");
            check(waitFor(() -> dialog.playing == first[0] && dialog.engine.channel == first[0], 8000), "OK did not play the film");
            check(card().startsWith("hidden"), "The card did not give way to the video after OK: " + card());
            stopOn("الفيل الأزرق");
            check(waitFor(() -> cardNow().contains("shown | الفيل الأزرق"), 8000), "Card did not show while a film plays: " + card());
            check(dialog.playing == first[0] && dialog.engine.channel == first[0], "Stopping on another film changed what plays");
            progress("INFO_CARD_PLAYING_KEPT");

            // Adult in the details: removed from the list.
            stopOn("ولاد رزق");
            check(waitFor(() -> !namesNow().contains("ولاد رزق") && dialog.adapter.getCount() == 5, 8000), "Adult title stayed in the list: " + names());
            progress("INFO_CARD_ADULT_REMOVED " + names());

            // Series: the season count, then OK opens the seasons without asking again.
            runOnMainSync(() -> dialog.tabs[8].performClick());
            check(waitFor(() -> dialog.section == 8 && dialog.adapter.getCount() > 0 && XtreamLiveCatalog.isCategory(dialog.adapter.getItem(0)), 30000), "Series categories did not load");
            press("مسلسلات خليجية");
            check(waitFor(() -> dialog.adapter.getCount() == 4 && dialog.snapshot.message.isEmpty() && !dialog.footer.getText().toString().contains("حتى الآن"), 30000), "Series did not load: " + names());
            stopOn("طاش ما طاش");
            check(waitFor(() -> dialog.infoSeasons.getVisibility() == View.VISIBLE, 8000), "Series details did not appear: " + card());
            String series = card();
            check(series.contains("seasons=موسمان") && series.contains("1993") && series.contains("★ 8.7") && series.contains("30 د للحلقة") && series.contains("كوميديا")
                    && series.contains("مسلسل كوميدي سعودي"), "Series card content: " + series);
            progress("INFO_CARD_SERIES " + series);
            shot("info-card-series.png");
            press("طاش ما طاش");
            check(waitFor(() -> namesNow().equals("الموسم 1 | الموسم 2"), 10000), "OK did not open the seasons: " + names());
            check(card().startsWith("hidden"), "Card shows on season rows: " + card());
            progress("INFO_CARD_SERIES_OPENED");

            XtreamAccount.clear(app);
            runOnMainSync(() -> dialog.dismiss());
            result.putString("stream", "INFO_CARD_OK: film and series cards, poster whole, missing details left out, cached, delayed, playing kept, adult removed\n");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable error) {
            result.putString("stream", "INFO_CARD_FAILED: " + error + "\n");
            finish(Activity.RESULT_CANCELED, result);
        }
    }
}
