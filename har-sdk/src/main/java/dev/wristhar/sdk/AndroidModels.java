package dev.wristhar.sdk;

import android.content.Context;
import ai.onnxruntime.OrtException;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

public final class AndroidModels {
    private AndroidModels() {}
    public static WristRecognizer open(Context context) throws IOException, OrtException {
        return new WristRecognizer(load(context, "state_model.onnx"), load(context, "transition_model.onnx"));
    }
    private static byte[] load(Context context, String filename) throws IOException {
        try (InputStream in = context.getAssets().open(filename);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] b = new byte[8192];
            for (int n; (n = in.read(b)) != -1;) output.write(b, 0, n);
            return output.toByteArray();
        }
    }
}
