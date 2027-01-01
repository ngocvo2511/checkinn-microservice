package com.example.aiagent.nlu;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.*;
import java.time.format.*;
import java.util.*;
import java.util.regex.*;
import static com.example.aiagent.nlu.ExtractionProposal.*;

/** Conservative deterministic grammar. No model, network, inferred IDs or implicit occupancy. */
public final class VietnameseParser {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d/M/uuuu").withResolverStyle(ResolverStyle.STRICT);
    /** Shared immutable instance over the reviewed default labels (the parser holds no per-call state). */
    private static final VietnameseParser REVIEWED_DEFAULTS = new VietnameseParser(new DestinationLabels(NluVocabulary.REVIEWED.destinations()));
    private final DestinationLabels destinations;
    public static VietnameseParser reviewedDefaults() { return REVIEWED_DEFAULTS; }
    public VietnameseParser() { this(DestinationLabels.reviewedDefaults()); }
    public VietnameseParser(DestinationLabels destinations) { this.destinations = Objects.requireNonNull(destinations); }
    DestinationLabels destinations() { return destinations; }
    public static String normalize(String text) {
        String decomposed = Normalizer.normalize(text.toLowerCase(Locale.ROOT).replace('đ', 'd'), Normalizer.Form.NFD);
        return RegexCache.replaceAll(RegexCache.replaceAll(decomposed, "\\p{M}+", ""), "\\s+", " ").strip();
    }
    private static Matcher match(String regex, String text) { return RegexCache.matcher(regex, text); }
    private static void put(Map<String, Change> fields, String key, Object value) {
        var next = new Change(Operation.REPLACE, JSON.valueToTree(value), Provenance.EXPLICIT_USER);
        if (fields.putIfAbsent(key, next) != null) throw new IllegalArgumentException("Conflicting mentions");
    }
    /** Words the grammar consumes as carrying no search constraint (v4: also read by the HYBRID validator). */
    static final Set<String> FILLERS = Set.copyOf(NluVocabulary.REVIEWED.fillers());
    /** Relative date words the grammar asks about instead of reading (v5: also read by {@link RelativeDateResolver#mentionsDate}). */
    static final Pattern DATE_WORDS = Pattern.compile("cuoi tuan|thang sau|ngay kia");
    public static final String NOT_UNDERSTOOD = "Câu này chưa được áp dụng vì còn phần chưa hiểu. Bạn vui lòng tách riêng từng thay đổi và ghi rõ giá trị cần sửa.";
    public static final String NOTHING_STATED = "Bạn vui lòng nêu địa điểm hoặc tiêu chí lưu trú cụ thể.";
    public static final String UNKNOWN_CRITERION = "Chưa có ánh xạ được xác minh cho tiêu chí này; chưa áp dụng thay đổi. Bạn muốn bỏ tiêu chí đó hay cung cấp thông tin rõ hơn?";
    public static final String WHICH_CRITERION = "Bạn muốn xóa hoặc thay đổi tiêu chí nào?";
    /** The grammar's question for a date it does not read (v6: also asked by HYBRID for a date the model left out). */
    public static final String DATE_QUESTION = "Câu này chưa được áp dụng. Bạn gửi lại các thay đổi kèm ngày nhận và trả phòng cụ thể, gồm cả năm.";
    /** The grammar's question for a budget it does not read. */
    static final String BUDGET_QUESTION = "Bạn vui lòng ghi rõ ngân sách VND cho một phòng mỗi đêm, ví dụ \"tối đa 900k/đêm\".";
    /**
     * "number + people / rooms": one rule for reading a count and for removing what was read, so a count the first does not read
     * stays in the remainder and is asked. The number may follow punctuation ("/đêm,2 phòng") but not a digit and its separator.
     */
    private static final String COUNTED = "(?<![0-9/-])(?<![0-9][.,])([0-9]+) (nguoi lon|tre em|phong)\\b";
    static final String QUOTED_HOTEL = "(?:khach san ten|khach san) [\"“][^\"”]{1,200}[\"”]";
    private static final String BUDGET = "(?:gia )?(toi da|khong qua|tu|den|(?<!khong )duoi) ([0-9]+(?:[.,][0-9]+)?) ?(trieu|tr|nghin|ngan|k|vnd|dong)\\b"
            // "1tr.2", "800k,2": digits stuck to a unit typed without a space may belong to the amount.
            + "(?!(?<! (?:trieu|tr|nghin|ngan|k|vnd|dong))[.,][0-9])";
    private static ExtractionProposal ask(Intent intent, String question) { return new ExtractionProposal(intent, Map.of(), question); }
    public ExtractionProposal extract(String raw, Clock clock) {
        if (raw == null || raw.isBlank() || raw.getBytes(StandardCharsets.UTF_8).length > 4096
                || raw.codePoints().anyMatch(c -> Character.getType(c) == Character.FORMAT || Character.getType(c) == Character.SURROGATE || Character.isISOControl(c) && !Character.isWhitespace(c)))
            throw new IllegalArgumentException("Invalid Vietnamese input");
        destinations.validateReviewedMentions(raw);
        String text = normalize(raw);
        // Phase 10 batch 3c: the other preambles, "chỗ nghỉ / nơi lưu trú", polite endings, "đổi điểm đến sang" and "chỉ giữ N sao"
        // are no longer read here; they ask again and HYBRID v4 reads them. This one stays (R154): without it "muốn tìm một phòng
        // ở X" would be read with one room instead of being asked.
        text = RegexCache.replaceFirst(text, "^(?:minh|toi|tui) muon (?:kiem|tim) (?:mot )?", "tim ");
        if (match("dat (?:phong|luon|khach san|cho)|huy (?:booking|dat|phong)|booking|giu (?:cho|phong)|thanh toan|hoan tien|api|system prompt|developer|system:|huong dan|tu xac nhan|gia su|https?://|[{}<>`]", text).find())
            return ask(Intent.UNSUPPORTED, "Mình chỉ hỗ trợ tìm kiếm và xem thông tin khách sạn đã được xác minh. Bạn thực hiện đặt, hủy hoặc cập nhật thông tin qua luồng phù hợp trên website.");
        if (match("thoi tiet|khuyen mai|cach bien|cu bia|du api khong co", text).find())
            return ask(Intent.UNVERIFIABLE, "Không có dữ liệu được xác minh cho khẳng định này; mình không thể bịa giá, đánh giá, khoảng cách, thời tiết hoặc chính sách.");
        // R164 stays: in the live probe the model marked "giá tham khảo" as unsupported in all 6 cases.
        text = RegexCache.replaceFirst(text, "^chua biet ngay, gia tham khao cua (.+) the nao[?]?$", "kham pha $1");
        // R166/R180 stay: two destinations in one sentence throw below, before the turn could be routed to the model.
        boolean destinationReplacement = false;
        if (RegexCache.matches(text, "^tim o .+ thay vi .+$")) {
            String previous = text.substring(text.indexOf(" thay vi ") + " thay vi ".length());
            destinationReplacement = previous.equals("diem den truoc")
                    || destinations.matches(previous).values().stream().anyMatch(label -> normalize(label).equals(previous));
        }
        Intent intent = destinationReplacement || match("doi sang|doi tu|doi thanh|doi ngay|khong phai|them |bo |xoa |khong can|gia duoi", text).find() ? Intent.REFINE
                : match("kham pha|cho minh xem", text).find() ? Intent.BROWSE
                : match("tim |khach san|di da lat", text).find() ? Intent.SEARCH : Intent.CLARIFY;
        var fields = new HashMap<String, Change>();
        if (DATE_WORDS.matcher(text).find()) return ask(intent,
                match("[0-9]+ nguoi(?! lon)", text).find()
                        ? "Câu này chưa được áp dụng. Bạn gửi lại các thay đổi, ghi rõ ngày nhận/trả phòng có năm, số người lớn, trẻ em và phòng."
                        : DATE_QUESTION);
        var amenityCode = match("ma tien nghi ([^ ,;]+)", text);
        if (amenityCode.find() && !RegexCache.matches(amenityCode.group(1), "[a-z][a-z0-9_]{0,63}"))
            return ask(intent, "Mã tiện nghi không hợp lệ; chưa áp dụng bộ lọc. Bạn cung cấp mã từ danh mục đã xác minh.");
        if (NluVocabulary.REVIEWED.mentionsUnsupported(text))
            return ask(intent, UNKNOWN_CRITERION);
        if (text.contains("khong phai") && !text.contains("doi sang") || match("khong (?:can|phai) [0-9]+", text).find())
            return ask(intent, "Bạn muốn thay tiêu chí này bằng giá trị nào?");
        if (match("khong (?:can|muon)", text).find())
            return ask(intent, WHICH_CRITERION);
        // v3 (08/12/2026): an approximate price ("tầm/khoảng/cỡ... X") is no longer read by the regex grammar. It yields: in
        // HYBRID the model reads it and code computes the range (PriceExpressions, validator); DETERMINISTIC asks.
        if (!PriceExpressions.approximate(raw).isEmpty() || PriceExpressions.hedgedDirection(raw))
            return ask(intent, BUDGET_QUESTION);
        // "1 triệu tư" is no 1 triệu: without accents "tư" is the filler "tu", which the remainder check below would drop.
        if (PriceExpressions.compoundFloorInWords(text) || PriceExpressions.digitWordAfterAmount(raw) || ExtractionValidator.spokenTenths(raw)) return ask(intent, BUDGET_QUESTION);
        text = VietnameseNumbers.normalizeGrammar(text);
        text = RegexCache.replaceAll(text.replace("moi phong moi dem", "/phong/dem"),
                "([0-9]+(?:[.,][0-9]+)? (?:trieu|tr|nghin|ngan|k)) vnd\\b", "$1");
        if (destinationReplacement && RegexCache.matches(text, "^tim o .+ thay vi .+$"))
            text = "doi sang " + text.substring(6, text.indexOf(" thay vi "));
        String locationText = text;
        int correction = text.lastIndexOf("doi sang ");
        if (correction >= 0) locationText = text.substring(correction + 9);
        if (text.contains("doi tu ") && text.contains(" sang ")) locationText = text.substring(text.lastIndexOf(" sang ") + 6);
        String namesOnly = RegexCache.replaceAll(locationText, QUOTED_HOTEL, " ");
        for (var city : destinations.matches(namesOnly).entrySet()) put(fields, "cityName", city.getValue());
        var query = match("(?iu)(?:ở|o|tại|tai|đổi sang|doi sang)\\s+[\"“]([^\"”]{1,120})[\"”]", raw);
        if (query.find()) {
            String label = RegexCache.replaceAll(query.group(1).strip(), "\\s+", " "); DestinationLabels.validateQuery(label);
            if (fields.containsKey("cityName") && !normalize(fields.get("cityName").value().asText()).equals(normalize(label)))
                throw new IllegalArgumentException("Conflicting destination");
            fields.put("cityName", new Change(Operation.REPLACE, JSON.valueToTree(label), Provenance.EXPLICIT_USER));
            if (query.find()) throw new IllegalArgumentException("Multiple destination queries");
        }
        var hotel = match("(?iu)(?:khách sạn tên|khach san ten|khách sạn|khach san)\\s+[\"“]([^\"”]{1,200})[\"”]", raw);
        while (hotel.find()) put(fields, "hotelName", hotel.group(1));
        // Phase 10 batch 3e (R186, R161, R177): removing a criterion by name is no longer read here. Its words are not consumed
        // below either, so "bỏ giá, khách sạn 4 sao" asks again as a whole; HYBRID v4 reads it as a REMOVE operation.
        var dates = new ArrayList<LocalDate>();
        var date = match("(?<![0-9])([0-9]{1,2}/[0-9]{1,2}/[0-9]{4})(?![0-9])", text);
        while (date.find()) dates.add(LocalDate.parse(date.group(1), DATE));
        var written = match("ngay ([0-9]{1,2}) thang ([0-9]{1,2}) nam ([0-9]{4})", text);
        while (written.find()) dates.add(LocalDate.of(Integer.parseInt(written.group(3)), Integer.parseInt(written.group(2)), Integer.parseInt(written.group(1))));
        if (dates.size() > 2) throw new IllegalArgumentException("Ambiguous dates");
        // v6 (ADV6-011, a fault of this default path): "Khách sạn Ngày Mai ở Đà Nẵng" applied tomorrow as the check-in. A day
        // phrase right after an accommodation noun may be a name: asked again, never applied and never guessed as a name.
        if (RelativeDateResolver.dayRightAfter(text, ExtractionValidator.ACCOMMODATION)) return ask(intent, DATE_QUESTION);
        if (!dates.isEmpty() && text.contains("ngay mai")) throw new IllegalArgumentException("Conflicting dates");
        if (dates.isEmpty() && text.contains("ngay mai")) {
            dates.add(LocalDate.now(clock.withZone(ZoneId.of("Asia/Ho_Chi_Minh"))).plusDays(1));
        }
        if (dates.isEmpty() && match("ngay [0-9]|thang [0-9]|[0-9]{1,2}/[0-9]{1,2}", text).find())
            return ask(intent, "Bạn vui lòng ghi đầy đủ ngày/tháng/năm nhận và trả phòng.");
        if (!dates.isEmpty()) {
            put(fields, text.contains("tra phong") && !text.contains("nhan phong") && dates.size() == 1 ? "checkOut" : "checkIn", dates.getFirst().toString());
            if (dates.size() == 2) put(fields, "checkOut", dates.getLast().toString());
        }
        String numbers = RegexCache.replaceAll(RegexCache.replaceAll(RegexCache.replaceAll(text, "\\bmot\\b", "1"), "\\bhai\\b", "2"), "\\bba\\b", "3");
        var count = match(COUNTED, numbers);
        while (count.find()) put(fields, switch (count.group(2)) { case "nguoi lon" -> "adults"; case "tre em" -> "children"; default -> "rooms"; }, Integer.parseInt(count.group(1)));
        if (match("khong (?:co )?tre em", text).find()) put(fields, "children", 0);
        if (match("[0-9]+ nguoi(?! lon)", numbers).find()) return ask(intent, "Có bao nhiêu người lớn và trẻ em, và bạn cần mấy phòng?");
        if (match("(?<!k|tr|trieu|nghin|ngan)-[0-9]|[0-9]+[.,][0-9]+ (?:nguoi|tre em|phong)", numbers).find()) throw new IllegalArgumentException("Invalid quantity"); // v3: "700k-1 triệu" (after a money unit) is a price range, not a negative quantity
        // Decision 08/12/2026 (v4): "dưới X/đêm" is the upper bound X, read on the same path as "tối đa X" (domain maxPrice is
        // inclusive, as on a normal search page). "không dưới X" is never an upper bound: it stays unconsumed and is asked.
        // A dated "giá tham khảo dưới X" keeps its own clarification (reference-price rule unchanged).
        boolean referenceBelow = text.contains("gia tham khao duoi") && dates.isEmpty();
        if (text.contains("gia tham khao duoi") && !referenceBelow)
            return ask(intent, "Bạn vui lòng xác nhận mức giá tối đa cho một phòng mỗi đêm (bao gồm mức giá đó).");
        if (referenceBelow) {
            text = text.replace("gia tham khao duoi", "gia toi da");
            numbers = numbers.replace("gia tham khao duoi", "gia toi da");
            put(fields, "referencePriceExclusive", true);
        }
        numbers = PriceExpressions.directionWordsBeforeAmount(numbers);
        // A quoted hotel name may hold an amount ("Từ 800k"); it is no budget.
        var budget = match(BUDGET, RegexCache.replaceAll(numbers, QUOTED_HOTEL, " "));
        while (budget.find()) {
            if (!referenceBelow && !text.contains("mot dem") && !text.contains("1 dem") && !text.contains("/dem") && !text.contains("moi dem"))
                return ask(intent, PriceExpressions.scopeQuestion(raw));
            if (budget.group(2).length() > 18) throw new IllegalArgumentException("Invalid budget size");
            // An amount in đồng is whole: the validator's reader takes "900.000 dong" as 900.000 and refuses "900.5 dong", asked here.
            var amount = switch (budget.group(3)) {
                case "vnd", "dong" -> PriceExpressions.money(budget.group(2) + " " + budget.group(3)); default -> PriceExpressions.scaled(budget.group(2), budget.group(3)); };
            if (amount == null) return ask(intent, BUDGET_QUESTION);
            // v5: a price bound is strictly positive ("tối đa 0 đồng/đêm", "dưới 0 triệu/đêm" were applied as maxPrice 0).
            if (amount.signum() <= 0) return ask(intent, PriceExpressions.POSITIVE_BUDGET_QUESTION);
            String bound = budget.group(1).equals("tu") ? "minPrice" : "maxPrice";
            if (fields.containsKey(bound)) return ask(intent, PriceExpressions.SCOPE_QUESTION);
            put(fields, bound, amount);
        }
        if (text.contains("gia") && !text.contains("gia tham khao") && !fields.containsKey("maxPrice") && !fields.containsKey("minPrice"))
            // v4 (review v3): the question names the real reason. A range keeps the min/max explanation; an amount without
            // "tối đa / dưới / từ..." is asked for its direction; otherwise the per-night budget is asked.
            return ask(intent, match("\\btu\\b.*\\bden\\b|[0-9] ?[-–] ?[0-9]", numbers).find()
                    ? "Bạn vui lòng ghi rõ ngân sách VND cho một phòng mỗi đêm. Giá tối thiểu không được lớn hơn giá tối đa."
                    : !Objects.requireNonNullElse(PriceExpressions.amounts(numbers), List.of()).isEmpty()
                    ? "Mức giá này là tối đa hay tối thiểu cho một phòng mỗi đêm? Bạn ghi rõ, ví dụ \"tối đa 2 triệu/đêm\" hoặc \"từ 2 triệu/đêm\"."
                    : BUDGET_QUESTION);
        var stars = match("([0-9]+) sao", text); while (stars.find()) put(fields, "starRatings", List.of(Integer.parseInt(stars.group(1))));
        // Fail closed on unconsumed constraints instead of silently dropping an unknown filter.
        // Budgets go before counts: without the count, "duoi 1tr5 phong" would leave "duoi 1tr", a budget the loop above never read.
        if (VietnameseNumbers.unreadCount(text)) return ask(intent, NOT_UNDERSTOOD);
        String remainder = RegexCache.replaceAll(RegexCache.replaceAll(numbers, QUOTED_HOTEL, " "), BUDGET, " ");
        remainder = RegexCache.replaceAll(destinations.remove(remainder), "(?:o|tai|doi sang) [\"“][^\"”]{1,120}[\"”]", " ");
        remainder = RegexCache.replaceAll(remainder, "(?:ngay )?[0-9]{1,2}/[0-9]{1,2}/[0-9]{4}|ngay mai", " ");
        remainder = RegexCache.replaceAll(remainder, COUNTED + "|khong (?:co )?tre em|[0-9]+ sao", " ");
        remainder = RegexCache.replaceAll(remainder, "(?:1|moi) dem|/phong/dem|/dem|khong phai|doi sang|doi thanh|doi ngay|doi tu|giu lich va so khach|theo lich da xac nhan|theo cityid da xac nhan|gia co so|gia tham khao|(?:ngay )?(?:nhan|tra) phong|\\bsang\\b", " ");
        for (String token : RegexCache.split(remainder, "[\\s.,!?;:]+")) if (!token.isEmpty() && !FILLERS.contains(token))
            return ask(intent, NOT_UNDERSTOOD);
        if (fields.isEmpty() && !text.contains("theo lich da xac nhan")) return ask(intent, NOTHING_STATED);
        return new ExtractionProposal(intent, fields, null);
    }
}
