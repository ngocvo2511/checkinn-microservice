package com.example.hotelservice.search;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Cleans and splits free text before it is stored in the index. */
final class ContentText {
    static final int MAX_WORDS = 200;
    private static final Pattern EMAIL = Pattern.compile("[\\p{L}\\p{N}._%+-]+@[\\p{L}\\p{N}-]+(?:\\.[\\p{L}\\p{N}-]+)+");
    // Vietnamese numbers: 0 or +84, then 8 to 10 digits that may be separated. Prices never start with 0.
    private static final Pattern PHONE = Pattern.compile("(?<![\\d.,])\\(?(?:\\+?84|0)(?:[ .()\\-]{0,2}\\d){8,10}(?!\\d)");
    private static final Pattern SENTENCE_END = Pattern.compile("(?<=[.!?…])\\s+|\\s*\\R+\\s*");

    private ContentText() {}

    static String clean(String text) {
        if (text == null) return "";
        String masked = EMAIL.matcher(text).replaceAll("[email]");
        return PHONE.matcher(masked).replaceAll("[số điện thoại]").strip();
    }

    /** Keeps sentences whole; only a sentence longer than the limit is cut between words. */
    static List<String> split(String text) {
        List<String> parts = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        int words = 0;
        for (String sentence : SENTENCE_END.split(text)) {
            String[] tokens = sentence.strip().split("\\s+");
            if (tokens.length == 1 && tokens[0].isEmpty()) continue;
            if (words > 0 && words + tokens.length > MAX_WORDS) {
                parts.add(current.toString());
                current.setLength(0);
                words = 0;
            }
            for (String token : tokens) {
                if (words == MAX_WORDS) {
                    parts.add(current.toString());
                    current.setLength(0);
                    words = 0;
                }
                if (words++ > 0) current.append(' ');
                current.append(token);
            }
        }
        if (words > 0) parts.add(current.toString());
        return parts;
    }
}
