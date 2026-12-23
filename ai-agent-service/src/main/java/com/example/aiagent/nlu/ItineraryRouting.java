package com.example.aiagent.nlu;

import java.util.regex.Pattern;

/** Decides from fixed wording whether a message is about an itinerary; anything unclear stays with the hotel flow. */
public final class ItineraryRouting {

    private static final Pattern REQUEST = Pattern.compile("(?<![a-z])(?:lich trinh|itinerary|lich (?:tham quan|di choi|du lich)|(?:ke hoach|plan) (?:chuyen di|du lich|di choi|tham quan|di (?!cong tac)|[0-9]+ ngay)|"
            + "(?:len|lap|lam|soan) (?:plan|ke hoach)(?! (?:kinh doanh|cong tac|hop))|xep lich (?:di|tham quan|[0-9]))");
    private static final Pattern HOTEL_SEARCH = Pattern.compile("(?<![a-z])(?:tim|kiem|xem|goi y|can|dat|thue|co|loc|so sanh)(?: [a-z0-9]+){0,4} (?:khach san|homestay|resort|villa|nha nghi|can ho|cho nghi|cho o|cho luu tru|phong)(?![a-z])");
    private static final Pattern HOTEL_CRITERIA = Pattern.compile("(?<![a-z])(?:gia|gioi han|bo loc|loc|sao|khach san|homestay|resort|villa|phong|nguoi|tre em|tien ich|tien nghi|wifi|ho boi|be boi|bai do xe|an sang|dia diem|ten|danh gia|tieu chi|"
            + "ngan sach|cho nghi|cho o|loai hinh|yeu cau|dieu kien|lua chon|so sanh|nhan phong|tra phong|[0-9]+k|trieu|dem|spa|gym|thang may|dieu hoa)(?![a-z])");
    private static final Pattern SAVE = Pattern.compile("(?<![a-z])(?:luu|ghi lai|chot)(?: (?:lai|giup|cho|minh|toi|em|luon|di|vao))* ?(?:lich trinh|lich|ke hoach|chuyen di|plan|no|nay)?(?: nay| lai| giup minh| cho minh| di| nhe| nha| luon)*[.!?]*$");
    private static final Pattern VIEW = Pattern.compile("(?<![a-z])(?:xem|mo|cho xem|hien|dau)(?: [a-z]+){0,2} (?:lich trinh|ke hoach)");

    /** Names of places that contain a hotel word once the accents are gone: Hải Phòng, Phong Nha, Gia Lai, Bảo Lộc, Vườn quốc gia. */
    private static final Pattern PLACE_NAMES = Pattern.compile("(?<![a-z])(?:hai phong|phong (?:nha(?! nghi)|dien)|gia (?:lai|nghia|dinh)|(?:bao|phu|vinh|xuan) loc|quoc gia|cho dem)(?![a-z])");

    private ItineraryRouting() {
    }

    public static boolean requested(String message) {
        String text = withoutPlaceNames(message);
        return REQUEST.matcher(text).find() && !HOTEL_SEARCH.matcher(text).find();
    }

    /** Words that belong to the hotel search, so "bỏ giới hạn giá" is never taken for a place to remove. */
    public static boolean aboutHotels(String message) {
        String text = withoutPlaceNames(message);
        return HOTEL_SEARCH.matcher(text).find() || HOTEL_CRITERIA.matcher(text).find();
    }

    private static String withoutPlaceNames(String message) {
        return PLACE_NAMES.matcher(VietnameseParser.normalize(message)).replaceAll("-");
    }

    public static boolean save(String message) {
        String text = VietnameseParser.normalize(message);
        return SAVE.matcher(text).find() && !HOTEL_CRITERIA.matcher(text).find();
    }

    public static boolean view(String message) {
        return VIEW.matcher(VietnameseParser.normalize(message)).find();
    }
}
