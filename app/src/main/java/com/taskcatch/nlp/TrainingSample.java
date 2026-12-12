package com.taskcatch.nlp;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** One "label|text" line of training data. */
public final class TrainingSample {
    public final String label;
    public final String text;

    public TrainingSample(String label, String text) {
        this.label = label;
        this.text = text;
    }

    /** Reads "label|text" lines, skipping blanks and # comments. */
    public static List<TrainingSample> read(InputStream in) throws IOException {
        List<TrainingSample> samples = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                int bar = line.indexOf('|');
                if (line.startsWith("#") || bar < 0) continue;
                samples.add(new TrainingSample(line.substring(0, bar).trim(), line.substring(bar + 1).trim()));
            }
        }
        return samples;
    }
}
