package com.taskcatch.nlp;

import com.taskcatch.config.Settings;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Rule-based extraction of links, contacts, amounts, people and places. */
final class EntityExtractor {
    private static final Pattern LINK = Pattern.compile("https?://\\S+");
    private static final Pattern EMAIL = Pattern.compile("[\\w.+-]+@[\\w-]+\\.[\\w.]+\\w");
    private static final Pattern PHONE = Pattern.compile("(?<!\\d)\\+?\\d[\\d -]{8,}\\d(?!\\d)");
    private static final Pattern MONEY = Pattern.compile("(?i)(?:rs\\.?|inr|\\$|₹)\\s?\\d[\\d,]*(?:\\.\\d+)?");

    private final Set<String> stopwords;
    private final Pattern person, place;

    EntityExtractor(Settings lexicon) {
        stopwords = new HashSet<>(lexicon.list("entity.stopwords"));
        person = named(lexicon.list("entity.person.cues"));
        place = named(lexicon.list("entity.place.cues"));
    }

    /** A cue word followed by one to three capitalised words. */
    private static Pattern named(List<String> cues) {
        return Pattern.compile(
                "(?<![\\p{L}\\p{M}])(?i:" + Words.alternation(cues) + ")\\s+(?:(?i:the)\\s+)?"
                        + "((?:\\p{Lu}[\\p{L}\\p{M}.']+)(?:\\s+\\p{Lu}[\\p{L}\\p{M}']+){0,2})",
                Pattern.UNICODE_CASE);
    }

    /** Returns entries such as "Person: Anita". */
    Set<String> extract(String text) {
        Set<String> found = new LinkedHashSet<>();
        collect(found, "Link", LINK, text, 0);
        collect(found, "Email", EMAIL, text, 0);
        collect(found, "Phone", PHONE, text, 0);
        collect(found, "Amount", MONEY, text, 0);
        collect(found, "Person", person, text, 1);
        collect(found, "Place", place, text, 1);
        if (text != null && Pattern.compile("\\bhyd\\b", Pattern.CASE_INSENSITIVE).matcher(text).find()) {
            found.add("Place: Hyderabad");
        }
        return found;
    }

    private void collect(Set<String> out, String type, Pattern pattern, String text, int group) {
        Matcher m = pattern.matcher(text);
        while (m.find()) {
            String value = m.group(group).trim();
            if (group > 0) value = trimStopwords(value);
            if (!value.isEmpty()) out.add(type + ": " + value);
        }
    }

    private String trimStopwords(String value) {
        StringBuilder kept = new StringBuilder();
        for (String word : value.split("\\s+")) {
            if (stopwords.contains(word.toLowerCase(Locale.ROOT).replace(".", ""))) break;
            kept.append(word).append(' ');
        }
        return kept.toString().trim();
    }
}
