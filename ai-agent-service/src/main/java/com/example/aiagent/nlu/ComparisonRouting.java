package com.example.aiagent.nlu;

import java.util.*;

/**
 * Comparison routing. The deterministic comparison grammar is retired: phase 10 step 3 batch 2 drafted the removal of the
 * explicit ordinal pair (inventory R028) and the name pair (R029, R030), and contract C1 (prompt v4-r5, decision 2026-12-19)
 * retires them with "the first two" (R026), "the two just found / those two" (R027) and the fixed literals ("hai khách sạn
 * vừa rồi, cái nào phù hợp hơn", "so sánh hai khách sạn vừa rồi", "khách sạn nào phù hợp hơn"). A comparison sentence now asks
 * again under DETERMINISTIC; HYBRID v4 reads it as {@code compare} (ORDINAL / NAME item references, or one FIRST_TWO /
 * CURRENT_PAIR group reference), and only code maps it to the cards issued by this application.
 */
public final class ComparisonRouting {
    /** Zero-based result ordinals; empty = exactly the two cards of the current result set. Built by code only. */
    public record Reference(List<Integer> ordinals) {
        public Reference { ordinals = List.copyOf(ordinals); }
    }
    private ComparisonRouting() {}
    /** A sentence about comparing results (plain text checks, no grammar): asked again by the deterministic resolver. */
    public static boolean candidate(String raw) {
        String s = VietnameseParser.normalize(raw);
        return s.contains("so sanh") || s.contains("re hon") || s.contains("phu hop hon");
    }
}
