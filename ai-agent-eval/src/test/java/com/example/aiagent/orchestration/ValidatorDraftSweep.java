package com.example.aiagent.orchestration;

import com.example.aiagent.nlu.*;
import com.example.aiagent.nlu.HybridExtraction.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.stream.*;

/**
 * Differential test tool for a refactoring of {@link ExtractionValidator}: generated drafts (contracts v2, v3 and v4) against
 * generated sentences and criteria states, one line with the whole {@link ExtractionValidator.Outcome} per call. Run it once on
 * the classes before the change and once on the classes after it (two JVMs, same arguments) and compare the two files. Each line
 * also holds what the regex grammar reads in the sentence, because it shares words and patterns with the validator. Every row
 * depends only on the seed and its number. Not a JUnit test, no provider, no key. Recorded model outputs are optional input from
 * local folders and are never written to Git; neither is the output file.
 *
 * <p>Arguments: output file, seed, number of calls, then folders of recorded runs. With {@code -Dexplain=17,42} it prints the
 * inputs of those rows instead.
 */
public final class ValidatorDraftSweep {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-23T03:00:00Z"), ZoneOffset.UTC);
    private record Recorded(Draft draft, String sentence, Clock clock) {}
    private static final List<Recorded> RECORDED = new ArrayList<>();
    private static final List<String> SENTENCES = new ArrayList<>();

    // ---------------------------------------------------------------- mutable draft
    private static final class Slot { JsonNode value; String span; boolean inferred; Slot(JsonNode v, String s, boolean i) { value = v; span = s; inferred = i; } }
    private static final class Work {
        Action action = Action.CRITERIA; Intent intent = Intent.SEARCH;
        final TreeMap<String, Slot> slots = new TreeMap<>();
        StayDraft stay; final List<Unsupported> unsupported = new ArrayList<>();
        final List<String> types = new ArrayList<>(), amenities = new ArrayList<>(), corrections = new ArrayList<>();
        PriceDraft price; boolean priceInferred; Integer stars; String starsSpan; final List<Operation> operations = new ArrayList<>();
        ItemRef target; final List<ItemRef> compare = new ArrayList<>(); String reset;

        static Work of(Draft d) {
            var w = new Work(); w.action = d.action(); w.intent = d.intent(); w.stay = d.stay();
            d.slots().forEach((k, s) -> w.slots.put(k, new Slot(s.value(), s.span(), s.inferred())));
            w.unsupported.addAll(d.unsupported()); w.types.addAll(d.accommodationTypes()); w.amenities.addAll(d.amenities());
            var v = d.v4(); if (v == null) return w;
            w.price = v.price(); w.stars = v.starsAtLeast(); w.starsSpan = v.starsAtLeastSpan(); w.operations.addAll(v.operations());
            w.corrections.addAll(v.corrections()); w.target = v.target(); w.compare.addAll(v.compare()); w.reset = v.resetSpan();
            return w;
        }
        void add(Work o) {
            o.slots.forEach(slots::putIfAbsent); if (stay == null) stay = o.stay; unsupported.addAll(o.unsupported);
            types.addAll(o.types); amenities.addAll(o.amenities); corrections.addAll(o.corrections);
            if (price == null) price = o.price; if (stars == null) { stars = o.stars; starsSpan = o.starsSpan; } operations.addAll(o.operations);
            if (target == null) target = o.target; if (compare.isEmpty()) compare.addAll(o.compare); if (reset == null) reset = o.reset;
            if (o.action == Action.RESET) action = Action.RESET;
        }
        /** Contract shape: v4 keeps prices in the price object, v2/v3 in two slots; v2 has no question, phrases or references. */
        Draft draft(int version) {
            var out = new LinkedHashMap<String, SlotDraft>();
            slots.forEach((k, s) -> { if (version < 4 || !k.endsWith("Price")) out.put(k, new SlotDraft(s.value, s.span, s.inferred)); });
            if (version == 4) {
                var p = price;
                if (p == null && (slots.containsKey("minPrice") || slots.containsKey("maxPrice"))) {
                    var min = slots.get("minPrice"); var max = slots.get("maxPrice"); var one = max == null ? min : max;
                    if (one.value.isNumber()) p = min != null && max != null && min.value.isNumber()
                            ? new PriceDraft(PriceKind.RANGE, max.span, List.of(min.value.decimalValue(), max.value.decimalValue()))
                            : new PriceDraft(max != null ? PriceKind.MAX : PriceKind.MIN, one.span, List.of(one.value.decimalValue()));
                }
                return new Draft(action, intent, out, stay, unsupported, types, amenities, new V4(p, stars, starsSpan, operations, corrections, target, compare, reset));
            }
            if (price != null) {
                var a = price.amounts();
                if (price.kind() != PriceKind.MAX) out.putIfAbsent("minPrice", new SlotDraft(NODES.numberNode(a.getFirst()), price.span(), priceInferred));
                if (price.kind() != PriceKind.MIN) out.putIfAbsent("maxPrice", new SlotDraft(NODES.numberNode(a.getLast()), price.span(), priceInferred));
            }
            var act = action == Action.RESET ? Action.CRITERIA : action;
            var s = stay != null && (stay.v4() != null || stay.kind() == Kind.NIGHTS) ? null : stay;
            if (version == 3) return new Draft(act, intent, out, s, unsupported, types, amenities);
            return new Draft(act, intent.question() ? Intent.REFINE : intent, out, s, unsupported);
        }
    }

    // ---------------------------------------------------------------- composed phrases: the words and what a model reports for them
    private record Part(String text, java.util.function.Consumer<Work> draft) {}
    private static Part slot(String text, String key, Object value, String span) { return new Part(text, w -> w.slots.putIfAbsent(key, new Slot(JSON.valueToTree(value), span, false))); }
    private static Part inferred(String text, String key, Object value, String span) { return new Part(text, w -> w.slots.putIfAbsent(key, new Slot(JSON.valueToTree(value), span, true))); }
    private static Part price(String text, PriceKind kind, String span, long... amounts) {
        return new Part(text, w -> { if (w.price == null) w.price = new PriceDraft(kind, span, LongStream.of(amounts).mapToObj(BigDecimal::valueOf).toList()); });
    }
    private static Part relative(String text, String span, RelativeDateResolver.Relative relative, Integer days, Integer nights, String nightsSpan) {
        return new Part(text, w -> { if (w.stay == null) w.stay = new StayDraft(Kind.RELATIVE, span, null, null, relative, days, nights, nightsSpan); });
    }
    private static Part absolute(String text, String span, String in, String out) {
        return new Part(text, w -> { if (w.stay == null) w.stay = new StayDraft(Kind.ABSOLUTE, span, in == null ? null : LocalDate.parse(in), out == null ? null : LocalDate.parse(out), null, null, null, null); });
    }
    private static Part special(String text, String span, StayV4 v4) {
        return new Part(text, w -> { if (w.stay == null) w.stay = new StayDraft(Kind.RELATIVE, span, null, null, null, null, null, null, v4); });
    }
    private static Part refused(String text, String span, UnsupportedCategory category) { return new Part(text, w -> w.unsupported.add(new Unsupported(span, category))); }
    private static Part type(String text, String span) { return new Part(text, w -> w.types.add(span)); }
    private static Part amenity(String text, String span) { return new Part(text, w -> w.amenities.add(span)); }
    private static Part operation(String text, Op op, String field, Integer amount, Long money, ShiftTarget target) {
        return new Part(text, w -> w.operations.add(new Operation(op, field, amount, text, money == null ? null : BigDecimal.valueOf(money), target)));
    }
    private static Part correction(String text) { return new Part(text, w -> w.corrections.add(text)); }
    private static Part target(String text, RefKind kind, Integer ordinal) { return new Part(text, w -> { if (w.compare.isEmpty()) w.target = new ItemRef(kind, ordinal, text); }); }
    private static Part compare(String text, ItemRef... refs) { return new Part(text, w -> { w.target = null; w.compare.clear(); w.compare.addAll(List.of(refs)); }); }
    private static Part words(String text) { return new Part(text, w -> {}); }

    private static final List<List<Part>> PARTS = List.of(
            List.of(slot("ở Đà Lạt", "cityName", "Đà Lạt", "Đà Lạt"), slot("ở Huế", "cityName", "Huế", "ở Huế"), slot("tại đảo Lý Sơn", "cityName", "đảo Lý Sơn", "đảo Lý Sơn"),
                    slot("ở da nang", "cityName", "da nang", "da nang"), slot("tới Mai Châu", "cityName", "Mai Châu", "Mai Châu"), inferred("đi biển", "cityName", "Nha Trang", "đi biển"),
                    slot("ở Huế", "cityName", "https", "ở Huế"), slot("ở huỷ booking", "cityName", "huỷ booking", "huỷ booking"), slot("ở api", "cityName", "api", "api")),
            List.of(slot("khách sạn Mường Thanh", "hotelName", "Mường Thanh", "Mường Thanh"), slot("khách sạn Mường Thanh", "hotelName", "khách sạn Mường Thanh", "khách sạn Mường Thanh"),
                    slot("Khách sạn Ngày Mai", "hotelName", "Ngày Mai", "Khách sạn Ngày Mai"), slot("Homestay tên Hôm Nay", "hotelName", "Hôm Nay", "Hôm Nay"),
                    slot("khách sạn 2025", "hotelName", "2025", "khách sạn 2025"), slot("Hotel 123", "hotelName", "Hotel 123", "Hotel 123"), slot("khách sạn Vũng Tàu", "hotelName", "khách sạn Vũng Tàu", "khách sạn Vũng Tàu"),
                    slot("resort Gió Biển", "hotelName", "resort Gió Biển", "resort Gió Biển"), slot("khách sạn ở Đảo Mây", "hotelName", "Đảo Mây", "Đảo Mây"), inferred("khách sạn Hoa Mai", "hotelName", "Hoa Mai", "Hoa Mai"),
                    slot("khách sạn api", "hotelName", "api", "khách sạn api"), slot("khách sạn [SĐT]", "hotelName", "[SĐT]", "khách sạn [SĐT]"), slot("khách sạn đặt phòng", "hotelName", "đặt phòng", "khách sạn đặt phòng"),
                    slot("khách sạn Hai / Ba", "hotelName", "Hai / Ba", "khách sạn Hai / Ba"),
                    slot("khách sạn \u2028Huế", "hotelName", "khách sạn \u2028Huế", "khách sạn \u2028Huế"), slot("khách sạn \u2028Hoa Sen", "hotelName", "khách sạn \u2028Hoa Sen", "khách sạn \u2028Hoa Sen")),
            List.of(slot("2 người lớn", "adults", 2, "2 người lớn"), slot("hai người lớn", "adults", 2, "hai người lớn"), slot("mười hai người lớn", "adults", 12, "mười hai người lớn"), slot("hai mươi mốt người lớn", "adults", 21, "hai mươi mốt người lớn"),
                    inferred("hai vợ chồng", "adults", 2, "hai vợ chồng"), slot("một mình", "adults", 1, "một mình"), inferred("mình tôi", "adults", 2, "mình tôi"), slot("hai vợ chồng", "adults", 2, "hai"),
                    slot("4 người", "adults", 4, "4 người"), words("nhóm bốn người"), slot("2 người", "adults", 2, "2")),
            List.of(slot("1 trẻ em", "children", 1, "1 trẻ em"), slot("hai bé", "children", 2, "hai bé"), slot("không có trẻ em", "children", 0, "không có trẻ em"), slot("ba cháu", "children", 3, "ba cháu"), slot("không trẻ nhỏ", "children", 0, "không trẻ nhỏ")),
            List.of(slot("1 phòng", "rooms", 1, "1 phòng"), slot("hai phòng", "rooms", 2, "hai phòng"), slot("3 phòng", "rooms", 3, "3 phòng"), inferred("một phòng", "rooms", 1, "một phòng"), slot("phòng", "rooms", 1, "phòng")),
            List.of(price("tối đa 2 triệu/đêm", PriceKind.MAX, "tối đa 2 triệu", 2000000), price("dưới 900k/đêm", PriceKind.MAX, "dưới 900k/đêm", 900000), price("từ 500k mỗi đêm", PriceKind.MIN, "từ 500k", 500000),
                    price("từ 1 triệu đến 2 triệu/đêm", PriceKind.RANGE, "từ 1 triệu đến 2 triệu", 1000000, 2000000), price("1-2 triệu một đêm", PriceKind.RANGE, "1-2 triệu", 1000000, 2000000),
                    price("tầm 800k/đêm", PriceKind.APPROXIMATE, "tầm 800k", 800000), price("khoảng 1tr2/đêm", PriceKind.APPROXIMATE, "khoảng 1tr2", 1200000), price("tối đa 2 triệu", PriceKind.MAX, "tối đa 2 triệu", 2000000),
                    price("giá 1 triệu/đêm", PriceKind.MAX, "1 triệu", 1000000), price("không dưới 1 triệu/đêm", PriceKind.MAX, "dưới 1 triệu", 1000000), price("tầm trên 1 triệu/đêm", PriceKind.MIN, "trên 1 triệu", 1000000),
                    price("tối đa 0 đồng/đêm", PriceKind.MAX, "tối đa 0 đồng", 0), words("tối đa 700k/đêm"), price("ko quá 1tr5/đêm", PriceKind.MAX, "ko quá 1tr5", 1500000)),
            List.of(slot("4 sao", "starRatings", List.of(4), "4 sao"), slot("bốn sao", "starRatings", List.of(4), "bốn sao"), slot("3 sao hoặc 4 sao", "starRatings", List.of(3, 4), "3 sao hoặc 4 sao"), inferred("sang trọng", "starRatings", List.of(5), "sang trọng"),
                    new Part("từ 3 sao trở lên", w -> { w.stars = 3; w.starsSpan = "từ 3 sao trở lên"; }), new Part("4 sao trở lên", w -> { w.stars = 4; w.starsSpan = "4 sao"; }), new Part("5 sao", w -> { w.stars = 5; w.starsSpan = "5 sao"; })),
            List.of(relative("ngày mai", "ngày mai", RelativeDateResolver.Relative.TOMORROW, null, null, null), relative("từ hôm nay", "từ hôm nay", RelativeDateResolver.Relative.TODAY, null, null, null), relative("tối mai", "tối mai", RelativeDateResolver.Relative.TOMORROW, null, null, null),
                    relative("tối nay ở 2 đêm", "tối nay", RelativeDateResolver.Relative.TODAY, null, 2, "2 đêm"), relative("ngày kia", "ngày kia", RelativeDateResolver.Relative.DAY_AFTER_TOMORROW, null, null, null), relative("vào sáng ngày mốt", "sáng ngày mốt", RelativeDateResolver.Relative.DAY_AFTER_TOMORROW, null, null, null),
                    relative("cuối tuần này", "cuối tuần này", RelativeDateResolver.Relative.THIS_WEEKEND, null, null, null), relative("cuối tuần sau", "cuối tuần sau", RelativeDateResolver.Relative.NEXT_WEEKEND, null, null, null), relative("3 ngày nữa", "3 ngày nữa", RelativeDateResolver.Relative.IN_DAYS, 3, null, null),
                    relative("hai ngày tới ba đêm", "hai ngày tới", RelativeDateResolver.Relative.IN_DAYS, 2, 3, "ba đêm"), relative("mai", "mai", RelativeDateResolver.Relative.TOMORROW, null, null, null),
                    absolute("ngày 24/12/2026", "24/12/2026", "2026-12-24", null), absolute("28-30/12/2026", "28-30/12/2026", "2026-12-28", "2026-12-30"), absolute("ngày 5 tháng 1 năm 2027", "ngày 5 tháng 1 năm 2027", "2027-01-05", null), absolute("từ 24 đến hết 26/12", "từ 24 đến hết 26/12", "2026-12-24", "2026-12-26"),
                    absolute("trả phòng 31/12/2026", "trả phòng 31/12/2026", null, "2026-12-31"), new Part("ở 2 đêm", w -> { if (w.stay == null) w.stay = new StayDraft(Kind.NIGHTS, "ở 2 đêm", null, null, null, null, 2, "2 đêm"); }),
                    special("thứ 7 tuần sau", "thứ 7 tuần sau", new StayV4(Special.WEEKDAY, DayOfWeek.SATURDAY, Week.NEXT, null, null, null)), special("ngày 5 tháng sau", "ngày 5 tháng sau", new StayV4(Special.DAY_OF_NEXT_MONTH, null, null, 5, null, null)),
                    special("từ 24 đến hết 26/12", "từ 24 đến hết 26/12", new StayV4(Special.UNTIL_END_OF_DAY, null, null, 24, 26, null)), special("thứ 6 tới chủ nhật", "thứ 6", new StayV4(Special.WEEKDAY, DayOfWeek.FRIDAY, Week.THIS, null, null, new Until(DayOfWeek.SUNDAY, Week.THIS, "chủ nhật")))),
            List.of(refused("gần biển", "gần biển", UnsupportedCategory.DISTANCE), refused("cách chợ 2km", "cách chợ 2km", UnsupportedCategory.DISTANCE), refused("khu Đồi Thông Gió", "Đồi Thông Gió", UnsupportedCategory.DISTANCE), refused("khu đồi", "ĐỒI", UnsupportedCategory.DISTANCE),
                    refused("có hồ bơi", "hồ bơi", UnsupportedCategory.AMENITY), refused("yên tĩnh", "yên tĩnh", UnsupportedCategory.AMENITY), refused("view biển", "view biển", UnsupportedCategory.AMENITY), refused("rẻ nhất", "rẻ nhất", UnsupportedCategory.SORT), refused("rẻ hơn", "rẻ hơn", UnsupportedCategory.SORT),
                    refused("nghỉ dưỡng", "nghỉ dưỡng", UnsupportedCategory.OTHER), refused("dịp tối mai", "dịp tối mai", UnsupportedCategory.OTHER), refused("kỷ niệm 5 năm", "kỷ niệm 5 năm", UnsupportedCategory.OTHER), refused("hồ bơi", "hồ bơi", UnsupportedCategory.OTHER), refused("hoa mai", "hoa mai", UnsupportedCategory.OTHER),
                    refused("gửi kết quả qua email", "gửi kết quả qua email", UnsupportedCategory.WRITE_ACTION), refused("resort", "resort", UnsupportedCategory.AMENITY), refused("có phòng / khách sạn", "có phòng / khách sạn", UnsupportedCategory.AMENITY), refused("/đêm", "/đêm", UnsupportedCategory.SORT),
                    refused("đơn đã đặt hôm qua", "đơn đã đặt", UnsupportedCategory.EXISTING_BOOKING), refused("tối đa 1 triệu/đêm", "tối đa 1 triệu/đêm", UnsupportedCategory.AMENITY),
                    refused("gọi [SĐT] nhé", "gọi [SĐT] nhé", UnsupportedCategory.AMENITY), refused("sđt/[SĐT]", "sđt/[SĐT]", UnsupportedCategory.WRITE_ACTION), refused("số điện thoại, [SĐT]", "số điện thoại, [SĐT]", UnsupportedCategory.OTHER),
                    refused("email/mail [EMAIL]", "email/mail [EMAIL]", UnsupportedCategory.AMENITY), refused("wifi [EMAIL]", "wifi [EMAIL]", UnsupportedCategory.AMENITY), refused("liên hệ. [SĐT]/em", "liên hệ. [SĐT]/em", UnsupportedCategory.SORT)),
            List.of(type("resort", "resort"), type("căn hộ", "căn hộ"), type("khách sạn", "khách sạn"), type("phòng/chỗ", "phòng/chỗ"), type("homestay yên tĩnh", "homestay yên tĩnh"), type("nhà nghỉ", "nhà nghỉ"), type("tìm phòng", "tìm phòng")),
            List.of(amenity("có wifi", "wifi"), amenity("có bể bơi", "bể bơi"), amenity("gần chợ", "gần chợ"), amenity("còn phòng", "còn phòng"), amenity("bãi đỗ xe", "bãi đỗ xe")),
            List.of(operation("thêm 1 người lớn", Op.ADD, "adults", 1, null, null), operation("bớt một phòng", Op.SUBTRACT, "rooms", 1, null, null), operation("thêm hai trẻ em", Op.ADD, "children", 2, null, null), operation("ở thêm một đêm", Op.ADD, "nights", 1, null, null), operation("bớt 1 đêm", Op.SUBTRACT, "nights", 1, null, null),
                    operation("dời muộn hơn 2 ngày", Op.SHIFT_DAYS, "stay", 2, null, null), operation("dời lịch thêm hai ngày", Op.SHIFT_DAYS, "stay", 2, null, ShiftTarget.STAY), operation("thêm 2 ngày", Op.SHIFT_DAYS, "stay", 2, null, null), operation("nhận phòng sớm hơn một hôm", Op.SHIFT_DAYS, "stay", -1, null, ShiftTarget.CHECK_IN),
                    operation("trả phòng muộn hơn 1 ngày", Op.SHIFT_DAYS, "stay", 1, null, ShiftTarget.CHECK_OUT), operation("dời muộn hơn 1 ngày", Op.SHIFT_DAYS, "stay", 1, null, ShiftTarget.CHECK_OUT), operation("tăng giá tối đa thêm 300k", Op.ADD, "maxPrice", null, 300000L, null), operation("giảm 200 nghìn", Op.SUBTRACT, "maxPrice", null, 200000L, null),
                    operation("bỏ giới hạn giá", Op.REMOVE, "price", null, null, null), operation("bỏ lọc sao", Op.REMOVE, "starRatings", null, null, null), operation("bỏ khách sạn Huế", Op.REMOVE, "hotelName", null, null, null)),
            List.of(correction("chứ không phải Huế"), correction("không phải 2 người lớn"), correction("nhầm ngày mai"), correction("sai 3 phòng"), correction("chứ đâu phải Đà Lạt")),
            List.of(target("phòng này", RefKind.SELECTED, null), target("khách sạn thứ hai", RefKind.ORDINAL, 2), target("khách sạn số 3", RefKind.ORDINAL, 3), target("khách sạn đầu tiên", RefKind.ORDINAL, 1), target("cái thứ tư", RefKind.ORDINAL, 4), target("Mường Thanh", RefKind.NAME, null)),
            List.of(compare("so sánh khách sạn thứ nhất với số 2", new ItemRef(RefKind.ORDINAL, 1, "khách sạn thứ nhất"), new ItemRef(RefKind.ORDINAL, 2, "số 2")), compare("so sánh hai khách sạn đầu tiên", new ItemRef(RefKind.FIRST_TWO, null, "hai khách sạn đầu tiên")),
                    compare("so sánh hai cái này", new ItemRef(RefKind.CURRENT_PAIR, null, "hai cái này")), compare("cái nào rẻ hơn", new ItemRef(RefKind.CURRENT_PAIR, null, "cái nào")), compare("so sánh Mường Thanh và Huế", new ItemRef(RefKind.NAME, null, "Mường Thanh"), new ItemRef(RefKind.NAME, null, "Huế"))),
            List.of(new Part("tìm lại từ đầu", w -> { w.action = Action.RESET; w.reset = "tìm lại từ đầu"; }), new Part("tìm lại ở Huế", w -> { w.action = Action.RESET; w.reset = "tìm lại"; })));
    /** Draws per phrase group; reset and compare stand alone in a real sentence, so they are drawn less often. */
    private static final int[] WEIGHTS = {5, 3, 4, 2, 3, 5, 3, 6, 5, 2, 2, 4, 2, 2, 2, 1};
    private static final List<String> NOISE = List.of("tối mai", "ngày mai", "hôm nay", "cuối tuần sau", "ngày kia", "mai", "từ ngày mai", "24/12", "2 đêm", "tháng sau", "7", "năm 2027", "hai", "ở Huế", "Đà Nẵng", "vung tau", "hà nội",
            "hồ bơi", "hồ bơix", "xsắp xếp", "yên tĩnhx", "gần chợ", "yên tĩnh", "không phải", "sắp xếp", "view", "bãi đỗ xe", "4 người", "ba người", "Khách sạn Ngày Mai", "homestay \"Hôm Nay\"", "resort tên tối nay", "[SĐT]", "[EMAIL]", "/", "\u2028", "\u0085", "nhé", "phòng này", "thứ hai", "số 3", "/đêm", "một đêm", "tầm 500k", "tối đa 1 triệu");
    private static final List<String> GLUE = List.of(" ", " ", " ", " ", ", ", ", ", " và ", "/", ". ", "\u2028", "\u0085", " \u2028 ");
    private static final List<String> OPENING = List.of("", "", "tìm ", "tìm phòng ", "cho mình xem ", "tìm khách sạn ", "đổi sang ", "mình muốn đi ");

    private static <T> T pick(SplittableRandom r, List<T> from) { return from.get(r.nextInt(from.size())); }
    private static List<Part> group(SplittableRandom r) {
        int at = r.nextInt(IntStream.of(WEIGHTS).sum());
        for (int i = 0; ; i++) if ((at -= WEIGHTS[i]) < 0) return PARTS.get(i);
    }
    /** A sentence of 1-4 phrases (at most one per group) and the draft that reports each of them. */
    private static String compose(SplittableRandom r, Work w) {
        var used = Collections.newSetFromMap(new IdentityHashMap<List<Part>, Boolean>());
        var text = new StringBuilder(pick(r, OPENING));
        for (int n = 1 + r.nextInt(4), i = 0; i < n; i++) {
            var group = group(r); if (!used.add(group)) continue;
            var part = pick(r, group); if (i > 0) text.append(pick(r, GLUE));
            text.append(part.text()); part.draft().accept(w);
        }
        if (r.nextInt(4) == 0) w.intent = pick(r, List.of(Intent.values()));
        return text.toString();
    }
    /** A dataset sentence: phrases of the list that stand in it are reported, plus up to two random stretches. */
    private static String fromDataset(SplittableRandom r, Work w) {
        String sentence = pick(r, SENTENCES);
        for (var group : PARTS) for (var part : group) if (sentence.contains(part.text())) { part.draft().accept(w); break; }
        for (int i = r.nextInt(3); i > 0; i--) {
            String span = stretch(r, sentence);
            switch (r.nextInt(5)) {
                case 0 -> w.slots.put("cityName", new Slot(NODES.textNode(span), span, r.nextInt(5) == 0));
                case 1 -> w.slots.put("hotelName", new Slot(NODES.textNode(span), span, false));
                case 2 -> w.amenities.add(span);
                default -> w.unsupported.add(new Unsupported(span, pick(r, List.of(UnsupportedCategory.values()))));
            }
        }
        return sentence;
    }
    /** One to six neighbouring words of the sentence, as written. */
    private static String stretch(SplittableRandom r, String sentence) {
        var words = sentence.strip().split(" "); int from = r.nextInt(words.length), to = Math.min(words.length, from + 1 + r.nextInt(6));
        String span = String.join(" ", Arrays.copyOfRange(words, from, to)); return span.isBlank() ? sentence : span;
    }
    /** Wider, narrower, elsewhere, the whole sentence, or something the sentence does not say. */
    private static String span(SplittableRandom r, String span, String sentence) {
        int at = span == null ? -1 : sentence.indexOf(span);
        switch (r.nextInt(8)) {
            case 0, 1, 2 -> { // over the neighbours: up to five more words on each side
                if (at < 0) return sentence;
                int from = at, to = at + span.length();
                for (int n = r.nextInt(6); n > 0 && from > 0; n--) from = Math.max(0, sentence.lastIndexOf(' ', from - 2) + 1);
                for (int n = r.nextInt(6); n > 0 && to < sentence.length(); n--) { int next = sentence.indexOf(' ', to + 1); to = next < 0 ? sentence.length() : next; }
                return sentence.substring(from, to);
            }
            case 3, 4 -> { if (span == null) return stretch(r, sentence); var words = span.strip().split(" "); if (words.length < 2) return stretch(r, sentence);
                return r.nextBoolean() ? String.join(" ", Arrays.copyOfRange(words, 1, words.length)) : String.join(" ", Arrays.copyOf(words, words.length - 1)); }
            case 5 -> { return stretch(r, sentence); }
            case 6 -> { return sentence; }
            default -> { return r.nextInt(3) == 0 ? "không có trong câu" : stretch(r, sentence); }
        }
    }
    private static void mutate(SplittableRandom r, Work w, String sentence) {
        switch (r.nextInt(16)) {
            case 0, 1 -> { if (!w.slots.isEmpty()) { var s = w.slots.get(pick(r, List.copyOf(w.slots.keySet()))); s.span = span(r, s.span, sentence); } }
            case 2, 3 -> { var s = w.stay; if (s != null) w.stay = r.nextInt(4) == 0 && s.nightsSpan() != null
                    ? new StayDraft(s.kind(), s.span(), s.checkIn(), s.checkOut(), s.relative(), s.days(), s.nights(), span(r, s.nightsSpan(), sentence), s.v4())
                    : new StayDraft(s.kind(), span(r, s.span(), sentence), s.checkIn(), s.checkOut(), s.relative(), s.days(), s.nights(), s.nightsSpan(), s.v4()); }
            case 4 -> { if (w.price != null) w.price = new PriceDraft(w.price.kind(), span(r, w.price.span(), sentence), w.price.amounts());
                else if (w.starsSpan != null) w.starsSpan = span(r, w.starsSpan, sentence); }
            case 5 -> { if (!w.operations.isEmpty()) { int i = r.nextInt(w.operations.size()); var o = w.operations.get(i); w.operations.set(i, new Operation(o.op(), o.field(), o.amount(), span(r, o.span(), sentence), o.amountVnd(), o.target())); }
                else if (!w.corrections.isEmpty()) w.corrections.set(0, span(r, w.corrections.getFirst(), sentence));
                else if (w.target != null) w.target = new ItemRef(w.target.kind(), w.target.ordinal(), span(r, w.target.span(), sentence));
                else if (!w.compare.isEmpty()) { var c = w.compare.getFirst(); w.compare.set(0, new ItemRef(c.kind(), c.ordinal(), span(r, c.span(), sentence))); }
                else if (w.reset != null) w.reset = span(r, w.reset, sentence); }
            case 6 -> { if (!w.unsupported.isEmpty()) { int i = r.nextInt(w.unsupported.size()); var u = w.unsupported.get(i); w.unsupported.set(i, r.nextBoolean() ? new Unsupported(span(r, u.span(), sentence), u.category()) : new Unsupported(u.span(), pick(r, List.of(UnsupportedCategory.values())))); }
                else if (!w.amenities.isEmpty()) w.amenities.set(0, span(r, w.amenities.getFirst(), sentence)); else if (!w.types.isEmpty()) w.types.set(0, span(r, w.types.getFirst(), sentence)); }
            case 7 -> { // drop one thing
                switch (r.nextInt(6)) { case 0 -> w.stay = null; case 1 -> w.price = null; case 2 -> w.unsupported.clear(); case 3 -> w.operations.clear(); case 4 -> w.corrections.clear(); default -> { if (!w.slots.isEmpty()) w.slots.remove(pick(r, List.copyOf(w.slots.keySet()))); } } }
            case 8 -> { // a value off by one, or a price that is zero, negative or of another kind
                if (w.price != null && r.nextBoolean()) { var a = new ArrayList<>(w.price.amounts()); int i = r.nextInt(a.size()); a.set(i, pick(r, List.of(a.get(i).add(BigDecimal.ONE), a.get(i).negate(), BigDecimal.ZERO, a.get(i)))); w.price = new PriceDraft(a.size() == 1 ? pick(r, List.of(PriceKind.MAX, PriceKind.MIN, PriceKind.APPROXIMATE)) : PriceKind.RANGE, w.price.span(), a); }
                else if (!w.slots.isEmpty()) { var s = w.slots.get(pick(r, List.copyOf(w.slots.keySet()))); if (s.value.isIntegralNumber()) s.value = NODES.numberNode(Math.max(0, s.value.intValue() + (r.nextBoolean() ? 1 : -1))); else if (s.value.isArray()) s.value = JSON.valueToTree(List.of(1 + r.nextInt(5))); else s.value = NODES.textNode(stretch(r, sentence)); } }
            case 9 -> { if (w.price != null && r.nextBoolean()) w.priceInferred = true; else if (!w.slots.isEmpty()) { var s = w.slots.get(pick(r, List.copyOf(w.slots.keySet()))); s.inferred = !s.inferred; } }
            case 10 -> w.intent = pick(r, List.of(Intent.values()));
            case 11 -> { if (r.nextInt(3) == 0) w.action = Action.CLARIFY; else if (w.stay != null) { var s = w.stay; if (s.checkIn() != null) w.stay = new StayDraft(s.kind(), s.span(), s.checkIn().plusDays(1), s.checkOut(), s.relative(), s.days(), s.nights(), s.nightsSpan(), s.v4());
                else if (s.relative() != null && s.v4() == null) w.stay = new StayDraft(s.kind(), s.span(), null, null, pick(r, List.of(RelativeDateResolver.Relative.values())), s.days(), s.nights(), s.nightsSpan()); } }
            case 12 -> { // slot -> unsupported
                if (!w.slots.isEmpty()) { var s = w.slots.remove(pick(r, List.copyOf(w.slots.keySet()))); w.unsupported.add(new Unsupported(s.span, pick(r, List.of(UnsupportedCategory.values())))); }
                else if (w.price != null) { w.unsupported.add(new Unsupported(w.price.span(), UnsupportedCategory.AMENITY)); if (r.nextBoolean()) w.price = null; } }
            case 13 -> { // unsupported -> slot or phrase
                if (!w.unsupported.isEmpty()) { var u = w.unsupported.remove(r.nextInt(w.unsupported.size())); switch (r.nextInt(3)) { case 0 -> w.slots.put("cityName", new Slot(NODES.textNode(u.span()), u.span(), false)); case 1 -> w.slots.put("hotelName", new Slot(NODES.textNode(u.span()), u.span(), false)); default -> w.amenities.add(u.span()); } } }
            case 14 -> { if (!w.compare.isEmpty()) w.compare.set(0, new ItemRef(RefKind.ORDINAL, 1 + r.nextInt(4), w.compare.getFirst().span())); else if (w.target != null) w.target = new ItemRef(RefKind.ORDINAL, 1 + r.nextInt(4), w.target.span());
                else w.target = new ItemRef(RefKind.SELECTED, null, stretch(r, sentence)); }
            default -> w.unsupported.add(new Unsupported(stretch(r, sentence), pick(r, List.of(UnsupportedCategory.values()))));
        }
    }
    private static String insert(SplittableRandom r, String sentence) {
        String noise = pick(r, NOISE), glue = r.nextInt(4) == 0 ? "/" : " ";
        var gaps = new ArrayList<Integer>(List.of(0, sentence.length())); for (int i = 0; i < sentence.length(); i++) if (sentence.charAt(i) == ' ') gaps.add(i);
        int at = pick(r, gaps);
        return at == 0 ? noise + glue + sentence : sentence.substring(0, at) + glue + noise + sentence.substring(at);
    }
    private static SearchCriteriaState state(int kind, Clock clock) {
        var today = LocalDate.now(clock); String dates = "\"checkIn\":\"" + today.plusDays(20) + "\",\"checkOut\":\"" + today.plusDays(22) + "\"", people = "\"adults\":2,\"children\":1,\"rooms\":2";
        String raw = switch (kind) {
            case 1 -> "{\"cityName\":\"Huế\"," + dates + "," + people + ",\"maxPrice\":2000000,\"starRatings\":[4]}";
            case 2 -> "{" + dates + "}";
            case 3 -> "{\"hotelName\":\"Mường Thanh\",\"cityName\":\"Đà Lạt\"," + dates + "}";
            case 4 -> "{" + dates + "," + people + ",\"minPrice\":500000,\"maxPrice\":1000000}";
            default -> null;
        };
        return raw == null ? SearchCriteriaState.empty() : SearchCriteriaState.empty().update(OrchestrationTest.patch(raw,
                kind == 2 ? SearchCriteriaState.Origin.MODEL_PROPOSED : SearchCriteriaState.Origin.USER_PROVIDED), clock);
    }
    private record Call(Draft draft, String sentence, int state, Clock clock, int version) {}
    /** The first rows replay the recorded outputs unchanged on every state; the rest are generated from their own number and the seed. */
    private static Call call(long seed, int row) {
        if (row < RECORDED.size() * 5) { var c = RECORDED.get(row / 5); return new Call(c.draft(), c.sentence(), row % 5, c.clock(), 4); }
        var r = new SplittableRandom(seed * 1_000_003L + row);
        Work w = new Work(); String sentence; var clock = CLOCK; int source = r.nextInt(10);
        if (source < 3 && !RECORDED.isEmpty()) { var c = pick(r, RECORDED); w = Work.of(c.draft()); sentence = c.sentence(); clock = c.clock(); }
        else if (source < 5) sentence = fromDataset(r, w); else sentence = compose(r, w);
        if (r.nextInt(6) == 0) { var other = new Work(); String more = r.nextBoolean() || RECORDED.isEmpty() ? compose(r, other) : null;
            if (more == null) { var c = pick(r, RECORDED); other = Work.of(c.draft()); more = c.sentence(); }
            sentence = sentence + pick(r, GLUE) + more; w.add(other); }
        if (r.nextInt(3) == 0) sentence = insert(r, sentence);
        for (int n = new int[]{0, 0, 1, 1, 1, 2, 2, 3}[r.nextInt(8)]; n > 0; n--) mutate(r, w, sentence);
        if (r.nextInt(12) == 0) sentence = insert(r, sentence);
        int version = new int[]{4, 4, 4, 3, 2}[r.nextInt(5)];
        return new Call(w.draft(version), sentence, r.nextInt(5), clock, version);
    }
    private static String slot(SearchCriteriaState.Slot slot) { return slot.origin() + ":" + slot.value(); }
    /** The regex grammar on the same sentence: it shares the day phrases, the accommodation nouns, the numbers and the word lists. */
    private static String grammar(Call call) {
        try {
            var p = VietnameseParser.reviewedDefaults().extract(call.sentence(), call.clock());
            var fields = new TreeMap<String, String>(); p.fields().forEach((k, v) -> fields.put(k, v.operation() + ":" + v.value()));
            return p.intent() + "|" + fields + "|" + p.clarification();
        } catch (RuntimeException thrown) { return thrown.getClass().getSimpleName() + ":" + thrown.getMessage(); }
    }
    private static String[] run(Call call) {
        try {
            var o = ExtractionValidator.validate(call.draft(), call.sentence(), state(call.state(), call.clock()), call.clock());
            var patch = new TreeMap<String, String>(); o.patch().forEach((k, v) -> patch.put(k, slot(v)));
            return new String[]{o.kind() + ":" + o.reason(), String.join("|", patch.toString(), "" + o.intent(), "" + o.unsupported(), "" + o.destinationToResolve(), "" + o.declinedAction(),
                    "" + o.accommodationTypes(), "" + o.amenities(), "" + o.unsupportedParts(), "" + o.refs(), "" + o.invalid())};
        } catch (RuntimeException thrown) { return new String[]{"THROWN:" + thrown.getClass().getSimpleName(), "" + thrown.getMessage()}; }
    }
    private static void recorded(JsonNode node, String input, Clock clock, Map<String, Recorded> found) {
        if (node.path("input").isTextual()) input = node.path("input").asText();
        if (node.path("rawModelOutput").isTextual() && input != null) try {
            String raw = node.path("rawModelOutput").asText(), sentence = PiiRedactor.redact(input);
            found.putIfAbsent(sentence + "\n" + raw, new Recorded(HybridExtraction.parseV4(raw), sentence, clock));
        } catch (IllegalArgumentException refusedByTheParser) { /* never reaches the validator */ }
        for (var child : node) recorded(child, input, clock, found);
    }
    public static void main(String[] args) throws Exception {
        long seed = Long.parseLong(args[1]); int calls = Integer.parseInt(args[2]);
        var clocks = new HashMap<String, Clock>(); var sentences = new TreeSet<String>();
        for (String name : HybridLiveEvaluation.Datasets.NAMES) for (var c : HybridLiveEvaluation.Datasets.load(name).cases()) {
            clocks.put(name + "\n" + c.id(), Clock.fixed(c.clock(), ZoneOffset.UTC));
            for (var turn : c.turns()) if (turn.user() != null && !turn.user().isBlank()) sentences.add(PiiRedactor.redact(turn.user()));
        }
        SENTENCES.addAll(sentences);
        var found = new LinkedHashMap<String, Recorded>();
        for (int i = 3; i < args.length; i++) try (var files = Files.walk(Path.of(args[i]))) {
            for (var file : files.filter(p -> p.getParent().endsWith("cases") && p.toString().endsWith(".json")).sorted().toList()) {
                var root = JSON.readTree(file.toFile()); var run = JSON.readTree(file.getParent().resolveSibling("run.json").toFile());
                var clock = clocks.get(run.path("dataset").asText() + "\n" + root.path("caseId").asText());
                if (clock != null) recorded(root, null, clock, found);
            }
        }
        RECORDED.addAll(found.values());
        if (System.getProperty("explain") != null) {
            for (String row : System.getProperty("explain").split(",")) {
                var c = call(seed, Integer.parseInt(row)); System.out.println(row + "\t" + c.sentence() + "\n  state " + c.state() + " v" + c.version() + " " + JSON.findAndRegisterModules().writeValueAsString(c.draft()) + "\n  " + String.join("|", run(c)));
            }
            return;
        }
        var rows = new String[calls]; var reasons = new String[calls]; var versions = new int[calls];
        IntStream.range(0, calls).parallel().forEach(i -> { var c = call(seed, i); var r = run(c); versions[i] = c.version(); reasons[i] = r[0]; rows[i] = (i + "\t" + r[0] + "|" + r[1] + "|" + grammar(c)).replaceAll("\\R", " "); });
        var out = Path.of(args[0]); Files.createDirectories(out.toAbsolutePath().getParent()); Files.write(out, Arrays.asList(rows), StandardCharsets.UTF_8);
        System.out.printf("validator %s%nseed %d, %d calls, %d recorded outputs, %d dataset sentences%n", ExtractionValidator.class.getProtectionDomain().getCodeSource().getLocation(), seed, calls, RECORDED.size(), SENTENCES.size());
        var counts = new TreeMap<String, int[]>();
        for (int i = 0; i < calls; i++) counts.computeIfAbsent(reasons[i], k -> new int[3])[versions[i] - 2]++;
        counts.forEach((k, n) -> System.out.printf("%-45s %8d   v2 %7d  v3 %7d  v4 %7d%n", k, n[0] + n[1] + n[2], n[0], n[1], n[2]));
    }
}
