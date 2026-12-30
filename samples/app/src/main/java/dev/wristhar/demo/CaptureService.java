package dev.wristhar.demo;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.SystemClock;
import android.util.Log;
import dev.wristhar.sdk.AndroidModels;
import dev.wristhar.sdk.WristRecognizer;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

public final class CaptureService extends Service implements SourceSink {
    private static final String CHANNEL = "tracking";
    private static final String[] POSTURE = {"보류", "서기", "앉기", "눕기"};
    private static final String[] MOVEMENT = {"보류", "비이동", "걷기", "기타 이동"};
    private static final String[] EVENT = {"", "앉기", "일어서기", "눕기", "누웠다 일어나기"};
    private final HandlerThread worker = new HandlerThread("wrist-stream");
    private final AtomicInteger waiting = new AtomicInteger();
    private final AtomicBoolean overflow = new AtomicBoolean();
    private final DeliveryState delivery = new DeliveryState();
    private final List<Frame> frames = new ArrayList<>();
    private final float[] plot = new float[150];
    private Handler loop;
    private LiveSource live;
    private WristRecognizer model;
    private Journal log;
    private BufferedReader fixture;
    private volatile boolean closing;
    private boolean started, replay, awaitingFrame = true, boundaryPending;
    private int previousPose = WristRecognizer.UNKNOWN;
    private float previousScore;
    private float loggedPrior;
    private long priorTime;
    private long earliestLabel = Long.MAX_VALUE;
    private Boolean worn;
    private String status = "입력 대기", label = "";
    private long lastDelivery, lastSample = -1, published, sinceNs, count, nextTick, anchorMs;
    private int size, gaps;
    private float hz;

    @Override public void onCreate() {
        super.onCreate();
        worker.start();
        loop = new Handler(worker.getLooper());
    }

    @Override public int onStartCommand(Intent command, int flags, int id) {
        if (command == null || "stop".equals(command.getAction())) {
            stopSelf();
        } else if ("label".equals(command.getAction())) {
            if (started) submit(() -> saveLabel(command));
            else stopSelf();
        } else if (!started) {
            started = true;
            replay = command.getBooleanExtra("replay", false);
            foreground();
            submit(this::startCapture);
        }
        return START_NOT_STICKY;
    }

    private void foreground() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "센서 분석", NotificationManager.IMPORTANCE_LOW));
        PendingIntent show = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent end = PendingIntent.getService(this, 1, new Intent(this, CaptureService.class)
                .setAction("stop"), PendingIntent.FLAG_IMMUTABLE);
        Notification note = new Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle("Wrist HAR").setContentText(replay ? "합성 신호 재생 중" : "손목 움직임 분석 중")
                .setOngoing(true).setContentIntent(show)
                .addAction(new Notification.Action.Builder(null, "중지", end).build()).build();
        startForeground(21, note);
    }

    private void startCapture() {
        status = "모델 준비 중";
        publish();
        try {
            model = AndroidModels.open(this);
            log = new Journal(getFilesDir(), replay);
            status = "첫 입력 대기";
            if (replay) {
                fixture = new BufferedReader(new InputStreamReader(getAssets().open("replay/samples.csv"), StandardCharsets.UTF_8));
                fixture.readLine();
                nextTick = SystemClock.uptimeMillis();
                anchorMs = System.currentTimeMillis() - 1000;
                loop.post(this::tick);
            } else {
                live = new LiveSource(this, this);
                live.start();
                loop.postDelayed(this::checkAge, 1000);
            }
            publish();
        } catch (Exception failure) {
            fail(failure);
        }
    }

    private void fail(Exception failure) {
        status = "오류 · " + failure.getClass().getSimpleName();
        Log.e("WristHAR", status, failure);
        stopSelf();
    }

    private void tick() {
        if (closing) return;
        try {
            String row = fixture.readLine();
            if (row == null) {
                status = "재생 완료";
                stopSelf();
                return;
            }
            String[] parts = row.split(",");
            long ns = Long.parseLong(parts[0]);
            accept(ns, anchorMs + ns / 1_000_000, Float.parseFloat(parts[1]),
                    Float.parseFloat(parts[2]), Float.parseFloat(parts[3]));
            nextTick += 100;
            loop.postAtTime(this::tick, Math.max(SystemClock.uptimeMillis() + 1, nextTick));
        } catch (Exception failure) { fail(failure); }
    }

    private void checkAge() {
        if (closing) return;
        if (lastSample >= 0 && delivery.timeout(SystemClock.elapsedRealtime() - lastDelivery)) {
            status = "입력 지연 · 다음 판정 대기";
            diagnostic("delayed", status, -1);
            publish();
        }
        if (loggedPrior > 0) updatePrior(System.currentTimeMillis());
        loop.postDelayed(this::checkAge, 1000);
    }

    private void submit(Runnable action) {
        if (closing) return;
        if (Thread.currentThread() == worker) {
            try { action.run(); }
            catch (RuntimeException failure) { fail(failure); }
            return;
        }
        if (waiting.incrementAndGet() > 256) {
            waiting.decrementAndGet();
            overflow.set(true);
            return;
        }
        if (!loop.post(() -> {
            try {
                if (closing) return;
                if (overflow.getAndSet(false) && model != null) interrupt("처리 지연 · 다시 수집 중", -1);
                action.run();
            } catch (RuntimeException ex) { fail(ex); }
            finally { waiting.decrementAndGet(); }
        })) waiting.decrementAndGet();
    }

    @Override public void sample(long timeNs, long epochMs, float x, float y, float z) {
        submit(() -> accept(timeNs, epochMs, x, y, z));
    }

    @Override public void samples(long[] times, float[] values, int length, long anchorNs, long anchorMs) {
        if (length < 1 || length > 64 || length > times.length || length * 3 > values.length)
            throw new IllegalArgumentException("Invalid batch size");
        long[] copy = Arrays.copyOf(times, length);
        float[] axes = Arrays.copyOf(values, length * 3);
        submit(() -> {
            for (int i = 0; i < length && !closing; i++) {
                accept(copy[i], anchorMs - (anchorNs - copy[i]) / 1_000_000L,
                        axes[3 * i], axes[3 * i + 1], axes[3 * i + 2]);
            }
        });
    }

    @Override public void notice(String reason, long referenceNs) {
        submit(() -> diagnostic("notice", reason, referenceNs));
    }

    private void accept(long ns, long ms, float x, float y, float z) {
        if (Boolean.FALSE.equals(worn) || ns <= lastSample || ns < 0) return;
        if (!Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(z)
                || Math.max(Math.abs(x), Math.max(Math.abs(y), Math.abs(z))) > 5000) {
            endSegment("범위 밖 입력", true);
            return;
        }
        boolean gap = lastSample >= 0 && ns - lastSample > WristRecognizer.MAX_GAP_NS;
        if (gap && !boundaryPending) interrupt("입력 공백 · 다시 수집 중", ns);
        if (gap) {
            if (ns - lastSample > WristRecognizer.HISTORY_GAP_NS) previousPose = WristRecognizer.UNKNOWN;
            size = 0;
            hz = 0;
        } else if (lastSample >= 0) {
            float current = 1e9f / (ns - lastSample);
            hz = hz == 0 ? current : hz * .9f + current * .1f;
        }
        lastSample = ns;
        boundaryPending = false;
        lastDelivery = SystemClock.elapsedRealtime();
        count++;
        if (size == 150) {
            System.arraycopy(plot, 3, plot, 0, 147);
            size -= 3;
        }
        plot[size++] = x;
        plot[size++] = y;
        plot[size++] = z;
        long before = System.nanoTime();
        WristRecognizer.Result r = model.addSample(ns, x, y, z);
        if (r != null) {
            float cost = (System.nanoTime() - before) * 1e-6f;
            long wall = ms - (ns - r.timeNs) / 1_000_000;
            long completedMs = System.currentTimeMillis();
            if (!replay && delivery.onDecision(completedMs - wall))
                diagnostic(delivery.stale() ? "delayed" : "resumed", "판정 시각 확인", r.timeNs);
            String pose = POSTURE[1 + r.pose], movement = MOVEMENT[1 + r.movement];
            Frame prev = r.gapNs > 0 || (awaitingFrame && !r.interrupted) || frames.isEmpty()
                    ? null : frames.get(frames.size()-1);
            previousPose = r.pose;
            previousScore = r.pose >= 0 ? r.scores[r.pose] : 0;
            awaitingFrame = false;
            if (prev == null || !prev.pose.equals(pose) || !prev.movement.equals(movement)) sinceNs = r.timeNs;
            WristRecognizer.Event last = r.events.isEmpty() ? null : r.events.get(r.events.size()-1);
            Frame frame = new Frame(wall, (r.timeNs - sinceNs)/1_000_000,
                    last == null ? 0 : wall - (r.timeNs - last.timeNs)/1_000_000,
                    pose, movement, last == null ? "" : EVENT[last.code], r.triggered, r.probabilities,
                    r.deltaG, cost, last == null ? 0 : last.confidence, completedMs);
            if (!frames.isEmpty() && wall <= frames.get(frames.size()-1).timeMs) {
                frames.clear();
                earliestLabel = Long.MAX_VALUE;
            }
            if (earliestLabel == Long.MAX_VALUE) earliestLabel = wall;
            while (!frames.isEmpty() && (frames.size() >= 240 || wall - frames.get(0).timeMs >= 60_000))
                frames.remove(0);
            frames.add(frame);
            status = replay ? "합성 신호 재생 중" : delivery.stale() ? "이전 표본 처리 중" : "실시간 분석 중";
            try { log.record(frame, r, gaps, worn, hz); }
            catch (IOException ex) { fail(ex); }
        } else if (awaitingFrame) status = frames.isEmpty() ? "첫 5초 수집 중" : "입력 재개 · 새 판정 대기";
        if (r != null || lastDelivery - published >= 400) publish();
    }

    @Override public void wear(boolean value) { submit(() -> setWear(value)); }
    @Override public void unknownWear() { submit(() -> setWear(null)); }
    private void setWear(Boolean value) {
        if (java.util.Objects.equals(worn, value)) return;
        Boolean old = worn;
        worn = value;
        model.setWorn(value);
        if (Boolean.FALSE.equals(value) || Boolean.FALSE.equals(old))
            endSegment(Boolean.FALSE.equals(value) ? "워치 미착용" : "입력 대기", false);
        else publish();
    }
    @Override public void status(String value) { submit(() -> { status = value; publish(); }); }
    @Override public void interrupt(String reason) { submit(() -> interrupt(reason, -1)); }
    @Override public void reset(String reason) { submit(() -> endSegment(reason, true)); }

    private void diagnostic(String type, String reason, long next) {
        long delay = lastSample < 0 ? -1 : SystemClock.elapsedRealtime() - lastDelivery;
        try { log.diagnostic(System.currentTimeMillis(), type, reason, lastSample, next, delay, gaps); }
        catch (IOException ex) { fail(ex); }
    }

    private void interrupt(String reason, long next) {
        if (!boundaryPending && lastSample >= 0) {
            ++gaps;
            diagnostic("interrupt", reason, next);
        }
        boundaryPending = true;
        earliestLabel = Long.MAX_VALUE;
        awaitingFrame = true;
        model.interrupt();
        status = reason;
        publish();
    }

    private void endSegment(String reason, boolean gap) {
        if (gap && lastSample >= 0 && !boundaryPending) gaps++;
        if (lastSample >= 0 || !gap) diagnostic(gap ? "reset" : "wear", reason, -1);
        delivery.reset();
        boundaryPending = false;
        lastSample = -1;
        hz = 0;
        size = 0;
        awaitingFrame = true;
        previousPose = WristRecognizer.UNKNOWN;
        previousScore = 0;
        earliestLabel = Long.MAX_VALUE;
        model.reset();
        status = reason;
        publish();
    }

    private void saveLabel(Intent i) {
        if (delivery.stale() || awaitingFrame) return;
        long when = i.getLongExtra("when", 0);
        if (when < earliestLabel || !replay && System.currentTimeMillis() - when > 8000) return;
        for (Frame f : frames) if (f.timeMs == when) {
            try {
                String value = i.getStringExtra("value");
                log.response(when, i.getLongExtra("response", 0), value);
                label = value;
                publish();
            } catch (IOException ex) { fail(ex); }
            break;
        }
    }

    private void publish() {
        if (closing) return;
        published = SystemClock.elapsedRealtime();
        if (!replay && log != null) updatePrior(System.currentTimeMillis());
        Demo.latest = view(true);
    }

    private void updatePrior(long now) {
        Frame last = frames.isEmpty() ? null : frames.get(frames.size()-1);
        float value = last != null && (awaitingFrame || delivery.stale())
                ? WristRecognizer.carryReliability(previousPose, previousScore, now - last.timeMs) : 0;
        if (value < WristRecognizer.MIN_CARRY) value = 0;
        if (value == loggedPrior && (value == 0 || priorTime == last.timeMs)) return;
        if (value > 0) priorTime = last.timeMs;
        loggedPrior = value;
        try { log.prior(now, priorTime, value == 0 ? WristRecognizer.UNKNOWN : previousPose, value); }
        catch (IOException ex) { fail(ex); }
    }

    private Snapshot view(boolean running) {
        boolean recent = running && lastSample >= 0 && !boundaryPending && !delivery.stale()
                && SystemClock.elapsedRealtime() - lastDelivery <= 7000;
        return new Snapshot(running, replay, worn != null, Boolean.TRUE.equals(worn), status,
                replay ? "합성 신호" : LiveSource.name(), label, recent ? hz : 0f, gaps, count,
                Arrays.copyOf(plot, recent || replay ? size : 0), frames,
                !replay && (awaitingFrame || delivery.stale()), recent, previousPose, previousScore);
    }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public void onDestroy() {
        closing = true;
        stopForeground(STOP_FOREGROUND_REMOVE);
        loop.removeCallbacksAndMessages(null);
        Snapshot prior = Demo.latest;
        loop.post(() -> {
            try {
                if (loggedPrior > 0) {
                    previousPose = WristRecognizer.UNKNOWN;
                    updatePrior(System.currentTimeMillis());
                }
                if (live != null) live.close();
            } finally {
                try {
                    if (model != null) model.close();
                    if (fixture != null) fixture.close();
                } catch (Exception e) { Log.e("WristHAR", "Shutdown", e); }
                finally {
                    if (!status.startsWith("오류") && !status.equals("재생 완료")) status = "중지됨";
                    if (Demo.latest == prior) Demo.latest = view(false);
                    worker.quitSafely();
                }
            }
        });
        super.onDestroy();
    }
}
