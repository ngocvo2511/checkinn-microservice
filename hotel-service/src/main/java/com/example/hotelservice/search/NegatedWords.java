package com.example.hotelservice.search;

import java.util.List;
import java.util.Set;

/** Finds the words that a Vietnamese phrase denies: "hồ bơi" in "không có hồ bơi". */
final class NegatedWords {
    // Guests often write without punctuation, so a denial cannot run on forever.
    private static final int REACH = 8;
    private static final Set<String> CUES = Set.of("không", "khong", "chưa", "chẳng", "thiếu", "cấm");
    /** Words that start like a denial but are not one: space, air, free of charge, children, less than. */
    private static final Set<String> NOT_DENIALS = Set.of(
            "không gian", "không khí", "không chỉ", "không thiếu", "không kém", "không thua", "không ngừng", "không lo", "không sợ",
            "không thu", "không tính", "không mất", "không tốn", "không phụ", "không tới", "không đến", "không đầy",
            "khong gian", "khong khi", "khong chi",
            "chưa đầy", "chưa tới", "chưa đến", "chưa kể", "chưa từng", "thiếu nhi", "thiếu niên", "cấm thành");
    private static final Set<String> TURNS = Set.of("nhưng", "mà", "nên", "vì", "chỉ", "vẫn", "còn", "bù", "đổi");

    private NegatedWords() {}

    /** Whether the phrase opens with a denial, as in the answer "Không có". */
    static boolean opensWithDenial(List<String> words) {
        return !words.isEmpty() && denies(words, 0);
    }

    static boolean[] in(List<String> words) {
        var negated = new boolean[words.size()];
        int left = 0;
        boolean justOpened = false;
        for (int i = 0; i < negated.length; i++) {
            boolean comparison = words.get(i).equals("là") && i > 0 && words.get(i - 1).equals("hơn");
            if (comparison || denies(words, i)) {
                left = REACH;
                justOpened = true;
                continue;
            }
            // "không còn phòng": right after the cue these words belong to the denial.
            if (!justOpened && TURNS.contains(words.get(i))) left = 0;
            justOpened = false;
            negated[i] = left-- > 0;
        }
        return negated;
    }

    private static boolean denies(List<String> words, int i) {
        if (!CUES.contains(words.get(i))) return false;
        if (i > 0 && NOT_DENIALS.contains(words.get(i - 1) + " " + words.get(i))) return false;
        if (i + 1 < words.size() && NOT_DENIALS.contains(words.get(i) + " " + words.get(i + 1))) return false;
        // "không quá xa biển" and "không quá 5 phút đi bộ" say that something is near.
        var next = words.subList(i + 1, Math.min(i + 3, words.size()));
        return !next.contains("xa") && (next.size() < 2 || !Character.isDigit(next.get(1).charAt(0)));
    }
}
