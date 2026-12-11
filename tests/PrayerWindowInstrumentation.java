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
    private void direction(int key) {
        int first=focusedId(); HashSet<Integer> visited=new HashSet<>();
        for(int i=0;i<4;i++) {
            visited.add(focusedId()); trace.append(" ").append(focusedId()); sendKeyDownUpSync(key); waitForIdleSync();
        }
        check(visited.size()==4,"All four shortcuts must be reachable, key="+key+" trace="+trace);
        check(focusedId()==first,"DPAD must wrap back to its start");
    }
    private static android.view.View findByDescription(android.view.View v, String description) {
        if (description.contentEquals(v.getContentDescription()==null?"":v.getContentDescription())) return v;
        if (v instanceof android.view.ViewGroup) { android.view.ViewGroup g=(android.view.ViewGroup)v;
            for (int i=0;i<g.getChildCount();i++) { android.view.View f=findByDescription(g.getChildAt(i),description); if (f!=null) return f; } }
        return null;
    }
    /** The card name must be the whole phrase on one visible line, not clipped or shortened. */
    private static String dhikrLabelProblem(android.view.View root) {
        android.view.View tile=findByDescription(root,"الأذكار والتسبيح");
        if (!(tile instanceof android.view.ViewGroup)) return "card not found";
        android.view.ViewGroup g=(android.view.ViewGroup)tile;
        for (int i=0;i<g.getChildCount();i++) if (g.getChildAt(i) instanceof android.widget.TextView) {
            android.widget.TextView t=(android.widget.TextView)g.getChildAt(i);
            if (!"الأذكار والتسبيح".contentEquals(t.getText())) return "text is '"+t.getText()+"'";
            android.text.Layout l=t.getLayout(); if (l==null) return "label not laid out";
            if (l.getLineCount()!=1) return "lines="+l.getLineCount();
            if (l.getEllipsisCount(0)>0) return "shortened by ellipsis";
            if (l.getHeight()>t.getHeight()-t.getPaddingTop()-t.getPaddingBottom()) return "clipped height";
            return null;
        }
        return "label not found";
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
            check(host.screenW==1920||host.screenW==3840,"Unexpected display width: "+host.screenW);
            progress("PRAYER_UI_DISPLAY_"+host.screenW+"x"+host.screenH);
            check(host.quranShortcut==null,"Duplicate Home Quran lens still exists");
            String[] dhikr={null};
            runOnMainSync(() -> dhikr[0]=dhikrLabelProblem(dialog.getWindow().getDecorView()));
            check(dhikr[0]==null,"Dhikr card label: "+dhikr[0]);
            progress("PRAYER_UI_DHIKR_LABEL_ONE_LINE");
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
            runOnMainSync(() -> check(host.getCurrentFocus()==host.prayerCard,"BACK did not restore prayer lens focus"));
            result.putString("stream","PRAYER_UI_OK: both DPAD directions, wraparound, Home lens removal and BACK focus passed\n");
            finish(Activity.RESULT_OK,result);
        }catch(Throwable error){
            result.putString("stream","PRAYER_UI_FAILED: "+error+"; focus="+(dialog==null?"null":dialog.getCurrentFocus())+"\n");
            finish(Activity.RESULT_CANCELED,result);
        }
    }
}

