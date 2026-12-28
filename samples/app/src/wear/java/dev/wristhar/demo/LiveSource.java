package dev.wristhar.demo;

import android.app.Activity;
import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import com.google.android.gms.wearable.MessageClient;
import com.google.android.gms.wearable.MessageEvent;
import com.google.android.gms.wearable.Wearable;
import java.nio.ByteBuffer;
import java.util.Objects;

public final class LiveSource implements SensorEventListener, MessageClient.OnMessageReceivedListener, AutoCloseable {
    private final Context context;
    private final SourceSink sink;
    private final Handler worker = new Handler(Objects.requireNonNull(Looper.myLooper()));
    private final SensorManager sensors;
    private MessageClient messages;
    private PowerManager.WakeLock lock;
    private boolean active;
    private int wear = -1;
    private long session, until;
    private String peer;
    private ByteBuffer batch;
    private int sending;

    public static String name() { return "워치 가속도"; }
    public static boolean prepare(Activity activity) { return true; }
    public static void resume(Activity activity) {}

    public LiveSource(Context context, SourceSink sink) {
        this.context = context.getApplicationContext();
        this.sink = sink;
        sensors = context.getSystemService(SensorManager.class);
    }

    public void start() {
        if (active) return;
        Sensor acc = sensors == null ? null : sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER, true);
        if (acc == null && sensors != null) acc = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        if (acc == null || !sensors.registerListener(this, acc, 100_000, 0, worker)) {
            sink.status("가속도 센서 사용 불가");
            return;
        }
        active = true;
        sink.status("워치에서 측정 중");
        sink.unknownWear();
        try {
            Sensor off = sensors.getDefaultSensor(Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT);
            if (off != null) sensors.registerListener(this, off, SensorManager.SENSOR_DELAY_NORMAL, worker);
        } catch (RuntimeException ignored) {
            sink.unknownWear();
        }
        if (!acc.isWakeUpSensor()) {
            PowerManager power = context.getSystemService(PowerManager.class);
            if (power != null) {
                lock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "WristHAR:sample");
                lock.setReferenceCounted(false);
                extendLock();
            }
        }
        connect();
    }

    private void extendLock() {
        if (!active || lock == null) return;
        try {
            lock.acquire(60_000L);
            worker.postDelayed(this::extendLock, 45_000L);
        } catch (SecurityException error) {
            sink.status("화면이 꺼지면 센서가 멈출 수 있음");
        }
    }

    private void connect() {
        if (!active) return;
        try {
            Wearable.WearableOptions options = new Wearable.WearableOptions.Builder()
                    .setLooper(worker.getLooper()).build();
            messages = Wearable.getMessageClient(context, options);
            messages.addListener(this).addOnCompleteListener(worker::post, task -> {
                if (active && !task.isSuccessful()) retry();
            });
        } catch (RuntimeException error) {
            retry();
        }
    }

    private void retry() {
        sink.status("워치 측정 중 · 폰 연결 재시도");
        worker.postDelayed(this::connect, 15_000L);
    }

    @Override public void onMessageReceived(MessageEvent event) {
        if (!active) return;
        long now = SystemClock.elapsedRealtime();
        String node = event.getSourceNodeId();
        long id = Wire.session(event.getData());
        if (id == 0) return;
        if (Wire.STOP.equals(event.getPath())) {
            if (id == session && node.equals(peer)) revoke();
        } else if (Wire.LEASE.equals(event.getPath()) && (peer == null || node.equals(peer) || now >= until)) {
            if (id != session || !node.equals(peer) || now >= until) batch = null;
            peer = node;
            session = id;
            until = now + Wire.LEASE_MS;
        }
    }

    private void revoke() {
        batch = null;
        peer = null;
        session = until = 0;
    }

    @Override public void onSensorChanged(SensorEvent event) {
        if (!active) return;
        if (event.sensor.getType() == Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT) {
            int next = event.values[0] > .5f ? 1 : 0;
            if (next != wear) {
                batch = null;
                wear = next;
                sink.wear(wear == 1);
            }
            return;
        }
        long ns = event.timestamp;
        long wall = System.currentTimeMillis() - (SystemClock.elapsedRealtimeNanos() - ns) / 1_000_000L;
        float x = event.values[0], y = event.values[1], z = event.values[2];
        sink.sample(ns, wall, x, y, z);
        if (peer == null) return;
        if (SystemClock.elapsedRealtime() >= until) {
            revoke();
            return;
        }
        if (batch == null) batch = Wire.encode(session, wear);
        batch.putLong(ns).putLong(wall).putFloat(x).putFloat(y).putFloat(z);
        if (batch.hasRemaining()) return;
        byte[] bytes = batch.array();
        batch = null;
        if (sending >= 2) return;
        sending++;
        try {
            messages.sendMessage(peer, Wire.SAMPLES, bytes).addOnCompleteListener(worker::post, task -> sending--);
        } catch (RuntimeException failure) {
            sending--;
            revoke();
        }
    }

    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    @Override public void close() {
        active = false;
        worker.removeCallbacksAndMessages(null);
        revoke();
        if (sensors != null) sensors.unregisterListener(this);
        if (lock != null && lock.isHeld()) lock.release();
        lock = null;
        if (messages != null) {
            try {
                messages.removeListener(this);
            } catch (RuntimeException ignored) {
                sink.status("폰 연결 해제 대기");
            }
            messages = null;
        }
    }
}
