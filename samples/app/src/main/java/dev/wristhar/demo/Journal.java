package dev.wristhar.demo;

import dev.wristhar.sdk.WristRecognizer;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

final class Journal {
    private final File dir;
    private final String prefix;

    Journal(File dir, boolean replay) {
        this.dir = dir;
        prefix = replay ? "replay-" : "live-";
    }

    void record(Frame frame, WristRecognizer.Result result, int gaps, Boolean worn, float hz) throws IOException {
        StringBuilder row = new StringBuilder().append(frame.timeMs).append(',').append(result.timeNs)
                .append(',').append(result.pose).append(',').append(result.movement).append(',')
                .append(frame.durationMs).append(',').append(worn == null ? -1 : worn ? 1 : 0)
                .append(',').append(hz).append(',').append(gaps).append(',').append(frame.inferenceMs)
                .append(',').append(frame.triggered).append(',').append(frame.deltaG);
        StringBuilder columns = new StringBuilder("time_ms,source_ns,pose,movement,duration_ms,worn,hz,gaps,latency_ms,triggered,delta_g");
        for (int i = 0; i < 13; i++) {
            row.append(',').append(result.probabilities[i]).append(',').append(result.scores[i]);
            columns.append(",raw").append(i).append(",filtered").append(i);
        }
        append("states", columns.toString(), row.toString());
        append("continuity", "time_ms,source_ns,history_valid,history_missing,max_gap_ns,interruption",
                frame.timeMs + "," + result.timeNs + "," + result.historyWindows + "," + result.missingWindows
                        + "," + result.gapNs + "," + result.interrupted);
        if (prefix.equals("live-")) append("timing", "time_ms,source_ns,completed_ms,delay_ms",
                frame.timeMs + "," + result.timeNs + "," + frame.completedMs + ","
                        + (frame.completedMs - frame.timeMs));
        for (WristRecognizer.Event event : result.events) {
            long peak = frame.timeMs - (result.timeNs - event.timeNs) / 1_000_000;
            append("events", "decision_ms,peak_ms,direction,score",
                    frame.timeMs + "," + peak + "," + event.code + "," + event.confidence);
        }
    }

    void diagnostic(long wall, String type, String reason, long previous, long next, long quiet, int gaps)
            throws IOException {
        append("diagnostics", "time_ms,type,reason,last_sample_ns,reference_ns,quiet_ms,gaps",
                wall + "," + type + "," + reason.replaceAll("[,\\r\\n]", " ") + "," + previous + "," + next
                        + "," + quiet + "," + gaps);
    }

    void prior(long wall, long decision, int pose, float reliability) throws IOException {
        append("prior", "time_ms,decision_ms,pose,reliability", wall + "," + decision + "," + pose + "," + reliability);
    }

    void response(long decision, long response, String value) throws IOException {
        append("labels", "decision_ms,response_ms,label", decision + "," + response + "," + value.replaceAll("[,\\r\\n]", " "));
    }

    private void append(String key, String header, String data) throws IOException {
        File current = new File(dir, prefix + key + ".csv");
        if (current.length() >= 8 * 1024 * 1024)
            java.nio.file.Files.move(current.toPath(), new File(dir, prefix + key + "-previous.csv").toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        boolean first = current.length() == 0;
        try (FileOutputStream f = new FileOutputStream(current, true)) {
            if (first) f.write((header + "\n").getBytes(StandardCharsets.UTF_8));
            f.write((data + "\n").getBytes(StandardCharsets.UTF_8));
        }
    }
}
