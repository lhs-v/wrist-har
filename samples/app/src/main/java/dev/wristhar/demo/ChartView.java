package dev.wristhar.demo;

import static dev.wristhar.demo.MotionIcon.*;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

import java.text.SimpleDateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

final class ChartView extends View {
    enum Trace { ACTIVITY, ACCELERATION, POSE, MOVEMENT }

    private static final int[] SERIES = { BLUE, MINT, PURPLE };
    private static final long SPAN = 60_000L;
    private static final long HOP = 2_500L;
    private final float unit;
    private final Trace trace;
    private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final SimpleDateFormat clock = new SimpleDateFormat("HH:mm:ss", Locale.KOREA);
    private final Date date = new Date();
    private final String[] stamps = new String[3];
    private List<Frame> frames = Collections.emptyList();
    private float[] xyz = new float[0];
    private long end;
    private int limit;
    private String max = "";
    private String min = "";

    ChartView(Context context) {
        this(context, Trace.ACTIVITY);
    }

    ChartView(Context context, Trace kind) {
        super(context);
        trace = kind;
        unit = getResources().getDisplayMetrics().density;
        ink.setTextSize(11 * unit);
        ink.setStrokeWidth(1.65f * unit);
        ink.setStrokeCap(Paint.Cap.ROUND);
        ink.setStrokeJoin(Paint.Join.ROUND);
        setContentDescription(switch (kind) {
            case ACTIVITY -> "최근 1분의 자세, 이동, 전환 조건 충족 및 검출 시점";
            case POSE -> "최근 1분의 필터 적용 전 자세 확률";
            case MOVEMENT -> "최근 1분의 필터 적용 전 이동 확률";
            case ACCELERATION -> "최근 입력한 가속도 표본의 세 축 파형";
        });
    }

    void update(Snapshot next) {
        if (trace == Trace.ACCELERATION) {
            xyz = next.xyz;
            float peak = 10;
            for (float x : xyz) if (Float.isFinite(x)) peak = Math.max(peak, Math.abs(x));
            int scale = (int) Math.ceil(peak / 5f) * 5;
            if (scale != limit) {
                limit = scale;
                max = "+" + limit;
                min = "−" + limit;
            }
        } else {
            frames = next.frames;
            long latest = frames.isEmpty() ? 0 : frames.get(frames.size() - 1).timeMs;
            if (end == latest) return;
            end = latest;
            for (int i = 0; i < 3; i++) {
                date.setTime(end - SPAN + i * SPAN / 2);
                stamps[i] = clock.format(date);
            }
        }
        invalidate();
    }

    private void label(Canvas canvas, String text, float x, float y, int color, Paint.Align align) {
        ink.setStyle(Paint.Style.FILL);
        ink.setColor(color);
        ink.setTextAlign(align);
        canvas.drawText(text, x, y + 3.7f * unit, ink);
    }

    private void guide(Canvas canvas, float l, float y, float r) {
        ink.setColor(0xff334154);
        ink.setStyle(Paint.Style.FILL);
        canvas.drawRect(l, y, r, y + unit * .6f, ink);
    }

    @Override protected void onDraw(Canvas canvas) {
        float l = unit * 29, r = getWidth() - unit * 3, b = getHeight() - unit * 22;
        if (r <= l) return;
        boolean wave = trace == Trace.ACCELERATION;
        if (wave ? xyz.length < 6 : frames.isEmpty()) {
            label(canvas, wave ? "표본 수신 대기" : "판정 대기", getWidth() * .5f, getHeight() * .5f, SUBTLE, Paint.Align.CENTER);
            return;
        }
        if (trace == Trace.ACTIVITY) {
            bands(canvas, l, b, r - l);
        } else {
            float t = 7 * unit;
            for (int i = 0; i < 3; i++) guide(canvas, l, t + (b - t) * .5f * i, r);
            label(canvas, wave ? max : "100", 0, t, SUBTLE, Paint.Align.LEFT);
            label(canvas, wave ? "0" : "50", 0, (t + b) / 2, SUBTLE, Paint.Align.LEFT);
            label(canvas, wave ? min : "0", 0, b, SUBTLE, Paint.Align.LEFT);
            for (int key = 0; key < 3; key++) {
                if (wave) wave(canvas, l, r, t, b, key);
                else scores(canvas, l, r, t, b, key);
            }
        }
        label(canvas, wave ? "첫 표본" : stamps[0], l, b + 15 * unit, SUBTLE, Paint.Align.LEFT);
        if (r - l > 190 * unit && !wave) label(canvas, stamps[1], (l + r) / 2, b + 15 * unit, SUBTLE, Paint.Align.CENTER);
        label(canvas, wave ? "최신 표본" : stamps[2], r, b + 15 * unit, SUBTLE, Paint.Align.RIGHT);
    }

    private void bands(Canvas c, float left, float bottom, float width) {
        float h = bottom / 4;
        for (int row = 0; row < 4; row++) {
            float y = h * row;
            String title = switch (row) {
                case 0 -> "자세";
                case 1 -> "이동";
                case 2 -> "조건";
                default -> "전환";
            };
            label(c, title, 0, y + h * .5f, SUBTLE, Paint.Align.LEFT);
            ink.setColor(INSET);
            c.drawRoundRect(left, y + 2 * unit, left + width, y + h - 2 * unit, 3 * unit, 3 * unit, ink);
        }
        int last = frames.size() - 1;
        for (int row = 0; row < 2; row++) {
            int tail = last;
            while (tail >= 0) {
                Frame f = frames.get(tail);
                if (f.timeMs <= end - SPAN) break;
                String value = row == 0 ? f.pose : f.movement;
                int head = tail;
                while (head > 0) {
                    Frame pre = frames.get(head - 1);
                    if (pre.timeMs <= end - SPAN || frames.get(head).timeMs - pre.timeMs > HOP + 200) break;
                    if (!value.equals(row == 0 ? pre.pose : pre.movement)) break;
                    head--;
                }
                float from = left + width * fraction(frames.get(head).timeMs - HOP);
                float to = left + width * fraction(f.timeMs);
                float y = row * h;
                ink.setColor(color(value));
                float gap = Math.min((to - from) / 4, .8f * unit);
                c.drawRoundRect(from + gap, y + 2 * unit, to - gap, y + h - 2 * unit, 3 * unit, 3 * unit, ink);
                if (to - from >= ink.measureText(value) + 8 * unit) {
                    label(c, value, (from + to) * .5f, y + h * .5f, BACKGROUND, Paint.Align.CENTER);
                }
                tail = head - 1;
            }
        }
        for (int i = last; i >= 0; i--) {
            Frame f = frames.get(i);
            if (f.timeMs <= end - SPAN) break;
            if (f.triggered) {
                float x = left + width * fraction(f.timeMs - HOP / 2);
                ink.setColor(AMBER);
                c.drawCircle(x, 2.5f * h, unit * 3.3f, ink);
            }
            if (f.eventMs > end - SPAN && f.eventMs <= end) {
                float x = left + width * fraction(f.eventMs);
                float y = 3.5f * h;
                ink.setColor(INK);
                path.rewind();
                path.moveTo(x, y - 6 * unit);
                path.lineTo(x - 4 * unit, y + 5 * unit);
                path.lineTo(x + 4 * unit, y + 5 * unit);
                path.close();
                c.drawPath(path, ink);
            }
        }
    }

    private float fraction(long when) {
        return Math.max(0f, Math.min(1f, (SPAN - (end - when)) / (float) SPAN));
    }

    private void scores(Canvas c, float left, float right, float top, float bottom, int key) {
        int k = key + (trace == Trace.MOVEMENT ? 3 : 0);
        ink.setColor(SERIES[key]);
        ink.setStyle(Paint.Style.STROKE);
        path.rewind();
        long previous = 0;
        for (int i = 0; i < frames.size(); i++) {
            Frame frame = frames.get(i);
            if (frame.timeMs < end - SPAN || frame.probs.length <= k) continue;
            float x = left + (right - left) * fraction(frame.timeMs);
            float y = bottom - (bottom - top) * frame.probs[k];
            if (previous == 0 || frame.timeMs - previous > HOP + 200) path.moveTo(x, y);
            else path.lineTo(x, y);
            previous = frame.timeMs;
            c.drawPoint(x, y, ink);
        }
        c.drawPath(path, ink);
    }

    private void wave(Canvas c, float left, float right, float top, float bottom, int key) {
        path.rewind();
        int n = xyz.length / 3;
        ink.setColor(SERIES[key]);
        ink.setStyle(Paint.Style.STROKE);
        for (int i = 0; i < n; i++) {
            float x = left + (right - left) * i / (n - 1);
            float y = (top + bottom) * .5f - (bottom - top) * .5f * xyz[3 * i + key] / limit;
            if (i == 0) path.moveTo(x, y);
            else path.lineTo(x, y);
        }
        c.drawPath(path, ink);
    }
}
