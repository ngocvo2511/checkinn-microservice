package com.example.aiagent.nlu;

import java.util.*;

/** Complete bounded comparison grammar. No IDs or arbitrary suffixes are accepted. */
public final class ComparisonRouting {
    public record Reference(List<Integer> ordinals, List<String> names) {
        public Reference { ordinals = List.copyOf(ordinals); names = List.copyOf(names); }
    }
    private static final String ORDINAL = "(dau tien|thu nhat|thu hai|thu ba|thu tu|thu nam|(?:thu|so) [1-9])";
    private ComparisonRouting() {}
    /** Zero-based ordinal; words cover the bounded five-card result page, digits allow an out-of-range selection failure. */
    private static int ordinal(String word) {
        return switch (word) {
            case "dau tien", "thu nhat" -> 0; case "thu hai" -> 1; case "thu ba" -> 2; case "thu tu" -> 3; case "thu nam" -> 4;
            default -> Integer.parseInt(word.substring(word.length() - 1)) - 1;
        };
    }
    public static boolean candidate(String raw) {
        String s = VietnameseParser.normalize(raw);
        return s.contains("so sanh") || s.contains("re hon") || s.contains("phu hop hon");
    }
    public static Optional<Reference> parse(String raw) {
        String s = VietnameseParser.normalize(raw).replaceAll("[.?!]+$", "");
        if (s.equals("hai khach san vua roi, cai nao phu hop hon")
                || s.equals("so sanh hai khach san vua roi")
                || s.equals("so sanh khach san thu nhat va khach san thu hai"))
            return Optional.of(new Reference(s.contains("thu nhat") ? List.of(0, 1) : List.of(), List.of()));
        if (s.matches("so sanh (?:gia va danh gia cua )?hai khach san dau tien")
                || s.equals("so sanh khach san thu nhat va thu hai")) return Optional.of(new Reference(List.of(0, 1), List.of()));
        if (s.matches("so sanh (?:(?:gia va danh gia|thong tin chi tiet) (?:cua )?)?hai khach san (?:vua tim|do)")
                || s.equals("khach san nao phu hop hon")) return Optional.of(new Reference(List.of(), List.of()));
        // Bounded pair of explicit result ordinals. Syntax only: identity, range and distinctness are resolved
        // against the backend-issued result set; a repeated ordinal is not two entities and stays a clarification.
        var pair = java.util.regex.Pattern.compile("so sanh (?:gia va danh gia cua )?khach san " + ORDINAL + " (?:va|voi) (?:khach san )?" + ORDINAL).matcher(s);
        if (pair.matches()) {
            int first = ordinal(pair.group(1)), second = ordinal(pair.group(2));
            return first == second ? Optional.empty() : Optional.of(new Reference(List.of(first, second), List.of()));
        }
        var m = java.util.regex.Pattern.compile("khach san [\"“]([^\"”]{1,200})[\"”] hay [\"“]([^\"”]{1,200})[\"”] re hon").matcher(s);
        if (m.matches()) return Optional.of(new Reference(List.of(), List.of(m.group(1), m.group(2))));
        m = java.util.regex.Pattern.compile("khach san ([a-z0-9 ]{1,200}) hay ([a-z0-9 ]{1,200}) re hon").matcher(s);
        if (m.matches()) return Optional.of(new Reference(List.of(), List.of(m.group(1), m.group(2))));
        return Optional.empty();
    }
}
