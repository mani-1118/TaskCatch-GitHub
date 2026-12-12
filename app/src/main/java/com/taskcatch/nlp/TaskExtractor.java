package com.taskcatch.nlp;

import com.taskcatch.config.Settings;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The NLP pipeline: noise & privacy filter, multilingual detection, intent classification,
 * date/time, recurrence, dynamic priority, category, entities and title.
 * Pure Java, so it is testable without Android.
 */
public final class TaskExtractor {
    private static final Pattern EMOJI_ONLY = Pattern.compile("^[\\p{So}\\p{Sk}\\s\\p{P}]+$");
    private static final Pattern REACTION_TEXT = Pattern.compile(
            "^(?:liked|loved|laughed at|emphasized|questioned|disliked|reacted\\s+.+?\\s+to)\\s+(?:a\\s+|an\\s+|your\\s+)?message.*$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern BANKING_ALERT = Pattern.compile(
            "(?i)(?:\\b(?:a/c|acct|account)\\s*(?:xx|\\*{2,}|no\\.?)|\\b(?:upi|neft|imps|rtgs)\\s*(?:ref|txn|id)?\\b|"
                    + "\\b(?:debited|credited|withdrawn)\\b.*\\b(?:rs\\.?|inr|₹)\\b|"
                    + "\\b(?:rs\\.?|inr|₹)\\s*[\\d,]+(?:\\.\\d+)?\\s*(?:is\\s+)?(?:debited|credited|spent)|"
                    + "\\b(?:avl\\.?\\s*bal|available\\s+balance|clear\\s+balance)\\b|"
                    + "\\bcard\\s+ending\\s+\\d{4}\\b)");

    private final Settings config;
    private final DateTimeExtractor dates;
    private final Features features;
    private final EntityExtractor entities;
    private final TextClassifier intents;
    private final List<TrainingSample> categorySamples;
    private TextClassifier categories; // trained on first use
    private final Pattern noise, negation, urgent, relaxed, titlePrefix, titleTrailing;
    private final Pattern actionCuesPattern;
    private final Map<String, Integer> weekdays;

    public TaskExtractor(Settings config, Settings lexicon,
                         List<TrainingSample> intentSamples, List<TrainingSample> categorySamples) {
        this.config = config;
        this.dates = new DateTimeExtractor(config, lexicon);
        this.features = new Features(dates, lexicon);
        this.entities = new EntityExtractor(lexicon);
        this.categorySamples = new ArrayList<>(categorySamples);
        int iterations = config.integer("nlp.training.iterations");
        this.intents = new TextClassifier(intentSamples, features, iterations);
        this.weekdays = lexicon.numberMap("weekdays");
        noise = Words.anyOf(lexicon.list("noise.phrases"));
        negation = Words.anyOf(lexicon.list("negation.phrases"));
        urgent = Words.anyOf(lexicon.list("priority.high"));
        relaxed = Words.anyOf(lexicon.list("priority.low"));
        titlePrefix = Pattern.compile("^(?:(?:" + Words.alternation(lexicon.list("title.prefixes"))
                + ")(?![\\p{L}\\p{M}])[\\s,!:.-]*)+", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        titleTrailing = Pattern.compile("(?:(?<![\\p{L}\\p{M}])" + Words.alternation(lexicon.list("title.trailing"))
                + "|[\\s,;:.!?-])+$", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

        List<String> cues = new ArrayList<>();
        cues.addAll(lexicon.list("action.verbs"));
        cues.addAll(lexicon.list("cue.request"));
        cues.addAll(lexicon.list("cue.obligation"));
        cues.addAll(lexicon.list("cue.commitment"));
        cues.addAll(lexicon.list("cue.reminder"));
        actionCuesPattern = Words.anyOf(cues);
    }

    public ExtractionResult analyze(String message, LocalDateTime received, List<Category> userCategories) {
        int endOfWeek = config.has("nlp.weekEndDay") ? config.integer("nlp.weekEndDay") : 5;
        return analyze(message, received, userCategories, endOfWeek);
    }

    /**
     * @param received       when the message arrived; relative dates are resolved against it
     * @param userCategories the user's categories; the first is the fallback
     * @param endOfWeekDay   ISO day number (1=Mon..7=Sun) for "end of this week"
     */
    public ExtractionResult analyze(String message, LocalDateTime received,
                                    List<Category> userCategories, int endOfWeekDay) {
        String text = Words.normalise(message == null ? "" : message).trim();
        String language = LanguageDetector.detect(text);

        if (text.isEmpty() || isNoiseOrNonActionable(text)) {
            return new ExtractionResult(false, Intent.NONE, 0.0, "", null, false, false,
                    null, "", 30, "NONE", 1, "", Priority.MEDIUM, "",
                    userCategories.isEmpty() ? null : userCategories.get(0),
                    entities.extract(text), language, false);
        }

        // Judge each sentence: chat messages often wrap one request in small talk.
        String best = "";
        double bestScore = 0;
        Intent intent = Intent.NONE;
        for (String sentence : sentences(text)) {
            if (Words.contains(noise, sentence) || Words.contains(negation, sentence) || isNonActionableQuestionOrChat(sentence)) continue;
            Map<String, Double> scores = intents.scores(sentence);
            double actionable = 1 - scores.getOrDefault(label(Intent.NONE), 0.0);
            DateTimeExtractor.Result sentWhen = dates.extract(sentence, received, endOfWeekDay);
            if (sentWhen.due == null && !hasActionOrDeadlineIntent(sentence) && actionable < 0.65) {
                continue; // ignore general conversational statements without action cues or dates
            }
            if (actionable > bestScore) {
                bestScore = actionable;
                best = sentence;
                intent = strongest(scores);
            }
        }

        double threshold = config.decimal("nlp.actionable.threshold");
        double reviewFloor = config.has("nlp.review.threshold")
                ? config.decimal("nlp.review.threshold") : 0.36;

        DateTimeExtractor.Result when = dates.extract(best, received, endOfWeekDay);
        if (when.due == null) when = dates.extract(text, received, endOfWeekDay);

        boolean hasMultilingualActionCue = Words.contains(actionCuesPattern, text)
                && !Words.contains(negation, text);
        boolean isIndicOrMixed = !"English".equals(language);

        // For non-English or code-mixed text with clear action/temporal cues, boost borderline scores into Needs Review.
        boolean actionable = bestScore >= threshold
                || (isIndicOrMixed && hasMultilingualActionCue && bestScore >= 0.30)
                || (bestScore >= reviewFloor && hasMultilingualActionCue && when.due != null);
        if (Words.contains(noise, text) || Words.contains(negation, best)) {
            actionable = false;
        }
        if (actionable && intent == Intent.NONE) intent = Intent.TASK;

        RecurrenceInfo recurrence = detectRecurrence(text, when.due);

        PriorityEngine.Evaluation priorityEval = PriorityEngine.evaluate(
                text, received, when.due, null, config, urgent, relaxed);

        boolean uncertainIntent = bestScore < 0.65 || (isIndicOrMixed && bestScore < 0.72);
        boolean needsReview = actionable && (uncertainIntent || !when.timeConfirmed || when.dateAmbiguous);

        return new ExtractionResult(
                actionable,
                actionable ? intent : Intent.NONE,
                bestScore,
                title(best.isEmpty() ? text : best),
                when.due,
                when.timeExplicit,
                when.timeConfirmed,
                when.suggestedTimes,
                when.interpretedNote,
                when.durationMinutes,
                recurrence.rule,
                recurrence.interval,
                recurrence.days,
                priorityEval.priority,
                priorityEval.reason,
                category(text, userCategories),
                entities.extract(text),
                language,
                needsReview);
    }

    private boolean isNoiseOrNonActionable(String text) {
        if (EMOJI_ONLY.matcher(text).matches()) return true;
        if (REACTION_TEXT.matcher(text).matches()) return true;
        if (BANKING_ALERT.matcher(text).find()) return true;
        return Words.contains(noise, text);
    }

    private static final class RecurrenceInfo {
        final String rule;
        final int interval;
        final String days;
        RecurrenceInfo(String rule, int interval, String days) {
            this.rule = rule;
            this.interval = interval;
            this.days = days;
        }
    }

    private RecurrenceInfo detectRecurrence(String text, LocalDateTime due) {
        String lower = text.toLowerCase(Locale.ROOT);
        if (lower.matches("(?s).*\\b(every\\s+weekday|on\\s+weekdays|weekdays)\\b.*")) {
            return new RecurrenceInfo("WEEKDAYS", 1, "1,2,3,4,5");
        }
        Matcher everyN = Pattern.compile("\\bevery\\s+(\\d{1,2})\\s+(days?|weeks?|months?)\\b")
                .matcher(lower);
        if (everyN.find()) {
            int interval = Integer.parseInt(everyN.group(1));
            String unit = everyN.group(2);
            if (unit.startsWith("d")) return new RecurrenceInfo("CUSTOM", interval, "");
            if (unit.startsWith("w")) {
                String day = due != null ? String.valueOf(due.getDayOfWeek().getValue()) : "";
                return new RecurrenceInfo("WEEKLY", interval, day);
            }
            return new RecurrenceInfo("MONTHLY", interval, "");
        }
        Matcher everyWeekday = Pattern.compile(
                "\\bevery\\s+(" + Words.alternation(weekdays.keySet()) + ")\\b",
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE).matcher(text);
        if (everyWeekday.find()) {
            Integer iso = weekdays.get(everyWeekday.group(1).toLowerCase(Locale.ROOT));
            if (iso != null) return new RecurrenceInfo("WEEKLY", 1, String.valueOf(iso));
        }
        if (lower.matches("(?s).*\\b(every\\s+day|everyday|daily|har\\s+roz|rozana|prati\\s+roju|dinamum|pratidina|pratidin)\\b.*")) {
            return new RecurrenceInfo("DAILY", 1, "");
        }
        if (lower.matches("(?s).*\\b(every\\s+week|weekly|har\\s+hafte)\\b.*")) {
            String day = due != null ? String.valueOf(due.getDayOfWeek().getValue()) : "";
            return new RecurrenceInfo("WEEKLY", 1, day);
        }
        if (lower.matches("(?s).*\\b(every\\s+month|monthly|har\\s+mahine)\\b.*")) {
            return new RecurrenceInfo("MONTHLY", 1, "");
        }
        return new RecurrenceInfo("NONE", 1, "");
    }

    private static List<String> sentences(String text) {
        List<String> out = new ArrayList<>();
        // Split after . ! ? । (Indic danda) (not after abbreviations such as "p.m.") and on line breaks.
        for (String part : text.split("(?<=[.!?।])(?<![ap]\\.m\\.)(?<!\\b(?:Dr|Mr|Ms|Rs)\\.)\\s+|\\n+")) {
            if (!part.trim().isEmpty()) out.add(part.trim());
        }
        return out;
    }

    private static String label(Intent intent) { return intent.name().toLowerCase(Locale.ROOT); }

    private static Intent strongest(Map<String, Double> scores) {
        Intent winner = Intent.TASK;
        double top = -1;
        for (Intent intent : Intent.values()) {
            double score = scores.getOrDefault(label(intent), 0.0);
            if (intent != Intent.NONE && score > top) {
                top = score;
                winner = intent;
            }
        }
        return winner;
    }

    private synchronized Category category(String text, List<Category> available) {
        if (available.isEmpty()) return null;
        Category winner = null;
        int most = 0;
        boolean tie = false;
        for (Category category : available) {
            int hits = category.keywords.isEmpty() ? 0 : count(Words.anyOf(category.keywords), text);
            if (hits > most) {
                most = hits;
                winner = category;
                tie = false;
            } else if (hits == most && hits > 0) {
                tie = true;
            }
        }
        if (winner != null && !tie) return winner;

        if (categories == null && !categorySamples.isEmpty()) {
            categories = new TextClassifier(categorySamples, features,
                    config.integer("nlp.training.iterations"));
        }
        if (categories != null) {
            Map<String, Double> scores = categories.scores(text);
            Category learned = null;
            double top = config.decimal("nlp.category.threshold");
            for (Category category : available) {
                double score = scores.getOrDefault(category.name, 0.0);
                if (score >= top) {
                    top = score;
                    learned = category;
                }
            }
            if (learned != null) return learned;
        }
        return winner != null ? winner : available.get(0);
    }

    private static int count(Pattern pattern, String text) {
        Matcher m = pattern.matcher(text);
        int count = 0;
        while (m.find()) count++;
        return count;
    }

    private String title(String sentence) {
        String title = titlePrefix.matcher(sentence).replaceFirst("");
        List<int[]> spans = dates.extract(title, LocalDateTime.of(2000, 1, 1, 0, 0)).spans;
        StringBuilder builder = new StringBuilder(title);
        for (int i = spans.size() - 1; i >= 0; i--) {
            int start = spans.get(i)[0];
            // Keep a time that describes a noun ("the 7pm show"): drop it only when a
            // preposition introduces it or nothing but punctuation follows.
            boolean introduced = builder.substring(0, start).matches("(?is).*\\b(on|at|by|before|around|after|till|until|from|in)\\s+");
            boolean trailing = builder.substring(spans.get(i)[1]).matches("[\\s\\p{P}]*");
            if (!introduced && !trailing) continue;
            // Also drop the preposition that introduced the date ("... by Friday").
            String before = titleTrailing.matcher(builder.substring(0, start)).replaceFirst("");
            builder.replace(before.length(), spans.get(i)[1], "");
        }
        title = titleTrailing.matcher(builder.toString().replaceAll("\\s+", " ").trim()).replaceFirst("");
        title = titlePrefix.matcher(title.trim()).replaceFirst("").trim();
        if (title.length() < 3) title = sentence.trim();
        int max = config.integer("nlp.title.maxLength");
        if (title.length() > max) title = title.substring(0, max - 1).trim() + "…";
        return title.isEmpty() ? title : Character.toUpperCase(title.charAt(0)) + title.substring(1);
    }

    private boolean isNonActionableQuestionOrChat(String sentence) {
        String lower = sentence.toLowerCase(Locale.ROOT).trim();
        boolean isQuestion = lower.endsWith("?") || lower.matches("^(?:what|who|where|when|why|how|which|kya|kaun|kahan|kab|kaise|kiske|kisne)\\b.*");
        boolean hasActionCue = Words.contains(actionCuesPattern, sentence);
        if (isQuestion && !hasActionCue) return true;

        if (lower.matches("^(?:hi|hello|hey|good\\s+(?:morning|evening|afternoon|night)|how\\s+are\\s+you|what's\\s+up|sup|thanks|thank\\s+you|ok|okay|bye|goodbye|idk|i\\s+don't\\s+know)\\b.*")) {
            return true;
        }
        return false;
    }

    private boolean hasActionOrDeadlineIntent(String sentence) {
        String lower = sentence.toLowerCase(Locale.ROOT);
        boolean hasCue = Words.contains(actionCuesPattern, sentence);
        boolean hasDeadline = lower.contains("due") || lower.contains("deadline") || lower.contains("last date") || lower.contains("by ") || lower.contains("remind");
        return hasCue || hasDeadline;
    }
}
