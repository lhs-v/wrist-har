package dev.wristhar.demo;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.graphics.Insets;
import android.os.Build;
import android.os.Bundle;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.view.WindowInsets;
import android.widget.ScrollView;
import android.widget.Toast;

public final class MainActivity extends Activity {
    private static final int POST_ALERTS = 7;
    private Dashboard dashboard;
    private ScrollView screen;
    private int requestedMode = -1;

    private final Runnable redraw = new Runnable() {
        @Override public void run() {
            Snapshot value = Demo.snapshot();
            dashboard.update(value);
            screen.postDelayed(this, value.running ? 500 : 1200);
        }
    };

    @Override protected void onCreate(Bundle previous) {
        super.onCreate(previous);
        if (previous != null) requestedMode = previous.getInt("pending", -1);
        boolean watch = getPackageManager().hasSystemFeature(PackageManager.FEATURE_WATCH);
        dashboard = new Dashboard(this, watch, this::start, () -> Demo.stop(this), this::label);
        screen = dashboard.screen;
        if (watch) {
            screen.setFocusableInTouchMode(true);
            screen.requestFocus();
        } else if (Build.VERSION.SDK_INT >= 35) {
            screen.setOnApplyWindowInsetsListener((view, insets) -> {
                Insets edges = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                view.setPadding(edges.left, edges.top, edges.right, edges.bottom);
                return insets;
            });
        }
        setContentView(screen);
    }

    @Override protected void onSaveInstanceState(Bundle outState) {
        outState.putInt("pending", requestedMode);
        super.onSaveInstanceState(outState);
    }

    @Override protected void onResume() {
        super.onResume();
        Demo.resume(this);
        screen.removeCallbacks(redraw);
        redraw.run();
    }

    @Override protected void onPause() {
        screen.removeCallbacks(redraw);
        super.onPause();
    }

    @Override public boolean onGenericMotionEvent(MotionEvent event) {
        if (event.getAction() == MotionEvent.ACTION_SCROLL
                && event.isFromSource(InputDevice.SOURCE_ROTARY_ENCODER)) {
            float step = ViewConfiguration.get(this).getScaledVerticalScrollFactor();
            screen.scrollBy(0, Math.round(-event.getAxisValue(MotionEvent.AXIS_SCROLL) * step));
            return true;
        }
        return super.onGenericMotionEvent(event);
    }

    private boolean label(String action, long timeMs) {
        boolean recorded = Demo.label(this, action, timeMs);
        String message = recorded ? action + " 기록함" : "표시된 구간이 만료됐어요";
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
        return recorded;
    }

    private void start(boolean replay) {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                && !getPreferences(MODE_PRIVATE).getBoolean("requested", false)) {
            requestedMode = replay ? 1 : 0;
            getPreferences(MODE_PRIVATE).edit().putBoolean("requested", true).apply();
            requestPermissions(new String[] { Manifest.permission.POST_NOTIFICATIONS }, POST_ALERTS);
        } else {
            begin(replay);
        }
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code == POST_ALERTS && requestedMode >= 0) {
            boolean replay = requestedMode == 1;
            requestedMode = -1;
            begin(replay);
        }
    }

    private void begin(boolean replay) {
        Demo.start(this, replay);
        screen.scrollTo(0, 0);
    }
}
