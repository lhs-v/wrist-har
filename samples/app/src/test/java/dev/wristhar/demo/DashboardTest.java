package dev.wristhar.demo;

import static android.view.View.MeasureSpec.EXACTLY;
import static android.view.View.MeasureSpec.makeMeasureSpec;
import static org.junit.Assert.*;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Path;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 35, qualifiers = "ko-w390dp-h844dp-port-xhdpi")
public final class DashboardTest {
    private final List<String> clicks = new ArrayList<>();
    private final long now = System.currentTimeMillis();

    private static Snapshot example(long end) {
        float[] xyz = new float[150];
        for (int i = 0; i < 50; i++) {
            double step = i * 1.19;
            xyz[3 * i] = (float) (2 * Math.sin(step) + .5 * Math.cos(2.2 * step));
            xyz[3 * i + 1] = (float) (2.7 * Math.cos(step) + .5 * Math.sin(.3 * step) + 3);
            xyz[3 * i + 2] = (float) (8 + 2.5 * Math.sin(step * 2) - Math.cos(step));
        }
        List<Frame> frames = new ArrayList<>();
        for (int j = 0; j <= 24; j++) {
            long t = end - (24 - j) * 2500L;
            boolean walking = j >= 17;
            boolean standing = j >= 12;
            boolean transition = j == 12;
            float p = .035f * (float) Math.sin(j * .64);
            float q = .025f * (float) Math.sin(j * 2.4);
            float[] scores = new float[13];
            scores[0] = (standing ? .92f : .08f) + p;
            scores[1] = .97f - scores[0];
            scores[2] = .03f;
            scores[3] = (walking ? .055f : .94f) + q;
            scores[4] = .97f - scores[3];
            scores[5] = .03f;
            scores[6] = 1;
            scores[8] = 1;
            boolean gate = transition || j == 7 || j == 13 || j == 16;
            frames.add(new Frame(t, (j % 17) * 2500L, transition ? t - 1550 : 0,
                    standing ? "서기" : "앉기", walking ? "걷기" : "비이동",
                    transition ? "일어서기" : "", gate, scores, gate ? .582f : .163f,
                    1.42f, transition ? .996f : 0));
        }
        return new Snapshot(true, true, false, false, "예시 데이터로 추론 중", "예시 재생", "",
                10f, 0, 650, xyz, frames);
    }

    private static Snapshot idle() {
        return new Snapshot(false, false, false, false, "시작 대기", "", "",
                0f, 0, 0, new float[0], Collections.emptyList());
    }

    private static Snapshot live(long end, boolean past, boolean input, Boolean worn) {
        Snapshot demo = example(end);
        List<Frame> frames = new ArrayList<>(demo.frames);
        Frame last = frames.remove(frames.size() - 1);
        frames.add(new Frame(end, last.durationMs, last.eventMs, last.pose, last.movement,
                last.event, last.triggered, last.probs, last.deltaG, last.inferenceMs, last.eventScore, end + 1250L));
        return new Snapshot(true, false, worn != null, Boolean.TRUE.equals(worn),
                past ? "입력 지연 · 다음 판정 대기" : "측정 중", "워치 가속도", "",
                input ? 25f : 0f, 1, 650, input ? demo.xyz : new float[0], frames, past, input);
    }

    private Dashboard screen(boolean round) {
        Context context = RuntimeEnvironment.getApplication();
        return new Dashboard(context, round, replay -> clicks.add("start " + replay), () -> clicks.add("stop"),
                (text, time) -> clicks.add(text + " " + time));
    }

    private static View text(View root, String value) {
        if (root.getVisibility() != View.VISIBLE) return null;
        if (root instanceof TextView v && v.getText().toString().contains(value)) return v;
        if (root instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                View match = text(group.getChildAt(i), value);
                if (match != null) return match;
            }
        }
        return null;
    }

    private static void render(Dashboard ui, String name, int width, int height, boolean circle) throws IOException {
        View screen = ui.screen;
        float density = screen.getResources().getDisplayMetrics().density;
        int w = Math.round(width * density), h = Math.round(height * density);
        screen.measure(makeMeasureSpec(w, EXACTLY), makeMeasureSpec(h, EXACTLY));
        screen.layout(0, 0, w, h);
        View root = ui.screen.getChildAt(0);
        if (!circle) h = root.getHeight();
        Bitmap bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        try {
            Canvas c = new Canvas(bitmap);
            if (circle) {
                Path mask = new Path();
                mask.addCircle(w / 2f, h / 2f, Math.min(w, h) / 2f, Path.Direction.CW);
                c.clipPath(mask);
                screen.draw(c);
            } else {
                c.drawColor(MotionIcon.BACKGROUND);
                root.draw(c);
            }
            assertTrue(bitmap.getPixel(w / 2, h / 2) != Color.TRANSPARENT);
            File out = new File(System.getProperty("previewDirectory"));
            assertTrue(out.isDirectory() || out.mkdirs());
            try (FileOutputStream sink = new FileOutputStream(new File(out, name + ".png"))) {
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, sink));
            }
        } finally {
            bitmap.recycle();
        }
    }

    @Test public void activityButtonsAndDisplayedLabelTime() throws IOException {
        Dashboard ui = screen(false);
        ui.update(idle());
        assertNull(text(ui.screen, "직접 확인"));
        render(ui, "phone-idle", 390, 844, false);
        text(ui.screen, "실시간 시작").performClick();
        text(ui.screen, "예시 재생").performClick();
        ui.update(example(now));
        assertNotNull(text(ui.screen, "검출기 생략"));
        assertNotNull(text(ui.screen, "일어서기"));
        assertNotNull(text(ui.screen, "직접 확인"));
        render(ui, "phone-example", 390, 844, false);
        View label = text(ui.screen, "앉기");
        assertNotNull(label);
        label.setPressed(true);
        ui.update(example(now + 2500));
        label.performClick();
        label.setPressed(false);
        ui.update(example(now + 2500));
        label.performClick();
        text(ui.screen, "기록 중지").performClick();
        assertEquals(List.of("start false", "start true", "앉기 " + now, "앉기 " + (now + 2500), "stop"), clicks);
    }

    @Test public void activityRoutesReplayAndDisplayedDecisionToService() {
        Snapshot before = Demo.latest;
        Demo.latest = idle();
        var application = Shadows.shadowOf(RuntimeEnvironment.getApplication());
        application.grantPermissions(Manifest.permission.POST_NOTIFICATIONS);
        try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup()) {
            View root = controller.get().getWindow().getDecorView();
            assertTrue(text(root, "예시 재생").performClick());
            Intent start = application.getNextStartedService();
            assertEquals(CaptureService.class.getName(), start.getComponent().getClassName());
            assertTrue(start.getBooleanExtra("replay", false));
            controller.pause();
            Demo.latest = example(now);
            controller.resume();
            assertTrue(text(root, "판정 맞음").performClick());
            Intent label = application.getNextStartedService();
            assertEquals(CaptureService.class.getName(), label.getComponent().getClassName());
            assertEquals("label", label.getAction());
            assertEquals(now, label.getLongExtra("when", -1));
            assertEquals("서기+걷기", label.getStringExtra("value"));
            assertTrue(label.hasExtra("response"));
        } finally {
            Demo.latest = before;
        }
    }

    @Test public void gapHidesStaleValuesAndKeepsStopAvailable() {
        Dashboard ui = screen(false);
        ui.update(example(now));
        ui.update(new Snapshot(true, false, true, true, "입력 중단 · 다시 연결 대기",
                "실시간", "", 0f, 1, 650, new float[0], Collections.emptyList()));
        assertNotNull(text(ui.screen, "다시 연결 대기"));
        assertNotNull(text(ui.screen, "공백 1회"));
        assertNotNull(text(ui.screen, "기록 중지"));
        assertNull(text(ui.screen, "판정 맞음"));
        assertNull(text(ui.screen, "직접 확인"));
        assertNull(text(ui.screen, "최근 전환"));
        ui.update(example(now + 10_000));
        assertNotNull(text(ui.screen, "판정 맞음"));
    }

    @Test public void historyIsVisibleButNotActionableDuringRecovery() throws IOException {
        Dashboard ui = screen(false);
        Snapshot before = example(now - 6000);
        Snapshot gap = new Snapshot(true, false, true, true, "새 판정 대기", "워치 가속도", "",
                0f, 1, 650, new float[0], before.frames, true, false, 0, .99f);
        ui.update(gap);
        assertNotNull(text(ui.screen, "이전 자세 추정"));
        assertNotNull(text(ui.screen, "서기 추정"));
        assertNull(text(ui.screen, "판정 맞음"));
        assertFalse(text(ui.screen, "눕는 중").isEnabled());
        assertEquals(now, gap.timelineEnd(now));
        assertTrue(gap.priorReliability(now) > .90f);
        assertEquals(0f, gap.priorReliability(now+4001), 0f);
        render(ui, "phone-gap", 390, 844, false);
        List<Frame> after = new ArrayList<>(gap.frames);
        after.add(new Frame(now, 0, 0, "앉기", "비이동", "", false, new float[13], .03f, 1f, 0));
        ui.update(new Snapshot(true, false, true, true, "실시간 분석 중", "워치 가속도", "",
                10f, 1, 700, new float[0], after));
        assertNull(text(ui.screen, "서기 추정"));
        assertNotNull(text(ui.screen, "판정 맞음"));
        assertNotNull(text(ui.screen, "최근 전환   "));
        assertTrue(clicks.isEmpty());
    }

    @Test public void staleAndNewSession() {
        Dashboard ui = screen(false);
        ui.update(example(now - 60_000));
        assertNotNull(text(ui.screen, "마지막 판정"));
        assertNull(text(ui.screen, "판정 맞음"));
        assertNotNull(text(ui.screen, "지난 판정"));
        ui.update(idle());
        assertNull(text(ui.screen, "마지막 판정"));
        assertNull(text(ui.screen, "지난 판정"));
        assertNotNull(text(ui.screen, "실시간 시작"));
    }

    @Test public void lateSamplesKeepLastDecisionWithoutAcceptingLabels() throws IOException {
        Dashboard ui = screen(false);
        ui.update(live(now - 2000, false, true, null));
        assertNotNull(text(ui.screen, "측정  "));
        assertNotNull(text(ui.screen, "판정까지 1.3초"));
        assertNotNull(text(ui.screen, "모델 추론 1.42 ms"));
        assertNotNull(text(ui.screen, "가속도 수신 중 · 착용 미확인"));
        View button = text(ui.screen, "눕는 중");
        assertTrue(button.isEnabled());
        button.setPressed(true);
        ui.update(live(now - 2000, true, false, null));
        button.setPressed(false);
        assertNotNull(text(ui.screen, "마지막 판정"));
        assertNotNull(text(ui.screen, "가속도 수신 대기 · 착용 미확인"));
        assertNull(text(ui.screen, "판정 맞음"));
        assertFalse(button.isEnabled());
        button.performClick();
        assertTrue(clicks.isEmpty());
        ui.update(live(now - 16000, false, true, null));
        assertNotNull(text(ui.screen, "마지막 판정"));
        assertNotNull(text(ui.screen, "초 전"));
        assertFalse(button.isEnabled());
        ui.update(live(now - 16000, true, false, null));
        render(ui, "phone-delayed", 390, 844, false);
        ui.update(live(System.currentTimeMillis() - 1500, false, true, null));
        assertNotNull(text(ui.screen, "판정 맞음"));
        assertTrue(button.isEnabled());
    }

    @Test public void offWristDisablesConfirmationEvenWithRecentResults() {
        Dashboard ui = screen(false);
        ui.update(new Snapshot(true, false, false, false, "첫 입력 대기", "워치 가속도", "",
                0, 0, 0, new float[0], Collections.emptyList(), false, false));
        assertNotNull(text(ui.screen, "가속도 수신 대기 · 착용 미확인"));
        assertNull(text(ui.screen, "착용 중"));
        assertNull(text(ui.screen, "마지막 판정"));
        ui.update(live(now - 2000, false, true, false));
        assertNotNull(text(ui.screen, "미착용"));
        assertNull(text(ui.screen, "착용 미확인"));
        assertNotNull(text(ui.screen, "마지막 판정"));
        assertNull(text(ui.screen, "판정 맞음"));
        assertFalse(text(ui.screen, "눕는 중").isEnabled());
        assertNotNull(text(ui.screen, "기록 중지"));
    }

    @Test @Config(qualifiers = "ko-w204dp-h204dp-round-watch-xhdpi")
    public void circularWatch() throws IOException {
        Dashboard ui = screen(true);
        ui.update(idle());
        render(ui, "watch-idle", 204, 204, true);
        ui.update(example(now));
        render(ui, "watch-example", 204, 204, true);
        assertNotNull(text(ui.screen, "기록 중지"));
        assertNull(text(ui.screen, "손목 가속도"));
        text(ui.screen, "판정 맞음").performClick();
        assertEquals(List.of("서기+걷기 " + now), clicks);
    }

    @Test @Config(qualifiers = "ko-w182dp-h182dp-round-watch-xhdpi")
    public void compactWatchCanConfirmWithoutScrolling() throws IOException {
        Dashboard ui = screen(true);
        ui.update(example(now));
        render(ui, "watch-compact", 182, 182, true);
        View confirm = text(ui.screen, "판정 맞음");
        assertNotNull(confirm);
        android.graphics.Rect bounds = new android.graphics.Rect();
        confirm.getDrawingRect(bounds);
        ui.screen.offsetDescendantRectToMyCoords(confirm, bounds);
        assertTrue(bounds.centerY() < ui.screen.getHeight());
    }

    @Test @Config(qualifiers = "ko-w780dp-h840dp-port-xhdpi")
    public void expandedPhone() throws IOException {
        Dashboard ui = screen(false);
        ui.update(example(now));
        render(ui, "expanded-example", 780, 840, false);
        assertNotNull(text(ui.screen, "최근 1분"));
        assertNotNull(text(ui.screen, "필터 적용 전 확률"));
    }
}
