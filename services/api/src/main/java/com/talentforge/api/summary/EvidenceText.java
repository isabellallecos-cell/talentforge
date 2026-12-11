package com.talentforge.api.summary;

import java.util.regex.Pattern;

/**
 * Cleans reviewer-written text before it reaches a model: control characters
 * become spaces, whitespace collapses, contact details are masked and the
 * length is bounded. The text stays untrusted data; cleaning only keeps
 * personal contact details and oversized input out of prompts.
 */
public final class EvidenceText {

    private static final Pattern CONTROL = Pattern.compile("[\\p{Cc}\\p{Cf}]");
    private static final Pattern EMAIL = Pattern.compile("[\\w.+-]+@[\\w-]+(\\.[\\w-]+)+");
    private static final Pattern URL = Pattern.compile("(?i)\\b(?:https?://|www\\.)\\S+");
    // Seven or more digits, optionally separated by spaces, dots, dashes or brackets, with an optional +.
    private static final Pattern PHONE = Pattern.compile("\\+?\\d(?:[\\s().-]?\\d){6,}");
    private static final Pattern SPACES = Pattern.compile("\\s+");

    private EvidenceText() {
    }

    public static String clean(String raw, int maxCodePoints) {
        if (raw == null) {
            return null;
        }
        String text = CONTROL.matcher(raw).replaceAll(" ");
        text = EMAIL.matcher(text).replaceAll("[email]");
        text = URL.matcher(text).replaceAll("[link]");
        text = PHONE.matcher(text).replaceAll("[phone]");
        text = SPACES.matcher(text).replaceAll(" ").strip();
        if (text.isEmpty()) {
            return null;
        }
        if (text.codePointCount(0, text.length()) > maxCodePoints) {
            int end = text.offsetByCodePoints(0, maxCodePoints - 1);
            text = text.substring(0, end).stripTrailing() + "…";
        }
        return text;
    }
}
