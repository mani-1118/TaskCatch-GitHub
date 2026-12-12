package com.taskcatch.config;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

/** Typed access to a .properties file (used for both app settings and NLP vocabulary). */
public final class Settings {
    private final Properties values = new Properties();

    public Settings(InputStream in) throws IOException {
        try (InputStreamReader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
            values.load(reader);
        }
    }

    public boolean has(String key) {
        return values.getProperty(key) != null;
    }

    public String text(String key) {
        String value = values.getProperty(key);
        if (value == null) throw new IllegalStateException("Missing setting: " + key);
        return value.trim();
    }

    public int integer(String key) { return Integer.parseInt(text(key)); }

    public double decimal(String key) { return Double.parseDouble(text(key)); }

    public boolean flag(String key) { return Boolean.parseBoolean(text(key)); }

    public LocalTime time(String key) { return LocalTime.parse(text(key)); }

    public List<String> list(String key) {
        List<String> out = new ArrayList<>();
        for (String part : text(key).split(",")) {
            if (!part.trim().isEmpty()) out.add(part.trim());
        }
        return out;
    }

    public List<String> optionalList(String key) {
        return has(key) ? list(key) : Collections.emptyList();
    }

    /** Parses "word:number,word:number". */
    public Map<String, Integer> numberMap(String key) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (String pair : list(key)) {
            int colon = pair.lastIndexOf(':');
            out.put(pair.substring(0, colon), Integer.parseInt(pair.substring(colon + 1)));
        }
        return out;
    }
}
