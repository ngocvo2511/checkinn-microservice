package com.example.aiagent.nlu;

import java.util.*;

/**
 * Comparison grammar for the sentences HYBRID v4 cannot express. No IDs or arbitrary suffixes are accepted.
 * Phase 10 step 3 batch 2: an explicit pair of result ordinals (inventory R028) and a pair of hotel names (R029, R030) are no
 * longer read here: they ask again under DETERMINISTIC, and HYBRID v4 reads them as {@code compare} (ORDINAL / NAME item
 * references that code maps to result cards). "The first two" (R026) and "the two just found" (R027) stay: a v4 ORDINAL
 * reference must state exactly one ordinal in its span, so v4 has no reading with the same effect.
 */
public final class ComparisonRouting {
    /** Zero-based result ordinals; empty = exactly the two cards of the current result set. */
    public record Reference(List<Integer> ordinals) {
        public Reference { ordinals = List.copyOf(ordinals); }
    }
    private ComparisonRouting() {}
    public static boolean candidate(String raw) {
        String s = VietnameseParser.normalize(raw);
        return s.contains("so sanh") || s.contains("re hon") || s.contains("phu hop hon");
    }
    public static Optional<Reference> parse(String raw) {
        String s = VietnameseParser.normalize(raw).replaceAll("[.?!]+$", "");
        if (s.equals("hai khach san vua roi, cai nao phu hop hon")
                || s.equals("so sanh hai khach san vua roi")) return Optional.of(new Reference(List.of()));
        if (s.matches("so sanh (?:gia va danh gia cua )?hai khach san dau tien")) return Optional.of(new Reference(List.of(0, 1)));
        if (s.matches("so sanh (?:(?:gia va danh gia|thong tin chi tiet) (?:cua )?)?hai khach san (?:vua tim|do)")
                || s.equals("khach san nao phu hop hon")) return Optional.of(new Reference(List.of()));
        return Optional.empty();
    }
}
