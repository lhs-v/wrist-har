package dev.wristhar.demo;

import android.app.Activity;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import com.google.android.gms.wearable.MessageClient;
import com.google.android.gms.wearable.MessageEvent;
import com.google.android.gms.wearable.Node;
import com.google.android.gms.wearable.NodeClient;
import com.google.android.gms.wearable.Wearable;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

public final class LiveSource implements MessageClient.OnMessageReceivedListener, AutoCloseable {
    private final Handler worker = new Handler(Objects.requireNonNull(Looper.myLooper()));
    private final Context context;
    private final SourceSink sink;
    private MessageClient messages;
    private NodeClient nodes;
    private boolean active, busy;
    private String peer;
    private long session, lastContact, lastSample;
    private boolean receiving;
    private int wear = -1;

    public static String name() { return "연결된 워치"; }
    public static boolean prepare(Activity activity) { return true; }
    public static void resume(Activity activity) {}

    public LiveSource(Context context, SourceSink sink) {
        this.context = context.getApplicationContext();
        this.sink = sink;
    }

    public void start() {
        if (active) return;
        active = true;
        sink.status("워치에서도 실시간 측정을 시작해 주세요");
        sink.unknownWear();
        connect();
    }

    private void connect() {
        if (!active) return;
        try {
            Wearable.WearableOptions options = new Wearable.WearableOptions.Builder()
                    .setLooper(worker.getLooper()).build();
            messages = Wearable.getMessageClient(context, options);
            nodes = Wearable.getNodeClient(context, options);
            messages.addListener(this).addOnCompleteListener(worker::post, task -> {
                if (!active) return;
                if (task.isSuccessful()) heartbeat();
                else retry();
            });
        } catch (RuntimeException error) {
            retry();
        }
    }

    private void retry() {
        sink.status("워치 연결을 확인해 주세요");
        worker.postDelayed(this::connect, Wire.HEARTBEAT_MS);
    }

    private void heartbeat() {
        if (!active) return;
        worker.postDelayed(this::heartbeat, Wire.HEARTBEAT_MS);
        if (busy) return;
        busy = true;
        try {
            nodes.getConnectedNodes().addOnCompleteListener(worker::post, task -> {
                busy = false;
                if (!active) return;
                if (!task.isSuccessful() || task.getResult().isEmpty()) {
                    detach();
                    sink.status("워치 연결 대기 중");
                    return;
                }
                select(task.getResult());
            });
        } catch (RuntimeException failure) {
            busy = false;
            detach();
            sink.status("워치 연결 재시도");
        }
    }

    private void select(List<Node> connected) {
        List<Node> ordered = new ArrayList<>(connected);
        ordered.sort(Comparator.comparing((Node node) -> !node.isNearby()).thenComparing(Node::getId));
        int current = -1;
        for (int i = 0; i < ordered.size(); ++i) {
            if (ordered.get(i).getId().equals(peer)) current = i;
        }
        long now = SystemClock.elapsedRealtime();
        if (current < 0 || now - lastContact >= Wire.LEASE_MS) {
            detach();
            peer = ordered.get((current + 1) % ordered.size()).getId();
            session = UUID.randomUUID().getMostSignificantBits();
            lastContact = now;
            lastSample = -1;
            sink.status("워치에서도 실시간 측정을 시작해 주세요");
        }
        busy = true;
        try {
            messages.sendMessage(peer, Wire.LEASE, Wire.request(session))
                    .addOnCompleteListener(worker::post, task -> {
                        busy = false;
                        if (active && !task.isSuccessful()) sink.status("워치 신호 대기 중");
                    });
        } catch (RuntimeException failure) {
            busy = false;
            sink.status("워치 연결 재시도");
        }
    }

    private void detach() {
        if (peer == null) return;
        try {
            messages.sendMessage(peer, Wire.STOP, Wire.request(session));
        } catch (RuntimeException ignored) {
            sink.status("워치 요청 종료 대기");
        }
        peer = null;
        session = 0;
        wear = -1;
        if (receiving) {
            sink.reset("워치 수신 중단");
            sink.unknownWear();
        }
        receiving = false;
    }

    @Override public void onMessageReceived(MessageEvent event) {
        if (!active || !Wire.SAMPLES.equals(event.getPath()) || !event.getSourceNodeId().equals(peer)) return;
        ByteBuffer in = Wire.decode(event.getData(), session);
        if (in == null) return;
        int next = in.get();
        if (in.getLong(in.position()) <= lastSample) return;
        lastContact = SystemClock.elapsedRealtime();
        if (!receiving) sink.status("워치에서 수신 중");
        receiving = true;
        if (wear != next) {
            wear = next;
            if (wear == -1) sink.unknownWear();
            else sink.wear(wear == 1);
        }
        while (in.hasRemaining()) {
            lastSample = in.getLong();
            sink.sample(lastSample, in.getLong(), in.getFloat(), in.getFloat(), in.getFloat());
        }
    }

    @Override public void close() {
        active = false;
        worker.removeCallbacksAndMessages(null);
        detach();
        if (messages != null) {
            try {
                messages.removeListener(this);
            } catch (RuntimeException ignored) {
                sink.status("수신 해제 대기");
            }
            messages = null;
        }
    }
}
