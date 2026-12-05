package com.example.aiagent.nlu;

import java.util.regex.Pattern;

/**
 * D1: masks phone numbers and e-mail addresses before the current sentence leaves the process. Applied to the only text
 * sent to the extraction model (the current sentence and the current criteria values); never to local regex input.
 */
public final class PiiRedactor {
    public static final String EMAIL_MASK = "[EMAIL]";
    public static final String PHONE_MASK = "[SĐT]";
    private static final Pattern EMAIL = Pattern.compile("(?iu)[\\p{L}0-9._%+-]{1,64}@[\\p{L}0-9-]{1,63}(?:\\.[\\p{L}0-9-]{1,63})+");
    /** Vietnamese and international numbers: 9–15 digits, optional +, separated by spaces, dots or dashes. */
    private static final Pattern PHONE = Pattern.compile("(?<![0-9/])(?:\\+|00)?[0-9](?:[ .-]?[0-9]){8,14}(?![0-9/])");
    private PiiRedactor() {}
    public static String redact(String text) {
        if (text == null) return null;
        String masked = EMAIL.matcher(text).replaceAll(EMAIL_MASK);
        return PHONE.matcher(masked).replaceAll(PHONE_MASK);
    }
}
