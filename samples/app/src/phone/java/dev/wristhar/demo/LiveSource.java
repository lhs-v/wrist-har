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
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

public final class LiveSource implements MessageClient.OnMessageReceivedListener, AutoCloseable {
    private final Handler worker = new Handler(Objects.requireNonNull(Looper.myLooper()));
    private final Context context;
    private final SourceSink sink;
    private final BatchOrder order;
    private final Runnable releasePending = this::drain;
    private MessageClient messages;
    private NodeClient nodes;
    private boolean active, busy;
    private String peer;
    private long session, lastContact;
    private long scheduled = Long.MAX_VALUE;
    private boolean receiving;

    public static String name() { return "연결된 워치"; }
    public static boolean prepare(Activity activity) { return true; }
    public static void resume(Activity activity) {}

    public LiveSource(Context context, SourceSink sink) {
        this.context = context.getApplicationContext();
        this.sink = sink;
        order = new BatchOrder(sink);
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
        worker.removeCallbacks(releasePending);
        scheduled = Long.MAX_VALUE;
        order.clear();
        if (peer == null) return;
        try {
            messages.sendMessage(peer, Wire.STOP, Wire.request(session));
        } catch (RuntimeException ignored) {
            sink.status("워치 요청 종료 대기");
        }
        peer = null;
        session = 0;
        if (receiving) {
            sink.endSession("워치 수신 중단");
            sink.unknownWear();
        }
        receiving = false;
    }

    @Override public void onMessageReceived(MessageEvent event) {
        if (!active || !Wire.SAMPLES.equals(event.getPath()) || !event.getSourceNodeId().equals(peer)) return;
        long now = SystemClock.elapsedRealtime();
        if (order.receive(event.getData(), session, now)) {
            lastContact = now;
            receiving = true;
        }
        schedule();
    }

    private void drain() {
        scheduled = Long.MAX_VALUE;
        if (!active || peer == null) return;
        order.drain(SystemClock.elapsedRealtime());
        schedule();
    }

    private void schedule() {
        long deadline = order.deadline();
        if (deadline == scheduled) return;
        worker.removeCallbacks(releasePending);
        scheduled = deadline;
        if (deadline != Long.MAX_VALUE)
            worker.postDelayed(releasePending, Math.max(0, deadline - SystemClock.elapsedRealtime()));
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
