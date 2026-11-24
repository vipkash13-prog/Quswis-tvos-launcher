package com.techgenius.tvoslauncher;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.View;
import java.io.File;
import java.io.FileOutputStream;
import java.util.HashSet;

/** Framework-level smoke test for the reported remote focus regression. */
public final class PrayerWindowInstrumentation extends Instrumentation {
    private MainActivity host;
    private PrayerGlassDialog dialog;
    private final StringBuilder trace = new StringBuilder();
    @Override public void onCreate(Bundle arguments) { super.onCreate(arguments); start(); }
    private void check(boolean value, String message) { if (!value) throw new AssertionError(message); }
    private int focusedId() {
        int[] id = {-1}; runOnMainSync(() -> { if (dialog.getCurrentFocus() != null) id[0]=dialog.getCurrentFocus().getId(); }); return id[0];
    }
    // ---- Diagnosis only: records which window received each key and who moved focus. Pass/fail rules are unchanged.
    private final StringBuilder spy = new StringBuilder();
    private boolean spying;
    private void record(String what) { synchronized (spy) { spy.append(" | ").append(what); } }
    private static String stack() {
        StringBuilder b = new StringBuilder(); int shown = 0;
        for (StackTraceElement e : Thread.currentThread().getStackTrace())
            if (e.getClassName().startsWith("com.techgenius.tvoslauncher") && !e.getClassName().contains("Instrumentation") && shown++ < 5)
                b.append(' ').append(e.getClassName().substring(e.getClassName().lastIndexOf('.') + 1)).append('.').append(e.getMethodName()).append(':').append(e.getLineNumber());
        return b.toString();
    }
    private android.view.Window.Callback watchKeys(final String name, final android.view.Window window) {
        final android.view.Window.Callback original = window.getCallback();
        android.view.Window.Callback proxy = (android.view.Window.Callback) java.lang.reflect.Proxy.newProxyInstance(
                android.view.Window.Callback.class.getClassLoader(), new Class<?>[]{android.view.Window.Callback.class}, (o, m, a) -> {
                    if (spying && "dispatchKeyEvent".equals(m.getName())) {
                        KeyEvent e = (KeyEvent) a[0];
                        record(name + " got key " + e.getKeyCode() + (e.getAction() == KeyEvent.ACTION_DOWN ? "↓" : "↑"));
                    }
                    try { return m.invoke(original, a); } catch (java.lang.reflect.InvocationTargetException t) { throw t.getCause(); }
                });
        window.setCallback(proxy);
        return original;
    }
    private void startSpy() {
        runOnMainSync(() -> {
            watchKeys("prayer-window", dialog.getWindow());
            watchKeys("home", host.getWindow());
            dialog.getWindow().getDecorView().getViewTreeObserver().addOnGlobalFocusChangeListener((a, b) -> { if (spying) record("prayer focus→" + (b == null ? "null" : b.getId()) + " by" + stack()); });
            host.getWindow().getDecorView().getViewTreeObserver().addOnGlobalFocusChangeListener((a, b) -> { if (spying) record("home focus→" + (b == null ? "null" : b.getClass().getSimpleName() + (b == host.prayerCard ? "(prayer)" : "")) + " by" + stack()); });
            dialog.getWindow().getDecorView().getViewTreeObserver().addOnWindowFocusChangeListener(f -> { if (spying) record("prayer window focus=" + f); });
            host.getWindow().getDecorView().getViewTreeObserver().addOnWindowFocusChangeListener(f -> { if (spying) record("home window focus=" + f); });
        });
        spying = true;
    }
    private String state() {
        final String[] r = new String[1];
        runOnMainSync(() -> {
            String flags = "";
            try {
                java.lang.reflect.Field c = PrayerGlassDialog.class.getDeclaredField("closing"); c.setAccessible(true);
                java.lang.reflect.Field sp = PrayerGlassDialog.class.getDeclaredField("subpage"); sp.setAccessible(true);
                java.lang.reflect.Field sh = PrayerGlassDialog.class.getDeclaredField("shortcuts"); sh.setAccessible(true);
                flags = " closing=" + c.get(dialog) + " subpage=" + sp.get(dialog) + " index=" + ((java.util.List<?>) sh.get(dialog)).indexOf(dialog.getCurrentFocus());
            } catch (Throwable t) { flags = " flags?" + t; }
            r[0] = "prayerWindowFocus=" + dialog.getWindow().getDecorView().hasWindowFocus() + " homeWindowFocus=" + host.hasWindowFocus() + flags;
        });
        return r[0];
    }
    private void direction(int key) {
        int first=focusedId(); HashSet<Integer> visited=new HashSet<>();
        for(int i=0;i<4;i++) {
            visited.add(focusedId()); trace.append(" ").append(focusedId()); sendKeyDownUpSync(key); waitForIdleSync();
        }
        check(visited.size()==4,"All four shortcuts must be reachable, key="+key+" trace="+trace+" state: "+state()+" events:"+spy);
        check(focusedId()==first,"DPAD must wrap back to its start");
    }
    private void progress(String stage){Bundle b=new Bundle();b.putString("stream",stage+"\n");sendStatus(1,b);}
    @Override public void onStart() {
        Bundle result=new Bundle();
        try {
            getTargetContext().getSharedPreferences("setup",0).edit().putBoolean("setup_done",true).commit();
            Profiles.homePrefs(getTargetContext()).edit().putBoolean("asked_default_home",true).commit();
            PrayerTimes.setEnabled(getTargetContext(),true);
            progress("PRAYER_UI_LAUNCHING");
            Intent launch=new Intent(getTargetContext(),MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            host=(MainActivity)startActivitySync(launch); waitForIdleSync();
            runOnMainSync(() -> { host.showPrayerPanel(); dialog=host.prayerGlassDialog; });
            progress("PRAYER_UI_OPENED");
            SystemClock.sleep(600); waitForIdleSync();
            check(dialog!=null&&dialog.isShowing(),"Prayer window did not open");
            startSpy();
            check(host.screenW==1920||host.screenW==3840,"Unexpected display width: "+host.screenW);
            progress("PRAYER_UI_DISPLAY_"+host.screenW+"x"+host.screenH);
            check(host.quranShortcut==null,"Duplicate Home Quran lens still exists");
            Bitmap preview=getUiAutomation().takeScreenshot();
            if(preview!=null) {
                Bitmap small=Bitmap.createScaledBitmap(preview,960,540,true);
                java.io.ByteArrayOutputStream bytes=new java.io.ByteArrayOutputStream();
                small.compress(Bitmap.CompressFormat.JPEG,75,bytes);
                result.putString("preview_base64",android.util.Base64.encodeToString(bytes.toByteArray(),android.util.Base64.NO_WRAP));
                File screenshotFile=new File(getTargetContext().getExternalFilesDir(null),"prayer-window-1080.png");
                try(FileOutputStream output=new FileOutputStream(screenshotFile)){preview.compress(Bitmap.CompressFormat.PNG,100,output);}
                small.recycle();preview.recycle();
            }
            direction(KeyEvent.KEYCODE_DPAD_RIGHT); direction(KeyEvent.KEYCODE_DPAD_LEFT);
            int[] firstX = new int[2], leftX = new int[2];
            runOnMainSync(() -> dialog.getCurrentFocus().getLocationOnScreen(firstX));
            sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_LEFT); waitForIdleSync();
            runOnMainSync(() -> dialog.getCurrentFocus().getLocationOnScreen(leftX));
            check(leftX[0] < firstX[0], "LEFT must move physically left from the rightmost Quran card");
            sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_RIGHT); waitForIdleSync();
            java.lang.reflect.Method hijri = PrayerGlassDialog.class.getDeclaredMethod("hijriText", org.json.JSONObject.class, long.class);
            hijri.setAccessible(true);
            String knownDate = (String)hijri.invoke(dialog, null, 1793707200000L);
            check(knownDate.contains("جمادى") && !knownDate.contains("مايو"), "Offline Hijri month must use Islamic symbols: "+knownDate);
            Bitmap screenshot=getUiAutomation().takeScreenshot();
            check(screenshot!=null,"No screenshot");
            File file=new File(getTargetContext().getExternalFilesDir(null),"prayer-window-1080.png");
            try(FileOutputStream output=new FileOutputStream(file)){screenshot.compress(Bitmap.CompressFormat.PNG,100,output);} screenshot.recycle();
            sendKeyDownUpSync(KeyEvent.KEYCODE_BACK); SystemClock.sleep(400); waitForIdleSync();
            check(!dialog.isShowing(),"BACK did not close the window");
            final View[] afterBack = new View[1];
            runOnMainSync(() -> afterBack[0] = host.getCurrentFocus());
            check(afterBack[0]==host.prayerCard,"BACK did not restore prayer lens focus; focus="+afterBack[0]+" state: "+state()+" events:"+spy);
            result.putString("stream","PRAYER_UI_OK: both DPAD directions, wraparound, Home lens removal and BACK focus passed\n");
            finish(Activity.RESULT_OK,result);
        }catch(Throwable error){
            result.putString("stream","PRAYER_UI_FAILED: "+error+"; focus="+(dialog==null?"null":dialog.getCurrentFocus())+"\n");
            finish(Activity.RESULT_CANCELED,result);
        }
    }
}

