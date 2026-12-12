package com.taskcatch.nlp;

import com.taskcatch.config.Settings;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import opennlp.tools.tokenize.SimpleTokenizer;

/**
 * Turns text into classifier features: words, word pairs and linguistic cues.
 * Dates and numbers are replaced by placeholders so the model learns sentence
 * shape and never memorises particular dates.
 */
final class Features implements TextClassifier.Featurizer {
    private final DateTimeExtractor dates;
    private final Set<String> verbs;
    private final Pattern anyVerb, request, obligation, commitment, reminder, past, politeStart;

    Features(DateTimeExtractor dates, Settings lexicon) {
        this.dates = dates;
        List<String> verbList = lexicon.list("action.verbs");
        verbs = new HashSet<>();
        for (String v : verbList) verbs.add(v.toLowerCase(Locale.ROOT));
        anyVerb = Words.anyOf(verbList);
        request = Words.anyOf(lexicon.list("cue.request"));
        obligation = Words.anyOf(lexicon.list("cue.obligation"));
        commitment = Words.anyOf(lexicon.list("cue.commitment"));
        reminder = Words.anyOf(lexicon.list("cue.reminder"));
        past = Words.anyOf(lexicon.list("cue.past"));
        politeStart = Pattern.compile("^(?:(?:" + Words.alternation(lexicon.list("title.prefixes"))
                + ")(?![\\p{L}\\p{M}])[\\s,!:.-]*)+", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    @Override
    public String[] features(String text) {
        String normalised = Words.normalise(text).trim();
        DateTimeExtractor.Result temporal = dates.extract(normalised, LocalDateTime.of(2000, 1, 1, 0, 0));
        StringBuilder masked = new StringBuilder(normalised);
        for (int i = temporal.spans.size() - 1; i >= 0; i--) {
            int[] span = temporal.spans.get(i);
            masked.replace(span[0], span[1], " xxwhen ");
        }
        String shape = masked.toString().toLowerCase(Locale.ROOT).replaceAll("\\d+", " xxnum ");

        List<String> features = new ArrayList<>();
        String previous = "^";
        for (String token : SimpleTokenizer.INSTANCE.tokenize(shape)) {
            features.add(token);
            features.add(previous + "_" + token);
            previous = token;
        }
        String body = politeStart.matcher(normalised.toLowerCase(Locale.ROOT)).replaceFirst("");
        String firstWord = body.split("[^\\p{L}\\p{M}']+", 2)[0];
        if (verbs.contains(firstWord) || Words.contains(anyVerb, body)) {
            if (verbs.contains(firstWord)) cue(features, "imperative");
            else features.add("cue:verb");
        }
        if (Words.contains(request, normalised)) cue(features, "request");
        if (Words.contains(obligation, normalised)) cue(features, "obligation");
        if (Words.contains(commitment, normalised)) cue(features, "commitment");
        if (Words.contains(reminder, normalised)) cue(features, "reminder");
        if (Words.contains(past, normalised)) cue(features, "past");
        // A statement with no sign that the reader is being asked to do anything.
        boolean asks = features.stream().anyMatch(f -> f.startsWith("cue:") && !f.equals("cue:past"));
        if (!asks) cue(features, "plain");
        if (temporal.due != null) cue(features, "when");
        return features.toArray(new String[0]);
    }

    /** Cues are repeated so they carry more weight than any single word. */
    private static void cue(List<String> features, String name) {
        features.add("cue:" + name);
        features.add("cue2:" + name);
    }
}
