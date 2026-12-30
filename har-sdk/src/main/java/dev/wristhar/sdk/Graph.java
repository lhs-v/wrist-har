package dev.wristhar.sdk;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.LinkedHashMap;
import java.util.Map;

final class Graph implements AutoCloseable {
    private final OrtEnvironment env = OrtEnvironment.getEnvironment();
    private final Map<String, OnnxTensor> inputs = new LinkedHashMap<>(), outputs = new LinkedHashMap<>();
    private final Map<String, FloatBuffer> buffers = new LinkedHashMap<>();
    private final OrtSession session;

    Graph(byte[] data, boolean state) throws OrtException {
        try (OrtSession.SessionOptions opts = new OrtSession.SessionOptions()) {
            opts.setIntraOpNumThreads(1);
            opts.setInterOpNumThreads(1);
            session = env.createSession(data, opts);
        }
        try {
            port(inputs, "wave", 1, state ? 70 : 50, 15);
            if (state) {
                port(inputs, "acc", 1, 50, 3);
                port(inputs, "history", 1, 47, 30);
                if (session.getInputNames().contains("history_mask")) port(inputs, "history_mask", 1, 47, 1);
                port(inputs, "filled", 1);
                port(inputs, "fresh", 1);
                port(inputs, "phase", 1);
                port(outputs, "token", 1, 30);
                port(outputs, "probs", 1, 13);
            } else {
                port(outputs, "probs", 1, 50, 5);
            }
            if (!session.getInputNames().equals(inputs.keySet()) || !session.getOutputNames().equals(outputs.keySet()))
                throw new IllegalArgumentException("Unexpected graph signature");
        } catch (RuntimeException | OrtException ex) {
            close();
            throw ex;
        }
    }

    private void port(Map<String, OnnxTensor> ports, String key, long... dimensions) throws OrtException {
        int count = 1;
        for (long d : dimensions) count *= (int)d;
        FloatBuffer b = ByteBuffer.allocateDirect(4 * count).order(ByteOrder.nativeOrder()).asFloatBuffer();
        buffers.put(key, b);
        ports.put(key, OnnxTensor.createTensor(env, b, dimensions));
    }

    boolean supportsMask() { return inputs.containsKey("history_mask"); }

    void put(String key, float[] data, int start) {
        FloatBuffer b = buffers.get(key);
        b.rewind();
        b.put(data, start, b.capacity());
        b.rewind();
    }

    void scalar(String key, float v) { buffers.get(key).put(0, v); }

    void read(String key, float[] target, int start) {
        FloatBuffer b = buffers.get(key);
        b.rewind();
        b.get(target, start, b.capacity());
        for (int i = start; i < start + b.capacity(); i++)
            if (!Float.isFinite(target[i])) throw new IllegalStateException("Non-finite " + key);
    }

    float[] predict(int size) throws OrtException {
        try (OrtSession.Result result = session.run(inputs, outputs)) {
            if (result.size() != outputs.size()) throw new IllegalStateException("Incomplete outputs");
            float[] p = new float[size];
            read("probs", p, 0);
            return p;
        }
    }

    @Override public void close() throws OrtException {
        inputs.values().forEach(OnnxTensor::close);
        outputs.values().forEach(OnnxTensor::close);
        session.close();
    }
}
