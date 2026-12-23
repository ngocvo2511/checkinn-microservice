package com.example.aiagent.nlu;

/** Browse routing and punctuation normalization only. */
public final class ReadIntentRouting {
    private ReadIntentRouting() {}
    /** R072 remains the punctuation strip for checking other visible card names, never a routing decision. */
    public static String selectedReferenceCandidate(String raw) {
        return VietnameseParser.normalize(raw).replaceAll("[.?!]+$", "");
    }
    /** Only a parsed hotel discovery request may use D1; never a target/availability/WRITE question. */
    public static boolean automaticBrowseCandidate(String raw) {
        String text = VietnameseParser.normalize(raw);
        return text.matches("(?:tim|co|cho (?:toi|minh) xem) khach san.*")
                && !text.matches(".*(?:kiem tra|con phong|ton phong|khach san nay|da chon|chi tiet|dat phong|so sanh).*?");
    }

}
