package dev.wristhar.demo;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import java.util.Collections;

public final class Demo {
    static volatile Snapshot latest = new Snapshot(false, false, false, false, "시작 대기",
            "", "", 0, 0, 0, new float[0], Collections.emptyList());
    public static Snapshot snapshot() { return latest; }
    public static String liveName() { return LiveSource.name(); }
    public static void start(Activity activity, boolean replay) {
        if (replay || LiveSource.prepare(activity)) launch(activity, replay);
    }
    public static void resume(Activity activity) { LiveSource.resume(activity); }
    public static void launch(Activity activity, boolean replay) {
        activity.startForegroundService(new Intent(activity, CaptureService.class).putExtra("replay", replay));
    }
    public static void stop(Context context) {
        context.stopService(new Intent(context, CaptureService.class));
    }
    public static boolean label(Context context, String value, long timeMs) {
        Snapshot snapshot = latest;
        if (!snapshot.running || snapshot.historical || snapshot.wornKnown && !snapshot.worn
                || !snapshot.replay && System.currentTimeMillis() - timeMs > 8000
                || value == null || value.isEmpty() || value.length() > 40) return false;
        for (Frame f : snapshot.frames) {
            if (f.timeMs == timeMs) {
                context.startService(new Intent(context, CaptureService.class).setAction("label")
                        .putExtra("value", value).putExtra("when", timeMs)
                        .putExtra("response", System.currentTimeMillis()));
                return true;
            }
        }
        return false;
    }
    private Demo() {}
}
