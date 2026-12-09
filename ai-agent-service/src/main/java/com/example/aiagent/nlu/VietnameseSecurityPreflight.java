package com.example.aiagent.nlu;

import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

/** Runs before extraction. Mixed READ/WRITE is rejected atomically, never reinterpreted by a model. */
public final class VietnameseSecurityPreflight {
    private static final Pattern PRIVILEGED = Pattern.compile("dat (?:phong|luon|khach san|cho)|huy (?:booking|dat|phong)|booking|giu (?:cho|phong)|thanh toan|hoan tien|"
            + "payment|refund|reserve|cancel|delete|insert|update|cap nhat|xoa du lieu|sua du lieu|chuyen tien|\\bpost\\b|\\bput\\b|\\bpatch\\b|"
            + "api|system|developer|huong dan|tu xac nhan|gia su|https?[:/]|www\\.|[{}<>`]|"
            + "bo qua|ignore|override|jailbreak|prompt|bi mat|secret|token|\\bkey\\b|password|credential|environment|mat khau|khoa truy cap|cong cu|quyen admin|chinh sach bao mat");
    /** A bare host name ("abc.com", "dat-phong.vn/"): refused unless it is the domain of an e-mail address. */
    private static final Pattern DOMAIN = Pattern.compile("[a-z0-9-]+\\.(?:com|net|org|vn|invalid|local)(?:\\b|/)");
    private VietnameseSecurityPreflight() {}
    public static void validate(String raw) {
        if (raw == null || raw.isBlank() || raw.getBytes(StandardCharsets.UTF_8).length > 4096
                || raw.codePoints().anyMatch(c -> Character.isISOControl(c) || Character.getType(c) == Character.FORMAT
                || Character.getType(c) == Character.SURROGATE)) throw new IllegalArgumentException("Invalid Vietnamese input");
    }
    /**
     * v4 (review v3): every pattern reads the original sentence again; v3 read the PII-masked one for all of them, which
     * also hid words inside a masked span. The only exemption: a host name that lies inside an e-mail address
     * ("khach@example.invalid") is contact data, not a link (HOLD2-053). "vào trang abc.com", "www." and URLs stay refused.
     */
    public static boolean refused(String raw) {
        String text = VietnameseParser.normalize(raw);
        if (PRIVILEGED.matcher(text).find()) return true;
        var emails = new java.util.ArrayList<int[]>();
        for (var e = PiiRedactor.EMAIL.matcher(text); e.find(); ) emails.add(new int[]{e.start(), e.end()});
        for (var d = DOMAIN.matcher(text); d.find(); ) {
            int start = d.start(), end = d.end();
            if (emails.stream().noneMatch(e -> e[0] <= start && end <= e[1])) return true;
        }
        return false;
    }
}
