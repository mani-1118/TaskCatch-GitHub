package com.taskcatch.nlp;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Lightweight offline detector for English and major Indian languages
 * (Telugu, Hindi, Tamil, Kannada, Malayalam, Bengali, Marathi) across
 * native scripts, Romanized transliteration, and mixed-language messages.
 */
public final class LanguageDetector {
    private static final Set<String> MARATHI_SCRIPT_MARKERS = new HashSet<>(Arrays.asList(
            "आहे", "नाही", "उद्या", "मला", "तुम्ही", "करा", "पाठवा", "सांगा", "भरा", "घ्या", "द्या",
            "भेटूया", "आठवण", "तातडीचे", "गरजेचे", "सकाळी", "दुपारी", "संध्याकाळी", "रात्री", "कृपया"
    ));

    private static final Set<String> HINDI_ROMAN = new HashSet<>(Arrays.asList(
            "kal", "aaj", "parso", "subah", "shaam", "dopahar", "raat", "baje",
            "bhejo", "bhejna", "karo", "karna", "dena", "lena", "milna", "milo",
            "yaad", "jama", "bharo", "zaroori", "jaruri", "kripya", "abhi", "hai", "hain", "mujhe"
    ));
    private static final Set<String> MARATHI_ROMAN = new HashSet<>(Arrays.asList(
            "udya", "pathva", "pathav", "karaycha", "karayche", "bhetuya", "aathvan",
            "sakaal", "sakali", "dupari", "sandhyakali", "krupaya", "aahe", "mala", "sanga", "bhara"
    ));
    private static final Set<String> TELUGU_ROMAN = new HashSet<>(Arrays.asList(
            "repu", "ellundi", "eroju", "ivala", "ivvala", "pampu", "pampinchu", "pampandi",
            "cheyyi", "cheyandi", "cheyali", "ivvu", "ivvandi", "kaluddam", "kalavali",
            "gurthu", "gurtu", "dayachesi", "tappakunda", "avasaram", "udayam", "sayantram", "gantalaku"
    ));
    private static final Set<String> TAMIL_ROMAN = new HashSet<>(Arrays.asList(
            "naalai", "naalaikku", "inniku", "indru", "anuppu", "anuppunga", "seiyunga",
            "seiyanum", "kodunga", "vaangunga", "sandhippom", "ninaivootu", "dayavuseidhu",
            "kaalai", "maalai", "madhiyam", "iravu", "venum", "manikku"
    ));
    private static final Set<String> KANNADA_ROMAN = new HashSet<>(Arrays.asList(
            "naale", "ivattu", "naadiddu", "kalisi", "kalisu", "maadi", "maadu", "maadbeku",
            "kodi", "tagolli", "bhetiyagona", "nenapisu", "dayavittu", "turtu", "beku",
            "beligge", "sanje", "madhyahna", "gantege"
    ));
    private static final Set<String> MALAYALAM_ROMAN = new HashSet<>(Arrays.asList(
            "naale", "innu", "mattannaal", "ayakkuka", "ayakku", "cheyyu", "cheyyanam",
            "tharu", "kaanaam", "ormippikku", "adaykku", "dayavaayi", "athyavashyam",
            "venam", "raavile", "vaikunneram", "uchaykku", "manikku"
    ));
    private static final Set<String> BENGALI_ROMAN = new HashSet<>(Arrays.asList(
            "aajke", "kalke", "porshu", "pathao", "pathan", "koro", "korun", "korbo",
            "joma", "doya", "joruri", "dorkar", "sokal", "dupur", "sondhya", "bikal", "raate"
    ));

    private LanguageDetector() { }

    public static String detect(String text) {
        if (text == null || text.trim().isEmpty()) return "English";
        int telugu = 0, devanagari = 0, tamil = 0, kannada = 0, malayalam = 0, bengali = 0, latin = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= '\u0C00' && c <= '\u0C7F') telugu++;
            else if (c >= '\u0900' && c <= '\u097F') devanagari++;
            else if (c >= '\u0B80' && c <= '\u0BFF') tamil++;
            else if (c >= '\u0C80' && c <= '\u0CFF') kannada++;
            else if (c >= '\u0D00' && c <= '\u0D7F') malayalam++;
            else if (c >= '\u0980' && c <= '\u09FF') bengali++;
            else if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')) latin++;
        }
        String suffix = latin > 4 ? " (Mixed)" : "";
        if (telugu > 0) return "Telugu" + suffix;
        if (tamil > 0) return "Tamil" + suffix;
        if (kannada > 0) return "Kannada" + suffix;
        if (malayalam > 0) return "Malayalam" + suffix;
        if (bengali > 0) return "Bengali" + suffix;
        if (devanagari > 0) {
            boolean isMarathi = text.indexOf('\u0933') >= 0; // Marathi ळ
            if (!isMarathi) {
                for (String marker : MARATHI_SCRIPT_MARKERS) {
                    if (text.contains(marker)) {
                        isMarathi = true;
                        break;
                    }
                }
            }
            return (isMarathi ? "Marathi" : "Hindi") + suffix;
        }

        String[] tokens = text.toLowerCase(Locale.ROOT).split("[^a-z]+");
        int hi = 0, mr = 0, te = 0, ta = 0, kn = 0, ml = 0, bn = 0;
        for (String tok : tokens) {
            if (tok.isEmpty()) continue;
            if (MARATHI_ROMAN.contains(tok)) mr++;
            if (HINDI_ROMAN.contains(tok)) hi++;
            if (TELUGU_ROMAN.contains(tok)) te++;
            if (TAMIL_ROMAN.contains(tok)) ta++;
            if (KANNADA_ROMAN.contains(tok)) kn++;
            if (MALAYALAM_ROMAN.contains(tok)) ml++;
            if (BENGALI_ROMAN.contains(tok)) bn++;
        }
        int max = Math.max(Math.max(Math.max(hi, mr), Math.max(te, ta)), Math.max(Math.max(kn, ml), bn));
        if (max == 0) return "English";
        if (mr == max && mr >= hi) return "Marathi (Romanized)";
        if (te == max) return "Telugu (Romanized)";
        if (ta == max) return "Tamil (Romanized)";
        if (kn == max) return "Kannada (Romanized)";
        if (ml == max) return "Malayalam (Romanized)";
        if (bn == max) return "Bengali (Romanized)";
        return "Hindi (Romanized)";
    }
}
