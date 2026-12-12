package com.taskcatch.nlp;

import com.taskcatch.config.Settings;

import java.time.DateTimeException;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds date and time expressions (English + 8 Indian languages, native & Romanized)
 * and resolves them against a reference moment, flagging vague or ambiguous expressions.
 */
public final class DateTimeExtractor {

    /** A recognised stretch of text. Any of date, time or partOfDay may be null. */
    private static final class Match {
        final int start, end;
        LocalDate date;
        LocalTime time;
        LocalTime partOfDay;
        String vagueLabel;
        String note;
        boolean ambiguousDate;
        int durationMinutes;
        Match(int start, int end) { this.start = start; this.end = end; }
    }

    private interface Reader {
        /** Fills the match; returns false if the text is not a valid expression. */
        boolean read(Matcher m, Match match, LocalDateTime now, int endOfWeekIsoDay);
    }

    private static final class Rule {
        final Pattern pattern;
        final Reader reader;
        Rule(Pattern pattern, Reader reader) { this.pattern = pattern; this.reader = reader; }
    }

    public static final class Result {
        /** Null when the text mentions no date or time. */
        public final LocalDateTime due;
        public final boolean timeExplicit;
        public final boolean timeConfirmed;
        public final boolean dateAmbiguous;
        public final List<String> suggestedTimes;
        public final String interpretedNote;
        public final int durationMinutes;
        /** Character ranges [start, end) that were understood as temporal. */
        public final List<int[]> spans;

        Result(LocalDateTime due, boolean timeExplicit, boolean timeConfirmed, boolean dateAmbiguous,
               List<String> suggestedTimes, String interpretedNote, int durationMinutes, List<int[]> spans) {
            this.due = due;
            this.timeExplicit = timeExplicit;
            this.timeConfirmed = timeConfirmed;
            this.dateAmbiguous = dateAmbiguous;
            this.suggestedTimes = suggestedTimes == null ? Collections.emptyList() : suggestedTimes;
            this.interpretedNote = interpretedNote == null ? "" : interpretedNote;
            this.durationMinutes = durationMinutes > 0 ? durationMinutes : 30;
            this.spans = spans;
        }
    }

    private static final DateTimeFormatter NOTE_DATE =
            DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", Locale.ENGLISH);

    private final Settings config;
    private final Map<String, Integer> numbers, weekdays, shortWeekdays, months;
    private final Pattern reschedule;
    private final List<Rule> rules = new ArrayList<>();
    private static final Pattern NOT_TEMPORAL = Pattern.compile(
            "https?://\\S+|\\S+@\\S+\\.\\S+"                                  // links, e-mail
            + "|(?:rs\\.?|inr|\\$|₹)\\s?[\\d,]+(?:\\.\\d+)?"            // money
            + "|\\+?\\d[\\d\\s-]{8,}\\d(?![/-])",                             // phone / account numbers
            Pattern.CASE_INSENSITIVE);

    public DateTimeExtractor(Settings config, Settings lexicon) {
        this.config = config;
        numbers = lexicon.numberMap("numbers");
        weekdays = lexicon.numberMap("weekdays");
        shortWeekdays = lexicon.numberMap("weekdays.short");
        months = lexicon.numberMap("months");
        reschedule = Words.anyOf(lexicon.list("words.reschedule"));
        buildRules(lexicon);
    }

    private void rule(String regex, Reader reader) {
        rules.add(new Rule(Pattern.compile(
                "(?<![\\p{L}\\p{M}\\p{N}])(?:" + regex + ")(?![\\p{L}\\p{M}\\p{N}])",
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE), reader));
    }

    private void buildRules(Settings lexicon) {
        String number = "(\\d{1,3}|" + Words.alternation(numbers.keySet()) + ")";
        String unit = "(minutes?|mins?|hours?|hrs?|days?|weeks?|months?)";
        String month = "(" + Words.alternation(months.keySet()) + ")\\.?";
        String day = "(\\d{1,2})(?:st|nd|rd|th)?";
        String year = "(?:,?\\s+(20\\d{2}))?";

        // Offsets: "in 20 minutes", "after two days", "3 hours from now", "in half an hour"
        rule("(?:in|after|within)\\s+half an hour", (m, x, now, eow) -> offset(x, now, 30, "minute"));
        rule("(?:in|after|within)\\s+" + number + "\\s+" + unit,
                (m, x, now, eow) -> offset(x, now, amount(m.group(1)), m.group(2)));
        rule(number + "\\s+" + unit + "\\s+(?:from now|later)",
                (m, x, now, eow) -> offset(x, now, amount(m.group(1)), m.group(2)));
        // Indic / Romanized offsets: "3 din baad", "2 roju tarvata", "2 ganta mein"
        rule(number + "\\s+(?:din|dino|roju|rojulu|naal|naatkal|dina|divas|divasani|ghante|ghanto|ganta|gantalu|manikku)\\s+(?:baad|mein|tarvata|lo|apram|kalichu|nantar|por)",
                (m, x, now, eow) -> {
                    String raw = m.group(0).toLowerCase(Locale.ROOT);
                    String u = (raw.contains("ghant") || raw.contains("gant") || raw.contains("manik")) ? "hour" : "day";
                    return offset(x, now, amount(m.group(1)), u);
                });

        // Absolute dates
        rule("(20\\d{2})-(\\d{1,2})-(\\d{1,2})", (m, x, now, eow) ->
                date(x, num(m, 1), num(m, 2), num(m, 3)));
        rule("(\\d{1,2})([/-])(\\d{1,2})\\2(\\d{4}|\\d{2})", (m, x, now, eow) -> {
            int y = num(m, 4) < 100 ? 2000 + num(m, 4) : num(m, 4);
            boolean dayFirst = config.flag("nlp.date.dayFirst");
            int a = num(m, 1), b = num(m, 3);
            boolean ok = date(x, y, dayFirst ? b : a, dayFirst ? a : b);
            if (ok && a <= 12 && b <= 12 && a != b) {
                x.ambiguousDate = true;
                x.note = "Interpreted '" + m.group(0) + "' as " + x.date.format(NOTE_DATE) + " ("
                        + (dayFirst ? "day-first" : "month-first") + ")";
            }
            return ok;
        });
        // Without a year only "/" is accepted, so ranges like "3-4" are not read as dates.
        rule("(\\d{1,2})/(\\d{1,2})", (m, x, now, eow) -> {
            boolean dayFirst = config.flag("nlp.date.dayFirst");
            int a = num(m, 1), b = num(m, 2);
            boolean ok = yearless(x, now, dayFirst ? b : a, dayFirst ? a : b);
            if (ok && a <= 12 && b <= 12 && a != b) {
                x.ambiguousDate = true;
                x.note = "Interpreted '" + m.group(0) + "' as " + x.date.format(NOTE_DATE) + " ("
                        + (dayFirst ? "day-first" : "month-first") + ")";
            }
            return ok;
        });
        rule(day + "(?:\\s+of)?[\\s-]+" + month + year, (m, x, now, eow) -> m.group(3) != null
                ? date(x, num(m, 3), months.get(lower(m, 2)), num(m, 1))
                : yearless(x, now, months.get(lower(m, 2)), num(m, 1)));
        rule(month + "\\s+" + day + year, (m, x, now, eow) -> m.group(3) != null
                ? date(x, num(m, 3), months.get(lower(m, 1)), num(m, 2))
                : yearless(x, now, months.get(lower(m, 1)), num(m, 2)));
        rule("(?:on|by|before|till|until)\\s+(?:the\\s+)?(\\d{1,2})(?:st|nd|rd|th)", (m, x, now, eow) ->
                dayOfMonth(x, now, num(m, 1)));
        rule("(\\d{1,2})(?:st|nd|rd|th)", (m, x, now, eow) -> dayOfMonth(x, now, num(m, 1)));

        // Relative days (including multilingual terms)
        List<String> dayAfter = lexicon.optionalList("words.dayAfter");
        if (!dayAfter.isEmpty()) {
            rule(Words.alternation(dayAfter), (m, x, now, eow) -> day(x, now.toLocalDate().plusDays(2)));
        }
        rule("day after (?:" + Words.alternation(lexicon.list("words.tomorrow")) + ")",
                (m, x, now, eow) -> day(x, now.toLocalDate().plusDays(2)));
        rule(Words.alternation(lexicon.list("words.tomorrow")),
                (m, x, now, eow) -> day(x, now.toLocalDate().plusDays(1)));
        rule(Words.alternation(lexicon.list("words.today")),
                (m, x, now, eow) -> day(x, now.toLocalDate()));
        rule(Words.alternation(lexicon.list("words.tonight")), (m, x, now, eow) -> {
            x.partOfDay = config.time("nlp.time.night");
            x.vagueLabel = "night";
            return day(x, now.toLocalDate());
        });
        rule("next week", (m, x, now, eow) -> {
            LocalDate d = now.toLocalDate().plusWeeks(1);
            x.note = "Interpreted 'next week' as " + d.format(NOTE_DATE);
            x.ambiguousDate = true;
            return day(x, d);
        });
        rule("next month", (m, x, now, eow) -> {
            LocalDate d = now.toLocalDate().plusMonths(1);
            x.note = "Interpreted 'next month' as " + d.format(NOTE_DATE);
            x.ambiguousDate = true;
            return day(x, d);
        });
        rule("(?:(this|next)\\s+)?weekend", (m, x, now, eow) -> {
            LocalDate saturday = now.toLocalDate().with(TemporalAdjusters.nextOrSame(DayOfWeek.SATURDAY));
            LocalDate target = "next".equalsIgnoreCase(m.group(1)) ? saturday.plusWeeks(1) : saturday;
            x.note = "Interpreted '" + m.group(0).trim() + "' as " + target.format(NOTE_DATE);
            x.ambiguousDate = true;
            return day(x, target);
        });
        rule("(?:end of (?:the |this )?week|week[- ]?end)", (m, x, now, eow) -> {
            DayOfWeek endDay = DayOfWeek.of(Math.max(1, Math.min(7, eow)));
            LocalDate target = now.toLocalDate().with(TemporalAdjusters.nextOrSame(endDay));
            String expr = m.group(0) == null ? "end of week" : m.group(0).trim();
            x.note = "Interpreted '" + expr + "' as " + target.format(NOTE_DATE);
            x.ambiguousDate = true;
            return day(x, target);
        });
        rule("(?:end of (?:the |this )?month|month[- ]end)", (m, x, now, eow) ->
                day(x, now.toLocalDate().with(TemporalAdjusters.lastDayOfMonth())));
        rule("(?:eod|cob|end of (?:the )?day)", (m, x, now, eow) -> {
            x.time = config.time("nlp.time.endOfDay");
            return true;
        });

        // Weekdays
        rule("(?:(next|this|coming)\\s+)?(" + Words.alternation(weekdays.keySet()) + ")", (m, x, now, eow) ->
                weekday(x, now, m.group(1), weekdays.get(lower(m, 2)), m.group(0)));
        rule("(next|this|coming|on|by)\\s+(" + Words.alternation(shortWeekdays.keySet()) + ")", (m, x, now, eow) ->
                weekday(x, now, m.group(1), shortWeekdays.get(lower(m, 2)), m.group(0)));

        // Clock times & ranges
        String minutes = "(?:[:.]([0-5]\\d))?";
        String meridiem = "\\s*([ap])\\.?m\\.?";
        // Range with meridiem: "3-4pm", "10:30 to 11:30 am", "2pm - 3:30pm"
        rule("(\\d{1,2})" + minutes + "(?:" + meridiem + ")?\\s*(?:-|to)\\s*(\\d{1,2})" + minutes + meridiem,
                (m, x, now, eow) -> clockRange(x, num(m, 1), m.group(2), m.group(3),
                        num(m, 4), m.group(5), m.group(6)));
        rule("(\\d{1,2})" + minutes + meridiem, (m, x, now, eow) -> clock(x, num(m, 1), m.group(2), m.group(3)));
        // Multilingual clock expressions: "5 baje", "6 గంటలకు", "7 மணிக்கு", "5 ಗಂಟೆಗೆ", "5 മണിക്ക്", "5 টায়", "5 वाजता"
        rule("(\\d{1,2})" + minutes + "\\s*(?:baje|बजे|वाजता|vajta|గంటలకు|గంటలకి|gantalaku|మణికి|மணிக்கு|manikku|ಗಂಟೆಗೆ|gantege|മണിക്ക്|টায়|টা)",
                (m, x, now, eow) -> clock(x, num(m, 1), m.group(2), null));
        // "8 in the evening": the part of the day then decides AM or PM.
        String allPartsRegex = buildPartsAlternation(lexicon);
        rule("(\\d{1,2})(?=\\s+(?:in the|at|this|ke|ko)?\\s*(?:" + allPartsRegex + "))",
                (m, x, now, eow) -> fixed(x, LocalTime.of(num(m, 1) % 24, 0)));
        rule("half past (\\d{1,2})", (m, x, now, eow) -> clock(x, num(m, 1), "30", null));
        rule("quarter past (\\d{1,2})", (m, x, now, eow) -> clock(x, num(m, 1), "15", null));
        rule("quarter to (\\d{1,2})", (m, x, now, eow) ->
                clock(x, num(m, 1) == 1 ? 12 : num(m, 1) - 1, "45", null));
        rule("([01]?\\d|2[0-3]):([0-5]\\d)(?:\\s*(?:hrs|hours))?",
                (m, x, now, eow) -> clock(x, num(m, 1), m.group(2), null));
        rule("(\\d{1,2})\\s*o'?\\s?clock", (m, x, now, eow) -> clock(x, num(m, 1), null, null));
        rule("(?:at|by|before|around|approx\\.?|about|@)\\s*(\\d{1,2})(?![.,:]?\\d|\\s*(?:%|/|-|percent|rs|rupees|marks|pages|people|days?|weeks?|months?|minutes?|mins?|hours?))",
                (m, x, now, eow) -> {
                    boolean ok = clock(x, num(m, 1), null, null);
                    if (ok && m.group(0).toLowerCase(Locale.ROOT).matches("(?:around|approx|about).*")) {
                        x.note = "Approximate time (~" + x.time + ")";
                    }
                    return ok;
                });
        rule("(?:at\\s+)?(noon|midday)", (m, x, now, eow) -> fixed(x, LocalTime.NOON));
        rule("(?:at\\s+)?midnight", (m, x, now, eow) -> fixed(x, LocalTime.of(23, 59)));

        // Parts of the day ("good morning" is a greeting, not a time)
        partOfDay("(?<!good )morning", "nlp.time.morning", "morning");
        partOfDay("lunch(?:\\s?time)?", "nlp.time.lunch", "lunch");
        partOfDay("(?<!good )afternoon", "nlp.time.afternoon", "afternoon");
        partOfDay("(?<!good )evening", "nlp.time.evening", "evening");
        partOfDay("(?<!good )(?<!mid)night", "nlp.time.night", "night");

        // Multilingual parts of day
        addExtraPartRules(lexicon, "words.morning", "nlp.time.morning", "morning");
        addExtraPartRules(lexicon, "words.afternoon", "nlp.time.afternoon", "afternoon");
        addExtraPartRules(lexicon, "words.evening", "nlp.time.evening", "evening");
        addExtraPartRules(lexicon, "words.night", "nlp.time.night", "night");
    }

    private String buildPartsAlternation(Settings lexicon) {
        List<String> parts = new ArrayList<>(Arrays.asList("morning", "afternoon", "evening", "night"));
        parts.addAll(lexicon.optionalList("words.morning"));
        parts.addAll(lexicon.optionalList("words.afternoon"));
        parts.addAll(lexicon.optionalList("words.evening"));
        parts.addAll(lexicon.optionalList("words.night"));
        return Words.alternation(parts);
    }

    private void addExtraPartRules(Settings lexicon, String key, String timeKey, String label) {
        List<String> words = lexicon.optionalList(key);
        if (!words.isEmpty()) {
            partOfDay(Words.alternation(words), timeKey, label);
        }
    }

    private void partOfDay(String regex, String key, String label) {
        rule(regex, (m, x, now, eow) -> {
            x.partOfDay = config.time(key);
            x.vagueLabel = label;
            return true;
        });
    }

    public Result extract(String text, LocalDateTime now) {
        int defaultEndOfWeek = config.has("nlp.weekEndDay") ? config.integer("nlp.weekEndDay") : 5;
        return extract(text, now, defaultEndOfWeek);
    }

    public Result extract(String text, LocalDateTime now, int endOfWeekIsoDay) {
        String cleaned = blank(Words.normalise(text));
        List<Match> matches = new ArrayList<>();
        boolean[] used = new boolean[cleaned.length()];
        // Rules are ordered from most to least specific; earlier rules claim their characters.
        for (Rule rule : rules) {
            Matcher m = rule.pattern.matcher(cleaned);
            while (m.find()) {
                if (overlaps(used, m.start(), m.end())) continue;
                if (cleaned.substring(0, m.start()).matches("(?is).*\\blast\\s+")) continue; // past
                Match match = new Match(m.start(), m.end());
                if (!rule.reader.read(m, match, now, endOfWeekIsoDay)) continue;
                for (int i = m.start(); i < m.end(); i++) used[i] = true;
                matches.add(match);
            }
        }
        matches.sort((a, b) -> a.start - b.start);
        List<int[]> spans = new ArrayList<>();
        for (Match match : matches) spans.add(new int[]{match.start, match.end});

        LocalDate date = null;
        LocalTime time = null, part = null;
        String vagueLabel = null;
        String note = null;
        boolean ambiguousDate = false;
        int durationMinutes = 30;
        // "moved from Monday to Friday": the later value wins when a message reschedules.
        boolean latestWins = Words.contains(reschedule, cleaned);
        for (Match match : matches) {
            if (match.date != null && (date == null || latestWins)) {
                date = match.date;
                if (match.note != null) note = match.note;
                ambiguousDate |= match.ambiguousDate;
            }
            if (match.time != null && (time == null || latestWins)) {
                time = match.time;
                if (match.durationMinutes > 0) durationMinutes = match.durationMinutes;
                if (match.note != null && note == null) note = match.note;
            }
            if (match.partOfDay != null && part == null) {
                part = match.partOfDay;
                vagueLabel = match.vagueLabel;
            }
        }
        if (date == null && time == null && part == null) {
            return new Result(null, false, false, false, Collections.emptyList(), "", 30, spans);
        }

        boolean explicit = time != null || part != null;
        // Only an explicit clock time (or EOD/noon/midnight) counts as confirmed;
        // vague parts of day ("evening", "morning") or date-only expressions require confirmation!
        boolean confirmed = time != null;
        if (time != null && part != null) time = fitToPartOfDay(time, part, cleaned);
        if (time == null) time = part != null ? part : config.time("nlp.time.default");

        List<String> suggestions = Collections.emptyList();
        if (!confirmed) {
            if (vagueLabel != null) {
                suggestions = suggestionsFor(vagueLabel);
                String vagueNote = "Vague time ('" + vagueLabel + "') — choose a time to confirm";
                note = (note == null || note.isEmpty()) ? vagueNote : note + " • " + vagueNote;
            } else {
                suggestions = Arrays.asList("09:00", "13:00", "17:00", "19:00");
                String dateNote = "No specific time mentioned — please pick a time";
                note = (note == null || note.isEmpty()) ? dateNote : note + " • " + dateNote;
            }
        }

        if (date == null) {
            date = now.toLocalDate();
            if (!date.atTime(time).isAfter(now)) date = date.plusDays(1);
        } else if (!explicit && date.equals(now.toLocalDate()) && !date.atTime(time).isAfter(now)) {
            // "today" with no time, received after the default hour
            time = config.time("nlp.time.endOfDay");
            if (!date.atTime(time).isAfter(now)) time = LocalTime.of(23, 59);
        }
        return new Result(date.atTime(time), explicit, confirmed, ambiguousDate,
                suggestions, note, durationMinutes, spans);
    }

    private static List<String> suggestionsFor(String vagueLabel) {
        switch (vagueLabel) {
            case "morning": return Arrays.asList("08:00", "09:00", "10:00", "11:00");
            case "lunch": return Arrays.asList("12:30", "13:00", "13:30");
            case "afternoon": return Arrays.asList("13:00", "14:00", "15:00", "16:00");
            case "evening": return Arrays.asList("16:00", "17:00", "18:00", "19:00");
            case "night": return Arrays.asList("20:00", "21:00", "22:00");
            default: return Arrays.asList("09:00", "13:00", "17:00", "19:00");
        }
    }

    /** "8 in the evening" means 20:00. */
    private static LocalTime fitToPartOfDay(LocalTime time, LocalTime part, String text) {
        boolean stated = text.matches("(?is).*\\d\\s*[ap]\\.?m.*");
        if (!stated && part.getHour() >= 12 && time.getHour() < 12) return time.plusHours(12);
        if (!stated && part.getHour() < 12 && time.getHour() >= 12) return time.minusHours(12);
        return time;
    }

    private static String blank(String text) {
        char[] chars = text.toCharArray();
        Matcher m = NOT_TEMPORAL.matcher(text);
        while (m.find()) {
            // ISO and numeric dates (with a following time) look like digit runs; keep them.
            if (m.group().matches("(?s)(?:\\d{4}-\\d{1,2}-\\d{1,2}|\\d{1,2}-\\d{1,2}-\\d{4}).*")) continue;
            for (int i = m.start(); i < m.end(); i++) chars[i] = '_';
        }
        return new String(chars);
    }

    private static boolean overlaps(boolean[] used, int start, int end) {
        for (int i = start; i < end; i++) if (used[i]) return true;
        return false;
    }

    private static int num(Matcher m, int group) { return Integer.parseInt(m.group(group)); }

    private static String lower(Matcher m, int group) { return m.group(group).toLowerCase(Locale.ROOT); }

    private int amount(String word) {
        Integer known = numbers.get(word.toLowerCase(Locale.ROOT));
        return known != null ? known : Integer.parseInt(word);
    }

    private static boolean offset(Match x, LocalDateTime now, int amount, String unit) {
        String u = unit.toLowerCase(Locale.ROOT);
        if (u.startsWith("mi") || u.startsWith("h")) {
            LocalDateTime then = u.startsWith("mi") ? now.plusMinutes(amount) : now.plusHours(amount);
            x.date = then.toLocalDate();
            x.time = then.toLocalTime().withSecond(0).withNano(0);
        } else if (u.startsWith("d")) {
            x.date = now.toLocalDate().plusDays(amount);
        } else if (u.startsWith("w")) {
            x.date = now.toLocalDate().plusWeeks(amount);
        } else {
            x.date = now.toLocalDate().plusMonths(amount);
        }
        return true;
    }

    private static boolean day(Match x, LocalDate date) {
        x.date = date;
        return true;
    }

    private static boolean date(Match x, int year, int month, int day) {
        try {
            x.date = LocalDate.of(year, month, day);
            return true;
        } catch (DateTimeException invalid) {
            return false;
        }
    }

    private static boolean yearless(Match x, LocalDateTime now, int month, int day) {
        if (!date(x, now.getYear(), month, day)) return false;
        return !x.date.isBefore(now.toLocalDate()) || date(x, now.getYear() + 1, month, day);
    }

    private static boolean dayOfMonth(Match x, LocalDateTime now, int day) {
        LocalDate month = now.toLocalDate().withDayOfMonth(1);
        if (day < now.getDayOfMonth()) month = month.plusMonths(1);
        return date(x, month.getYear(), month.getMonthValue(), day);
    }

    private static boolean weekday(Match x, LocalDateTime now, String qualifier, int isoDay, String expr) {
        DayOfWeek target = DayOfWeek.of(isoDay);
        boolean todayAllowed = qualifier != null && qualifier.equalsIgnoreCase("this");
        LocalDate resolved = now.toLocalDate().with(todayAllowed
                ? TemporalAdjusters.nextOrSame(target) : TemporalAdjusters.next(target));
        if (qualifier != null && qualifier.equalsIgnoreCase("next")
                && resolved.isAfter(now.toLocalDate())
                && Duration.between(now.toLocalDate().atStartOfDay(), resolved.atStartOfDay()).toDays() <= 7) {
            x.note = "Interpreted '" + expr.trim() + "' as " + resolved.format(NOTE_DATE);
        }
        return day(x, resolved);
    }

    private static boolean fixed(Match x, LocalTime time) {
        x.time = time;
        return true;
    }

    private boolean clockRange(Match x, int h1, String m1, String mer1, int h2, String m2, String mer2) {
        String startMeridiem = mer1 != null ? mer1 : mer2;
        if (!clock(x, h1, m1, startMeridiem)) return false;
        LocalTime start = x.time;
        Match endMatch = new Match(0, 0);
        if (clock(endMatch, h2, m2, mer2)) {
            int mins = (int) Duration.between(start, endMatch.time).toMinutes();
            if (mins > 0 && mins <= 720) x.durationMinutes = mins;
        }
        return true;
    }

    private boolean clock(Match x, int hour, String minuteText, String meridiem) {
        int minute = minuteText == null ? 0 : Integer.parseInt(minuteText);
        if (hour > 23 || (meridiem != null && (hour < 1 || hour > 12))) return false;
        if (meridiem != null) {
            hour %= 12;
            if (meridiem.equalsIgnoreCase("p")) hour += 12;
        } else if (hour >= 1 && hour <= config.integer("nlp.time.bareHourPmUpTo")) {
            hour += 12;
        }
        return fixed(x, LocalTime.of(hour, minute));
    }
}
