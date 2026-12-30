package dev.wristhar.demo;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
import static dev.wristhar.demo.MotionIcon.*;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import dev.wristhar.sdk.WristRecognizer;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

final class Dashboard {
    interface LabelAction {
        boolean record(String action, long timeMs);
    }

    private static final long STALE = 8_000;
    final ScrollView screen;
    private final Context context;
    private final boolean round;
    private final float unit;
    private final LabelAction record;
    private final List<ChartView> charts = new ArrayList<>(4);
    private final List<Button> choices = new ArrayList<>(10);
    private final SimpleDateFormat clock = new SimpleDateFormat("HH:mm:ss", Locale.KOREA);
    private final String liveName;
    private LinearLayout startGroup, hero, labels, details, quality, welcome, plots;
    private TextView heading, source, received, held, event, target, saved, labelHint;
    private TextView poseText, moveText, condition, latency, rates, status, wear;
    private TextView transitions, inputDetail;
    private MotionIcon poseIcon, movementIcon;
    private final TextView[] scoreLabels = new TextView[6];
    private Button stop, confirm;
    private Frame shown;
    private long labelled;
    private boolean inSession, acceptsLabels;

    Dashboard(Context context, boolean watch, Consumer<Boolean> start, Runnable halt, LabelAction record) {
        this.context = context;
        this.round = watch;
        this.record = record;
        unit = context.getResources().getDisplayMetrics().density;
        liveName = Demo.liveName();
        screen = new ScrollView(context);
        screen.setFillViewport(true);
        screen.setBackgroundColor(round ? 0xff000000 : BACKGROUND);
        screen.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        int width = context.getResources().getConfiguration().screenWidthDp;
        int side = dp(round ? Math.max(12, width * .09f) : 16);
        int top = dp(round ? width * (width < 194 ? .06f : .08f) : 20);
        root.setPadding(side, top, side, dp(round ? width * .32f : 32));
        screen.addView(root, new FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        if (watch) {
            heading = text(root, "손목 상태", 14, MINT, true, 0);
            source = text(root, "", 12, SUBTLE, false, 2);
        } else {
            LinearLayout titleRow = layout(root, true, 0);
            heading = text(titleRow, "손목 상태", 26, INK, true, 0);
            source = text(titleRow, "", 14, MINT, true, 0);
            source.setGravity(Gravity.END);
        }
        startGroup = layout(root, !watch && width >= 340, watch ? 6 : 16);
        button(startGroup, "실시간 시작", true, () -> start.accept(false));
        button(startGroup, "예시 재생", false, () -> start.accept(true));
        status = text(root, "", watch ? 12 : 14, SUBTLE, false, watch ? 2 : 12);
        if (!watch) buildIntro(root);
        boolean split = !watch && width >= 730;
        LinearLayout columns = layout(root, split, 0);
        columns.setGravity(Gravity.TOP);
        LinearLayout left = layout(columns, false, 0);
        LinearLayout right = left;
        if (split) {
            right = layout(columns, false, 0);
            ((LinearLayout.LayoutParams) right.getLayoutParams()).setMarginStart(dp(16));
        }
        buildHero(left);
        LinearLayout actions = round ? left : layout(left, true, 2);
        confirm = button(actions, "판정 맞음", true, () -> {
            if (shown != null) submit(shown.pose + "+" + shown.movement);
        });
        if (round) {
            LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) confirm.getLayoutParams();
            params.gravity = Gravity.CENTER;
            params.width = dp(Math.max(98, width * .56f));
        }
        choices.add(confirm);
        if (!watch) {
            stop = button(actions, "기록 중지", false, halt);
            details = layout(right, false, 0);
            buildTimeline(details);
        }
        buildLabelPanel(left);
        if (watch) stop = button(left, "기록 중지", false, halt);
        quality = panel(left, 12);
        if (watch) inputDetail = text(quality, "", 12, INK, true, 0);
        else text(quality, "수신과 추론", 18, INK, true, 0);
        wear = text(quality, "", watch ? 12 : 14, SUBTLE, false, watch ? 0 : 8);
        rates = text(quality, "", watch ? 12 : 14, INK, false, 6);
        latency = text(quality, "", watch ? 12 : 14, INK, false, 6);
        condition = text(quality, "", watch ? 12 : 14, AMBER, true, 6);
        if (!watch) {
            plots = layout(right, false, 0);
            buildPlots(plots);
        }
    }

    private void buildIntro(LinearLayout section) {
        welcome = panel(section, 16);
        text(welcome, "자세와 이동을 따로 읽어요", 19, INK, true, 0);
        LinearLayout examples = layout(welcome, true, 16);
        for (String label : new String[] { "앉기", "서기", "걷기" }) {
            LinearLayout item = layout(examples, false, 0);
            icon(item).show(label);
            text(item, label, 15, INK, true, 6).setGravity(Gravity.CENTER);
        }
        text(welcome, "실시간 시작", 15, MINT, true, 24);
        text(welcome, "워치 가속도 5초로 2.5초마다 상태를 갱신해요.", 15, INK, false, 5);
        text(welcome, "예시 재생", 15, BLUE, true, 18);
        text(welcome, "기기 연결 없이 합성 표본으로 같은 모델을 실행해요.", 15, INK, false, 5);
    }

    private void buildHero(LinearLayout section) {
        hero = round ? layout(section, false, 2) : panel(section, 12);
        if (round) source.setGravity(Gravity.CENTER);
        received = text(hero, "", round ? 12 : 14, SUBTLE, false, 0);
        LinearLayout figures = layout(hero, true, round ? 2 : 10);
        LinearLayout posture = layout(figures, false, 0);
        LinearLayout motion = layout(figures, false, 0);
        if (!round) {
            text(posture, "자세", 14, SUBTLE, true, 0).setGravity(Gravity.CENTER);
            text(motion, "이동", 14, SUBTLE, true, 0).setGravity(Gravity.CENTER);
        }
        poseIcon = icon(posture);
        movementIcon = icon(motion);
        poseText = text(posture, "", round ? 15 : 22, INK, true, 1);
        moveText = text(motion, "", round ? 15 : 22, INK, true, 1);
        poseText.setGravity(Gravity.CENTER);
        moveText.setGravity(Gravity.CENTER);
        held = text(hero, "", round ? 12 : 14, INK, false, round ? 2 : 12);
        event = text(hero, "", round ? 12 : 15, AMBER, true, round ? 2 : 7);
    }

    private void buildLabelPanel(LinearLayout section) {
        labels = panel(section, round ? 20 : 12);
        target = text(labels, "", round ? 13 : 17, INK, true, 0);
        if (!round) labelHint = text(labels, "", 13, SUBTLE, false, 4);
        saved = text(labels, "", round ? 12 : 14, MINT, true, 4);
        text(labels, "자세와 이동", round ? 12 : 14, SUBTLE, true, 8);
        options("서기", "앉기", "눕기", "비이동", "걷기", "기타 이동");
        text(labels, "방금 한 동작", round ? 12 : 14, SUBTLE, true, 10);
        options("일어서기", "앉는 중", "눕는 중", "누워서 일어남");
    }

    private void submit(String action) {
        Frame selected = shown;
        if (!acceptsLabels || selected == null || System.currentTimeMillis() - selected.timeMs > STALE) return;
        if (selected.timeMs != labelled && record.record(action, selected.timeMs)) {
            labelled = selected.timeMs;
            if (confirm.getVisibility() == View.VISIBLE) write(confirm, "기록함");
            for (Button b : choices) b.setEnabled(false);
        }
    }

    private void options(String... actions) {
        int count = round ? 2 : actions.length == 6 ? 3 : 2;
        LinearLayout row = labels;
        for (int i = 0; i < actions.length; i++) {
            if (i % count == 0) row = layout(labels, true, 0);
            String value = actions[i];
            choices.add(button(row, value, false, () -> submit(value)));
        }
    }

    private void buildTimeline(LinearLayout section) {
        LinearLayout timeline = panel(section, 12);
        text(timeline, "최근 1분", 18, INK, true, 0);
        plot(timeline, ChartView.Trace.ACTIVITY, 134);
        text(timeline, "빈칸은 판정 없음 · 주황 원은 검출기 실행 · 흰 삼각형은 검출 시각", 13, SUBTLE, false, 8);
        transitions = text(timeline, "", 14, INK, false, 10);
    }

    private void buildPlots(LinearLayout section) {
        LinearLayout wave = panel(section, 12);
        text(wave, "손목 가속도", 18, INK, true, 0);
        text(wave, "최근 50개 입력 표본 · m/s²", 13, SUBTLE, false, 5);
        LinearLayout legend = layout(wave, true, 8);
        text(legend, "X축", 14, BLUE, true, 0);
        text(legend, "Y축", 14, MINT, true, 0);
        text(legend, "Z축", 14, PURPLE, true, 0);
        plot(wave, ChartView.Trace.ACCELERATION, 130);
        LinearLayout scores = panel(section, 12);
        text(scores, "필터 적용 전 확률", 18, INK, true, 0);
        text(scores, "최근 1분 · 현재 판정에는 이전 상태도 반영돼요", 13, SUBTLE, false, 5);
        for (int i = 0; i < 2; i++) {
            LinearLayout series = layout(scores, true, 14);
            for (int k = 0; k < 3; k++) {
                int color = k == 0 ? BLUE : k == 1 ? MINT : PURPLE;
                scoreLabels[3 * i + k] = text(series, "", 13, color, true, 0);
            }
            plot(scores, i == 0 ? ChartView.Trace.POSE : ChartView.Trace.MOVEMENT, 110);
        }
    }

    private void plot(LinearLayout parent, ChartView.Trace trace, int height) {
        ChartView chart = new ChartView(context, trace);
        add(parent, chart, dp(height), 8);
        charts.add(chart);
    }

    private MotionIcon icon(LinearLayout parent) {
        MotionIcon icon = new MotionIcon(context);
        int watchSize = context.getResources().getConfiguration().screenWidthDp < 194 ? 27 : 31;
        add(parent, icon, dp(round ? watchSize : 60), round ? 0 : 5);
        return icon;
    }

    private int dp(float value) {
        return Math.round(unit * value);
    }

    private LinearLayout panel(LinearLayout parent, int top) {
        LinearLayout panel = layout(parent, false, top);
        int x = dp(round ? 3 : 16);
        int y = dp(round ? 10 : 16);
        panel.setPadding(x, y, x, y);
        panel.setBackground(shape(PANEL, round ? 18 : 21));
        return panel;
    }

    private LinearLayout layout(LinearLayout parent, boolean horizontal, int top) {
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(horizontal ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setBaselineAligned(false);
        add(parent, box, WRAP_CONTENT, top);
        return box;
    }

    private void add(LinearLayout parent, View view, int height, int top) {
        boolean horizontal = parent.getOrientation() == LinearLayout.HORIZONTAL;
        LinearLayout.LayoutParams params = horizontal
                ? new LinearLayout.LayoutParams(0, height, 1)
                : new LinearLayout.LayoutParams(MATCH_PARENT, height);
        params.topMargin = dp(top);
        if (horizontal && top > 0) params.gravity = Gravity.TOP;
        if (horizontal && parent.getChildCount() > 0) params.setMarginStart(dp(round ? 4 : 7));
        parent.addView(view, params);
    }

    private TextView text(LinearLayout box, String s, int size, int color, boolean bold, int top) {
        TextView view = new TextView(context);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setIncludeFontPadding(false);
        view.setText(s);
        view.setGravity(round ? Gravity.CENTER : Gravity.START);
        if (bold) view.setTypeface(Typeface.DEFAULT_BOLD);
        add(box, view, WRAP_CONTENT, top);
        return view;
    }

    private GradientDrawable shape(int fill, int radius) {
        GradientDrawable background = new GradientDrawable();
        background.setCornerRadius(dp(radius));
        background.setColor(fill);
        return background;
    }

    private Button button(LinearLayout box, String name, boolean primary, Runnable click) {
        Button button = new Button(context);
        button.setStateListAnimator(null);
        button.setElevation(0);
        button.setText(name);
        button.setAllCaps(false);
        button.setTextSize(round ? 12 : 15);
        button.setTextColor(primary ? BACKGROUND : INK);
        button.setTypeface(Typeface.DEFAULT_BOLD);
        button.setIncludeFontPadding(false);
        button.setPadding(dp(round ? 3 : 6), dp(6), dp(round ? 3 : 6), dp(6));
        button.setMinHeight(dp(48));
        button.setMinimumHeight(dp(48));
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x408ab9ff),
                shape(primary ? MINT : INSET, round ? 24 : 15), null));
        button.setOnClickListener(v -> click.run());
        add(box, button, WRAP_CONTENT, round ? 4 : 7);
        return button;
    }

    private void write(TextView item, String value) {
        if (!value.contentEquals(item.getText())) item.setText(value);
        item.setVisibility(value.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private String time(long value) {
        return clock.format(new Date(value));
    }

    private static String elapsed(long durationMs) {
        long seconds = Math.max(0, durationMs / 1000);
        if (seconds < 60) return seconds + "초";
        return seconds / 60 + "분 " + seconds % 60 + "초";
    }

    private static String wearStatus(Snapshot data) {
        if (data.replay) return "예시 입력";
        if (data.wornKnown) return data.worn ? "착용 중" : "미착용";
        if (!data.running) return "수집 종료";
        return (data.recentInput ? "가속도 수신 중" : "가속도 수신 대기") + " · 착용 미확인";
    }

    private String decisionTime(boolean replay, boolean stale, long now) {
        String at = time(shown.timeMs);
        if (stale) return "마지막 판정  " + at + (replay ? "" : "  ·  " + elapsed(now - shown.timeMs) + " 전");
        if (round) return at + "  ·  " + elapsed(shown.durationMs) + " 유지";
        if (replay) return "판정  " + at;
        long delay = Math.max(0, shown.completedMs - shown.timeMs);
        return "측정  " + at + String.format(Locale.KOREA, "  ·  판정까지 %.1f초", delay / 1000.0);
    }

    private void updateEvents(List<Frame> frames, long end) {
        StringBuilder items = new StringBuilder();
        long previous = 0;
        int visible = 0;
        String latest = "";
        for (int i = frames.size() - 1; i >= 0; i--) {
            Frame f = frames.get(i);
            if (f.timeMs <= end - 60_000) break;
            if (f.eventMs <= end - 60_000) continue;
            if (f.eventMs <= 0 || f.eventMs == previous || f.event.isEmpty()) continue;
            if (latest.isEmpty()) latest = time(f.eventMs) + "  " + f.event;
            if (visible++ < 3) {
                if (items.length() > 0) items.append('\n');
                items.append(time(f.eventMs)).append("   ").append(f.event)
                        .append("   ").append(String.format(Locale.KOREA, "%.1f%%", f.eventScore * 100));
            }
            previous = f.eventMs;
            if (round || visible >= 3) break;
        }
        write(event, latest.isEmpty() ? "최근 전환 없음" : (round ? "" : "최근 전환   ") + latest);
        event.setTextColor(latest.isEmpty() ? SUBTLE : AMBER);
        if (!round) write(transitions, items.toString());
    }

    void update(Snapshot data) {
        Frame newest = data.frames.isEmpty() ? null : data.frames.get(data.frames.size() - 1);
        if (!inSession && data.running) labelled = 0;
        inSession = data.running;
        long now = System.currentTimeMillis();
        boolean stale = data.historical || !data.running || (data.wornKnown && !data.worn)
                || (newest != null && now - newest.timeMs > STALE);
        if (acceptsLabels && newest != null && !stale) {
            for (Button b : choices) if (b.isPressed()) return;
        }
        shown = newest;
        acceptsLabels = shown != null && !stale;
        startGroup.setVisibility(data.running ? View.GONE : View.VISIBLE);
        stop.setVisibility(data.running ? View.VISIBLE : View.GONE);
        hero.setVisibility(shown == null ? View.GONE : View.VISIBLE);
        boolean canConfirm = acceptsLabels && !shown.pose.equals("보류") && !shown.movement.equals("보류");
        write(confirm, canConfirm ? labelled == shown.timeMs ? "기록함" : "판정 맞음" : "");
        labels.setVisibility(shown == null || !data.running ? View.GONE : View.VISIBLE);
        quality.setVisibility(data.running || shown != null ? View.VISIBLE : View.GONE);
        if (!round) {
            write(labelHint, stale ? "새 판정이 도착하면 다시 기록할 수 있어요" : "누르면 표시된 판정에 한 번 기록해요");
            welcome.setVisibility(data.running || shown != null ? View.GONE : View.VISIBLE);
            details.setVisibility(data.running || shown != null ? View.VISIBLE : View.GONE);
            plots.setVisibility(details.getVisibility());
            for (ChartView chart : charts) chart.update(data, now);
        }
        String origin = data.replay && (data.running || newest != null) ? "예시 재생" : data.running ? data.source : liveName;
        write(heading, round && data.running ? (data.replay ? "예시 재생" : "실시간") : "손목 상태");
        write(source, round && data.running ? "" : origin);
        boolean compact = round && data.running && !stale && shown != null;
        write(status, compact ? "" : data.status);
        if (round) write(inputDetail, compact ? data.status : "");
        write(wear, wearStatus(data));
        write(rates, String.format(Locale.KOREA, "%.1f Hz  ·  %,d개  ·  공백 %d회", data.hz, data.samples, data.gaps));
        if (shown == null) {
            write(latency, "");
            write(condition, "");
            if (!round) {
                write(transitions, "");
                for (TextView v : scoreLabels) write(v, "");
            }
            return;
        }
        String at = time(shown.timeMs);
        float reliability = data.historical ? data.priorReliability(now) : 0;
        boolean carry = reliability >= WristRecognizer.MIN_CARRY;
        String previous = "이전 자세 추정 · " + elapsed(now - shown.timeMs) + " 전";
        write(received, carry ? previous : decisionTime(data.replay, stale, now));
        received.setTextColor(stale ? AMBER : SUBTLE);
        boolean waiting = stale && data.running && !data.replay;
        String posture = waiting && !carry ? "보류" : shown.pose;
        String movement = waiting ? "보류" : shown.movement;
        poseIcon.show(posture);
        movementIcon.show(movement);
        write(poseText, carry ? posture + " 추정" : posture);
        write(moveText, waiting ? "대기" : movement);
        write(held, round ? "" : waiting ? "마지막 판정  " + at + "  ·  " + shown.pose + " / " + shown.movement
                : (stale ? "당시 유지 시간  " : "유지  ") + elapsed(shown.durationMs));
        updateEvents(data.frames, data.timelineEnd(now));
        write(target, (stale ? "지난 판정  " : "직접 확인  ") + at);
        String s = data.lastLabel;
        write(saved, labelled == shown.timeMs ? "이 구간 기록함" : s.isEmpty() ? "" : "기록  " + s);
        for (Button b : choices) {
            b.setEnabled(acceptsLabels && shown.timeMs != labelled);
            b.setAlpha(b.isEnabled() ? 1f : .6f);
        }
        write(latency, String.format(Locale.KOREA, (waiting ? "직전 " : "") + "모델 추론 %.2f ms", shown.inferenceMs));
        String gate = shown.triggered ? "검출기 실행" : "검출기 생략";
        write(condition, waiting ? "" : String.format(Locale.KOREA, "Δa %.3f g · %s", shown.deltaG, gate));
        if (!round) {
            String[] names = { "서기", "앉기", "눕기", "비이동", "걷기", "기타 이동" };
            for (int i = 0; i < names.length; i++) {
                write(scoreLabels[i], waiting ? "" : names[i] + " " + Math.round(100 * shown.probs[i]) + "%");
            }
        }
    }
}
