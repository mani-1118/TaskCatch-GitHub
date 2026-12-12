package com.taskcatch.nlp;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.regex.Pattern;

/** Shared helpers for matching whole words and phrases across Latin and Indic scripts. */
final class Words {
    private Words() { }

    /** Regex alternation of the given phrases, longest first so longer phrases win. */
    static String alternation(Collection<String> phrases) {
        List<String> sorted = new ArrayList<>(phrases);
        sorted.sort((a, b) -> b.length() - a.length());
        StringBuilder regex = new StringBuilder("(?:");
        for (String phrase : sorted) {
            if (regex.length() > 3) regex.append('|');
            regex.append(Pattern.quote(phrase));
        }
        // An empty list must match nothing.
        return sorted.isEmpty() ? "(?!)" : regex.append(')').toString();
    }

    static Pattern anyOf(Collection<String> phrases) {
        // "\p{M}" must be included in boundaries so Indic vowel signs/matras don't break word edges.
        return Pattern.compile(
                "(?:(?<![\\p{L}\\p{M}\\p{N}])|(?=[^\\p{L}\\p{M}\\p{N}]))"
                        + alternation(phrases)
                        + "(?![\\p{L}\\p{M}\\p{N}])",
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    static boolean contains(Pattern pattern, String text) { return pattern.matcher(text).find(); }

    static String normalise(String text) {
        if (text == null) return "";
        String cleaned = text.replace('’', '\'').replace('‘', '\'').replace('\u00A0', ' ');
        StringBuilder out = new StringBuilder(cleaned.length());
        for (int i = 0; i < cleaned.length(); i++) {
            char ch = cleaned.charAt(i);
            int digit = indicDigitValue(ch);
            out.append(digit >= 0 ? (char) ('0' + digit) : ch);
        }
        return out.toString();
    }

    private static int indicDigitValue(char ch) {
        if (ch >= '\u0966' && ch <= '\u096F') return ch - '\u0966'; // Devanagari (Hindi/Marathi)
        if (ch >= '\u09E6' && ch <= '\u09EF') return ch - '\u09E6'; // Bengali
        if (ch >= '\u0BE6' && ch <= '\u0BEF') return ch - '\u0BE6'; // Tamil
        if (ch >= '\u0C66' && ch <= '\u0C6F') return ch - '\u0C66'; // Telugu
        if (ch >= '\u0CE6' && ch <= '\u0CEF') return ch - '\u0CE6'; // Kannada
        if (ch >= '\u0D66' && ch <= '\u0D6F') return ch - '\u0D66'; // Malayalam
        return -1;
    }
}
