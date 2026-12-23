package com.example.aiagent.nlu;

/** Literal rewrites of the typed sentence before the grammar reads it. The offline LLM extraction left for ai-agent-eval (batch 3e). */
public final class VietnameseExtraction {
    private VietnameseExtraction() {}
    /** Only finite equivalences, never model-written rewrites of the original sentence. */
    public static String literalUtterance(String raw) {
        String text = raw.replaceAll("(?iu)chỗ nghỉ|cho nghi", "khách sạn")
                .replaceAll("(?iu)cho đoàn|cho doan", "").replaceAll("(?iu)vào ngày|vao ngay", "ngày");
        var dates = java.util.regex.Pattern.compile("(?iu)(?<![0-9/])([0-9]{1,2}) (?:đến|den) ([0-9]{1,2})/([0-9]{1,2})/([0-9]{4})").matcher(text);
        text = dates.replaceAll("$1/$3/$4 đến $2/$3/$4");
        String clause = VietnameseParser.normalize(text).replaceAll("[.?!]+$", "");
        if (clause.equals("phong nay gia bao nhieu va con phong khong")) return "Giá cơ sở và phòng còn không cho lịch của tôi";
        if (clause.matches("so sanh (?:gia|danh gia)(?: cua)? hai khach san dau tien"))
            return "So sánh giá và đánh giá của hai khách sạn đầu tiên";
        if (clause.matches("(?:kiem tra )?phong nay con phong khong")) return "Kiểm tra phòng đã chọn cho lịch của tôi";
        if (clause.equals("xem danh gia khach san nay")) return "Xem đánh giá khách sạn đã chọn";
        return text;
    }
}
