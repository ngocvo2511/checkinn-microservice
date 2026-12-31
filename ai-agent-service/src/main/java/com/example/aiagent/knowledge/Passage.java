package com.example.aiagent.knowledge;

/** A text of the help center or of one hotel. {@code score} is 0 to 1 on one scale for all passages; hotel passages have no title. */
public record Passage(String source, Type type, String title, String content, double score) {
    public enum Type {
        HELP("Trung tâm trợ giúp"), HOTEL("Giới thiệu khách sạn"), AMENITY("Tiện nghi khách sạn"), ROOM("Thông tin phòng"),
        POLICY("Chính sách và hỏi đáp của khách sạn"), NEARBY("Địa điểm lân cận");

        private final String label;

        Type(String label) { this.label = label; }
    }

    private static final String HELP_SOURCE = "help:";

    public String name() { return title != null ? title : type.label; }

    /** Id of the help article, or null for a hotel passage. */
    public String articleId() { return type == Type.HELP ? source.substring(HELP_SOURCE.length()) : null; }

    public boolean wellFormed() {
        return source != null && !source.isBlank() && type != null && content != null && !content.isBlank() && score >= 0 && score <= 1
                && (type != Type.HELP || title != null && !title.isBlank() && source.startsWith(HELP_SOURCE) && source.length() > HELP_SOURCE.length());
    }

    @Override public String toString() { return "Passage[type=" + type + "]"; }
}
