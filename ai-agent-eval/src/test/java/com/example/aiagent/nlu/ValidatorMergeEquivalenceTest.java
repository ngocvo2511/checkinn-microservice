package com.example.aiagent.nlu;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.aiagent.nlu.RelativeDateResolver.Relative;
import com.fasterxml.jackson.databind.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.Function;
import java.util.regex.*;
import org.junit.jupiter.api.*;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Validator merge: the shared patterns and helpers against the expressions and code of 68ca5f56 (written out here as the
 * reference), on every string of every dataset and on generated texts (fixed seed). Positions are compared for the patterns.
 */
class ValidatorMergeEquivalenceTest {
    private static final String COUNT = "([0-9]{1,3}|mot|hai|ba|bon|nam|sau|bay|tam|chin|muoi(?: [a-z]+)?|[a-z]+ muoi(?: [a-z]+)?)";
    private static final String FROM = "(?:(?:bat dau )?(?:tu|vao) )?", PART = "(?:sang|trua|chieu|toi|dem)";
    private static final String ACCOMMODATION = "khach san|ks|resort|homestay|villa|nha nghi|nha khach|hotel|motel|hostel|khu nghi duong|can ho";
    private static final String TODAY = "(?:hom nay|(?:" + PART + ") nay)", TOMORROW = "(?:" + PART + " )?(?:ngay )?mai(?: " + PART + ")?",
            DAY_AFTER = "(?:" + PART + " )?(?:ngay kia|ngay mot)(?: " + PART + ")?";
    private static final Map<Relative, String> OLD_DAYS = Map.of(Relative.TODAY, TODAY, Relative.TOMORROW, TOMORROW, Relative.DAY_AFTER_TOMORROW, DAY_AFTER);
    private static final Pattern LEADING = Pattern.compile("^(?:" + ACCOMMODATION + ")(?: ten)? ");
    private static final Pattern NO_FILTER = Pattern.compile("(?<![a-z])(?:" + ACCOMMODATION + "|con phong)(?![a-z])|moi dem|/ ?dem|(?:1|mot) dem|moi phong moi dem|/phong/dem|mot phong mot dem");
    private static final Set<String> PII_WORDS = Set.of("sdt", "so", "dien", "thoai", "email", "mail", "e", "lien", "he", "goi", "minh",
            "toi", "tui", "em", "la", "cua", "qua", "theo", "nhe", "nha", "ban");
    /** Raw texts and the normalized forms the validator reads. */
    private static final List<String> TEXTS = new ArrayList<>();

    @BeforeAll static void collect() throws Exception {
        var found = new LinkedHashSet<String>();
        var roots = new ArrayList<>(List.of(Path.of("src/main/resources/gemini"), Path.of("src/test/resources/gemini"),
                Path.of("src/test/resources/phase7"), Path.of("src/test/resources/phase10"), Path.of("../ai-agent-service/src/test/resources")));
        for (int v = 1; v <= 6; v++) roots.add(Path.of("../Docs/ai-agent/hybrid-nlu-live-v" + v + "/datasets"));
        for (var root : roots) try (var files = Files.walk(root)) {
            for (var file : files.filter(f -> f.toString().endsWith(".json")).sorted().toList()) strings(new ObjectMapper().readTree(file.toFile()), found);
        }
        var random = new Random(68);
        var words = List.of("hôm nay", "tối nay", "ngày mai", "tối mai", "mai", "sáng ngày mai", "ngày kia", "ngày mốt", "chiều ngày kia", "từ", "vào", "bắt đầu từ", "mai tối", "Mai Châu", "hoa mai",
                "2", "12", "1234", "hai", "ba", "mười", "mười hai", "hai mươi mốt", "xxx mươi", "không", "thứ", "số", "đầu tiên", "nhất", "tư", "người lớn", "người", "trẻ em", "bé", "cháu", "trẻ nhỏ", "phòng", "đêm", "ngày nữa", "ngày tới",
                "khách sạn", "resort", "homestay", "căn hộ", "tên", "Khách sạn tên", "Hotel", "2025", "Đà Lạt", "Huế", "Vũng Tàu", "còn phòng", "/đêm", "một đêm", "tìm", "có", "ở", "a", "nhé",
                "gần", "view", "nhìn ra", "bể bơi", "yên tĩnh", "hồ bơi", "bãi đỗ xe", "tiện ích", "sắp xếp", "rẻ nhất", "giá thấp nhất", "không phải", "cách", "sát", "ngay", "cạnh", "trung tâm", "mặt tiền", "2 km", "500m", "3mét",
                "hai người lớn", "2 người lớn", "mười hai người lớn", "hai người", "4 người", "hai người lớn tuổi", "2 trẻ em", "ba bé", "2 phòng", "hai phòng", "2 ngày nữa", "hai ngày tới", "12 ngày nữa", "mười hai ngày tới",
                "khách sạn Huế", "Hotel Vũng Tàu", "resort tên Đà Lạt", "khách sạn 123", "khách sạn tên Mai Châu", "khách sạn ngày mai", "homestay \"hôm nay\"", "tìm phòng", "có phòng", "ở khách sạn",
                "[SĐT]", "[EMAIL]", "sđt", "gọi", "email", "liên hệ", "số điện thoại");
        var glue = List.of(" ", " ", " ", " ", " ", "", ",", ". ", "/", " / ", "-", "\"", " \"", "“", "x", "7", "+", "  ", "\u2028", " \u2028", "\u0085", "\n", "?");
        for (int i = 0; i < 40_000; i++) {
            var text = new StringBuilder(random.nextInt(5) == 0 ? glue.get(random.nextInt(glue.size())) : "");
            for (int n = 1 + random.nextInt(random.nextBoolean() ? 2 : 5); n > 0; n--) { text.append(words.get(random.nextInt(words.size()))); if (n > 1 || random.nextInt(4) == 0) text.append(glue.get(random.nextInt(glue.size()))); }
            found.add(text.toString());
        }
        // Texts of dropped words only, and bare names, for the checks that read a whole span.
        var fillers = List.of("tìm", "khách sạn", "phòng", "ở", "tại", "có", "không", "cho", "mình", "đi", "a", "nhé", "nào", "wifi");
        var names = List.of("Đà Lạt", "Nha Trang", "Đà Nẵng", "Hà Nội", "Hồ Chí Minh", "Phú Quốc", "Huế", "Vũng Tàu", "Mai Châu", "Hoa Sen", "Huế", "Huế", "Huế", "Huế");
        var nouns = List.of("", "khách sạn ", "Khách sạn tên ", "KS ", "resort ", "căn hộ ", "khách sạn \u2028", "resort \u2028", "khách sạn ở ", "khu nghỉ dưỡng ", "\u2028");
        var contact = List.of("sđt", "gọi", "email", "mail", "liên hệ", "số điện thoại", "của em", "nhé", "qua", "wifi");
        for (int i = 0; i < 4_000; i++) {
            if (i % 4 == 0) found.add(contact.get(random.nextInt(contact.size())) + glue.get(random.nextInt(glue.size())) + (random.nextBoolean() ? "[SĐT]" : "[EMAIL]")
                    + (random.nextBoolean() ? glue.get(random.nextInt(glue.size())) + contact.get(random.nextInt(contact.size())) : ""));
            var text = new StringBuilder(fillers.get(random.nextInt(fillers.size())));
            for (int n = random.nextInt(4); n > 0; n--) text.append(glue.get(random.nextInt(glue.size()))).append(fillers.get(random.nextInt(fillers.size())));
            found.add(text.toString());
            found.add(nouns.get(random.nextInt(nouns.size())) + names.get(random.nextInt(names.size())) + (random.nextInt(3) == 0 ? glue.get(random.nextInt(glue.size())) : ""));
        }
        var all = new LinkedHashSet<String>();
        for (String raw : found) { all.add(raw); all.add(VietnameseParser.normalize(raw)); all.add(ExtractionValidator.normalize(raw)); }
        TEXTS.addAll(all);
    }
    private static void strings(JsonNode node, Set<String> found) { if (node.isTextual()) found.add(node.asText()); node.forEach(child -> strings(child, found)); }
    /** Same result (or the same kind of exception) on every text, and enough texts where the result is not {@code none}. */
    private static void same(String name, Function<String, Object> before, Function<String, Object> after, Object none) { same(name, before, after, none, 200); }
    private static void same(String name, Function<String, Object> before, Function<String, Object> after, Object none, int enough) {
        int hits = 0;
        for (String text : TEXTS) {
            var expected = result(before, text);
            if (!expected.equals(result(after, text))) assertThat(result(after, text)).as(name + ": " + text).isEqualTo(expected);
            if (!expected.equals(none)) hits++;
        }
        System.out.printf("validator merge equivalence: %-28s %7d texts, %6d with a result%n", name, TEXTS.size(), hits);
        assertThat(hits).as(name).isGreaterThanOrEqualTo(enough);
    }
    private static Object result(Function<String, Object> f, String text) { try { return f.apply(text); } catch (IllegalArgumentException refused) { return "refused"; } }
    private static Object found(Pattern pattern, String text) { return pattern.matcher(text).results().map(m -> m.start() + "-" + m.end() + ":" + (m.groupCount() > 0 ? m.group(1) : m.group())).toList(); }
    private static void samePattern(Class<?> owner, String field, String old) {
        var before = Pattern.compile(old); var after = (Pattern) ReflectionTestUtils.getField(owner, field);
        same(field, t -> found(before, t), t -> found(after, t), List.of());
    }
    private static String phrase(String span) { return span.replaceAll("[\\s.,!?;:]+", " ").strip(); }

    @Test void numberAndUnitPatterns() {
        samePattern(ExtractionValidator.class, "ADULTS", "(?<![a-z0-9])" + COUNT + " nguoi lon(?![a-z])");
        samePattern(ExtractionValidator.class, "CHILDREN", "(?<![a-z0-9])" + COUNT + " (?:tre em|tre nho|be|chau)(?![a-z])");
        samePattern(ExtractionValidator.class, "ROOMS", "(?<![a-z0-9])" + COUNT + " phong(?![a-z])");
        samePattern(ExtractionValidator.class, "GENERIC_PEOPLE", "(?<![a-z0-9])" + COUNT + " nguoi(?! lon)(?![a-z])");
        samePattern(RelativeDateResolver.class, "IN_DAYS", "(?<![a-z0-9])" + COUNT + " ngay (?:nua|toi)(?![a-z])");
        samePattern(RelativeDateResolver.class, "NIGHTS", "(?<![a-z0-9])" + COUNT + " dem(?![a-z])");
    }
    @Test void numberOfASpan() {
        for (var unit : Map.of("adults", "nguoi lon", "children", "(?:tre em|tre nho|be|chau)", "rooms", "phong").entrySet()) {
            var old = Pattern.compile("(?<![a-z0-9])" + COUNT + " " + unit.getValue() + "(?![a-z])");
            same("count " + unit.getKey(), t -> {
                if (unit.getKey().equals("children") && Pattern.compile("(?<![a-z])khong (?:co )?(?:tre em|tre nho|be|chau)(?![a-z])").matcher(t).find()) return 0;
                var m = old.matcher(t); if (!m.find()) return -1;
                int value = VietnameseNumbers.integer(m.group(1)); return m.find() ? -1 : value;
            }, t -> ReflectionTestUtils.invokeMethod(ExtractionValidator.class, "count", unit.getKey(), t), -1);
        }
        var nights = Pattern.compile("(?<![a-z0-9])" + COUNT + " dem(?![a-z])");
        same("nights", t -> {
            var m = nights.matcher(t); if (!m.find()) return OptionalInt.empty();
            int value; try { value = VietnameseNumbers.integer(m.group(1)); } catch (IllegalArgumentException invalid) { return OptionalInt.empty(); }
            return m.find() ? OptionalInt.empty() : OptionalInt.of(value);
        }, RelativeDateResolver::nights, OptionalInt.empty());
        var inDays = Pattern.compile("(?<![a-z0-9])" + COUNT + " ngay (?:nua|toi)(?![a-z])");
        for (int days : List.of(2, 12)) same("in " + days + " days", t -> { var m = inDays.matcher(t); return m.find() && VietnameseNumbers.integer(m.group(1)) == days && !m.find(); },
                t -> RelativeDateResolver.expresses(Relative.IN_DAYS, days, t), false);
    }
    private static Relative oldDayInside(String span) {
        Relative found = null;
        for (var day : List.of(Relative.TODAY, Relative.TOMORROW, Relative.DAY_AFTER_TOMORROW)) {
            var m = RegexCache.matcher("(?<![a-z])(?:" + FROM + OLD_DAYS.get(day) + ")(?![a-z])", phrase(span));
            while (m.find()) {
                if (!m.group().matches(".*\\b(?:ngay|hom) .*|.* nay")) continue;
                if (found != null && found != day) return null;
                found = day;
            }
        }
        return found;
    }
    @Test void dayPhrases() {
        for (var day : OLD_DAYS.entrySet()) same("expresses " + day.getKey(), t -> RegexCache.matches(phrase(t), FROM + day.getValue()) || oldDayInside(t) == day.getKey(),
                t -> RelativeDateResolver.expresses(day.getKey(), null, t), false);
        same("mentionsDate", t -> {
            String text = phrase(t);
            if (RegexCache.matches(text, ".*[0-9].*")) return true;
            for (String day : OLD_DAYS.values()) { var m = RegexCache.matcher("(?<![a-z])(?:" + FROM + day + ")(?![a-z])", text); while (m.find()) if (!m.group().matches("(?:(?:bat dau )?(?:tu|vao) )?mai")) return true; }
            return RegexCache.matcher("(?<![a-z])cuoi tuan(?! (?:sau|toi))(?![a-z])", text).find() || RegexCache.matcher("(?<![a-z])cuoi tuan (?:sau|toi)(?![a-z])", text).find()
                    || RegexCache.matcher("(?<![a-z0-9])" + COUNT + " ngay (?:nua|toi)(?![a-z])", text).find() || RegexCache.matcher("(?<![a-z0-9])" + COUNT + " dem(?![a-z])", text).find()
                    || VietnameseParser.DATE_WORDS.matcher(text).find();
        }, RelativeDateResolver::mentionsDate, false);
        same("dayRightAfter", t -> {
            for (String day : OLD_DAYS.values()) { var m = RegexCache.matcher("(?<![a-z])(?:" + ACCOMMODATION + ")(?: ten)? [\"“]?(" + day + ")(?![a-z])", t); while (m.find()) if (m.group(1).matches(".*\\b(?:ngay|hom) .*|.* nay")) return true; }
            return false;
        }, t -> RelativeDateResolver.dayRightAfter(t, ExtractionValidator.ACCOMMODATION), false);
    }
    @Test void wordListPatterns() {
        assertThat(ExtractionValidator.ACCOMMODATION).isEqualTo(ACCOMMODATION);
        samePattern(ExtractionValidator.class, "KNOWN_UNSUPPORTED", "(?<![a-z])(?:gan|view|nhin ra|be boi|yen tinh)(?![a-z])|ho boi|bai do xe|tien ich|sap xep|re nhat|gia thap nhat|khong phai");
        samePattern(ExtractionValidator.class, "DISTANCE_RELATION", "(?<![a-z])(?:gan|view|nhin ra|cach|sat|ngay|canh|ke|doi dien|di bo|buoc|phut|trung tam|ven|ben|quanh|tren|duoi|mat tien|huong)(?![a-z])|[0-9] ?(?:km|m|met)(?![a-z])");
        samePattern(ExtractionValidator.class, "LEADING_ACCOMMODATION", LEADING.pattern());
        samePattern(ExtractionValidator.class, "NO_FILTER_CONTENT", NO_FILTER.pattern());
        assertThat(ReflectionTestUtils.getField(ExtractionValidator.class, "PII_WORDS")).isEqualTo(PII_WORDS);
    }
    private static boolean oldOnly(Set<String> known, String[] tokens) { for (String token : tokens) if (!token.isEmpty() && !known.contains(token)) return false; return true; }
    @Test void spanWords() {
        same("ordinalIn", t -> {
            var tokens = t.replaceAll("[^a-z0-9 ]", " ").trim().split("\\s+"); int found = -1;
            for (int i = 0; i < tokens.length; i++) {
                int value = -1;
                if (tokens[i].equals("dau") && i + 1 < tokens.length && tokens[i + 1].equals("tien")) value = 1;
                else if ((tokens[i].equals("thu") || tokens[i].equals("so")) && i + 1 < tokens.length) {
                    String next = tokens[i + 1];
                    if (next.equals("nhat")) value = 1; else if (next.equals("tu")) value = 4;
                    else try { value = VietnameseNumbers.integer(next); } catch (IllegalArgumentException | ArithmeticException notANumber) { value = -1; }
                }
                if (value < 1) continue;
                if (found >= 0 && found != value) return -1;
                found = value;
            }
            return found;
        }, ExtractionValidator::ordinalIn, -1);
        same("onlyFillers", t -> oldOnly(VietnameseParser.FILLERS, t.split("[\\s.,/]+")), t -> ReflectionTestUtils.invokeMethod(ExtractionValidator.class, "onlyFillers", t), false);
        same("noFilterContent", t -> oldOnly(VietnameseParser.FILLERS, NO_FILTER.matcher(t).replaceAll(" ").split("[\\s.,/]+")), ExtractionValidator::noFilterContent, false);
        same("maskedPiiOnly", t -> (t.contains("[SĐT]") || t.contains("[EMAIL]")) && oldOnly(PII_WORDS, ExtractionValidator.normalize(t).split("[\\s.,]+")),
                t -> ReflectionTestUtils.invokeMethod(ExtractionValidator.class, "maskedPiiOnly", t), false);
    }
    @Test void hotelNamesAndDestinations() {
        Function<String, String> bare = t -> { String name = ExtractionValidator.normalize(t); var m = LEADING.matcher(name); return m.find() ? name.substring(m.end()) : name; };
        same("numericHotelName", t -> bare.apply(t).codePoints().noneMatch(Character::isLetter), ExtractionValidator::numericHotelName, false);
        for (String city : Arrays.asList(null, "Mai Châu")) same("hotelNameIsDestination " + city, t -> {
            String name = bare.apply(t).strip();
            return !name.isEmpty() && (city != null && name.equals("mai chau") || List.of("da lat", "nha trang", "da nang", "ha noi", "ho chi minh", "phu quoc", "hue", "vung tau").contains(name));
        }, t -> ExtractionValidator.hotelNameIsDestination(t, city), false);
        for (String value : List.of("Huế", "khách sạn Đà Lạt", "Ngày Mai", "resort \u2028Huế")) same("hotelNamePosition " + ExtractionValidator.normalize(value), t -> {
            String name = bare.apply(value);
            return !name.isBlank() && RegexCache.matcher("(?<![a-z])(?:" + ACCOMMODATION + ")(?: ten)? " + Pattern.quote(name) + "(?![a-z])", ExtractionValidator.normalize(t)).find();
        }, t -> ExtractionValidator.hotelNamePosition(value, ExtractionValidator.normalize(t)), false, value.contains("\u2028") ? 40 : 200);
        for (String alias : List.of("da lat", "hue", "vung tau")) same("mentions " + alias, t -> Pattern.compile("(?<![a-z])" + Pattern.quote(alias) + "(?![a-z])").matcher(t).find(),
                t -> DestinationLabels.reviewedDefaults().mentions(alias, t), false);
    }
}
