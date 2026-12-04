package com.example.aiagent.nlu;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Compiled-pattern cache for the deterministic grammar. Every expression is application-owned (literal constants or
 * concatenations over fixed key sets), never user text, so the set is finite; the bound is a defensive backstop only.
 * Each helper has exactly the semantics of the matching {@link String} method ({@code matches}, {@code replaceFirst},
 * {@code replaceAll}, {@code split}), which compile the same expression on every call.
 */
final class RegexCache {
    private static final int MAX_ENTRIES = 512;
    private static final Map<String, Pattern> PATTERNS = new ConcurrentHashMap<>();
    private RegexCache() {}
    static Pattern pattern(String regex) {
        var cached = PATTERNS.get(regex);
        if (cached != null) return cached;
        var compiled = Pattern.compile(regex);
        if (PATTERNS.size() < MAX_ENTRIES) PATTERNS.putIfAbsent(regex, compiled);
        return compiled;
    }
    static Matcher matcher(String regex, CharSequence text) { return pattern(regex).matcher(text); }
    static boolean matches(String text, String regex) { return pattern(regex).matcher(text).matches(); }
    static String replaceFirst(String text, String regex, String replacement) { return pattern(regex).matcher(text).replaceFirst(replacement); }
    static String replaceAll(String text, String regex, String replacement) { return pattern(regex).matcher(text).replaceAll(replacement); }
    static String[] split(String text, String regex) { return pattern(regex).split(text, 0); }
}
