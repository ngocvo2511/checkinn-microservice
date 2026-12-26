package com.example.aiagent.orchestration;

import com.example.aiagent.tools.ToolId;
import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.*;

/** Model may select evidence, never supply factual claim text or values. Free text is never rendered. */
public final class GroundingGate {
    private static final ObjectMapper JSON = new ObjectMapper(JsonFactory.builder()
            .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(8).build())
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build()).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    public record Fact(String evidenceId, ToolId toolId, long criteriaRevision, JsonNode values) {
        public Fact { values = values.deepCopy(); }
        @Override public JsonNode values() { return values.deepCopy(); }
    }
    public record Answer(String category, String message, List<Fact> facts) { public Answer { facts = List.copyOf(facts); } }
    public Answer validate(String raw, EvidenceLedger ledger, SearchCriteriaState criteria, PolicyExecutor.Scope scope) {
        try {
            if (raw == null || raw.length() > 4096) return safe("GROUNDING_REJECTED");
            var root = JSON.readTree(raw);
            if (!root.isObject() || root.size() != 1 || !root.path("evidenceIds").isArray() || root.path("evidenceIds").size() > 6) return safe("GROUNDING_REJECTED");
            var selected = new ArrayList<EvidenceLedger.Record>(); var seen = new HashSet<String>();
            for (var ref : root.path("evidenceIds")) {
                if (!ref.isTextual() || !seen.add(ref.textValue())) return safe("GROUNDING_REJECTED");
                var evidence = ledger.find(ref.textValue()).orElse(null);
                if (evidence == null || evidence.criteriaRevision() != criteria.revision() || !relevant(evidence, scope)) return safe("GROUNDING_REJECTED");
                selected.add(evidence);
            }
            return answer(selected, criteria, scope);
        } catch (Exception malformed) { return safe("GROUNDING_REJECTED"); }
    }
    /**
     * Application evidence selection: every CURRENT (30s freshness, same criteria revision), scope-relevant record, at
     * most 6 in ledger order, rendered through the same conformance/answer path. When the same READ (tool and normalized
     * arguments) was dispatched again, only its latest record is rendered, so a fresh re-read never duplicates facts.
     * Inventory (A01 offers, A05 availability) is CURRENT only in the turn that read it, so it is never carried over.
     */
    public Answer fromEvidence(EvidenceLedger ledger, SearchCriteriaState criteria, PolicyExecutor.Scope scope) {
        try {
            var latest = new LinkedHashMap<String, EvidenceLedger.Record>();
            for (var r : ledger.current()) if (r.criteriaRevision() == criteria.revision() && relevant(r, scope)) {
                var key = r.toolId() + "|" + r.fingerprint();
                latest.remove(key); latest.put(key, r);
            }
            var selected = latest.values().stream().limit(6).toList();
            return answer(selected, criteria, scope);
        } catch (Exception malformed) { return safe("GROUNDING_REJECTED"); }
    }
    private Answer answer(List<EvidenceLedger.Record> selected, SearchCriteriaState criteria, PolicyExecutor.Scope scope) {
        var facts = new ArrayList<Fact>();
        for (var evidence : selected) facts.add(new Fact(evidence.id(), evidence.toolId(), evidence.criteriaRevision(), render(evidence, criteria)));
        if (facts.isEmpty()) return clarification(criteria);
        if (facts.stream().anyMatch(f -> f.toolId() == ToolId.A01 && inconsistentOnly(f.values()))) return safe("INSUFFICIENT_EVIDENCE");
        boolean excluded = facts.stream().anyMatch(f -> f.values().path("nonconformingExcluded").asInt() > 0);
        return new Answer("GROUNDED", (scope.intent() == PolicyExecutor.Intent.BROWSE
                ? "Danh sách và giá cơ bản (giá cơ sở/tham khảo) trong trang kết quả vừa đọc; chưa có ngày lưu trú và nhóm khách được xác nhận, chưa kiểm tra phòng trống theo ngày. Giá không phải giá cuối cùng được bảo đảm. Dữ liệu không giữ chỗ. Chưa giữ phòng hoặc tạo booking. Bạn cung cấp ngày nhận/trả phòng và số người lớn, trẻ em, phòng để kiểm tra tiếp."
                : "Dữ liệu READ tại thời điểm kiểm tra; giá cơ bản không phải tổng thanh toán, kiểm tra phòng không giữ chỗ. Chính sách hủy là chính sách chung.")
                + (excluded ? " Đã loại kết quả trả về không khớp tiêu chí đã nêu; chỉ hiển thị kết quả khớp trong trang vừa đọc, không phải toàn bộ danh mục." : ""), facts);
    }
    public boolean relevant(EvidenceLedger.Record record, PolicyExecutor.Scope scope) {
        return switch (scope.intent()) {
            case SEARCH, BROWSE -> Set.of(ToolId.A01, ToolId.A07, ToolId.A08).contains(record.toolId());
            case DETAIL -> record.toolId() == ToolId.A02 && record.hotelIds().contains(scope.hotelId());
            case ROOM_DETAIL -> record.toolId() == ToolId.A04 && record.roomHotels().containsKey(scope.roomTypeId())
                    && Objects.equals(scope.hotelId(), record.roomHotels().get(scope.roomTypeId()));
            case ROOMS -> record.toolId() == ToolId.A03 && record.hotelIds().contains(scope.hotelId());
            case AVAILABILITY -> record.toolId() == ToolId.A04 && record.roomHotels().containsKey(scope.roomTypeId())
                    && (scope.hotelId() == null || Objects.equals(scope.hotelId(), record.roomHotels().get(scope.roomTypeId())))
                    || record.toolId() == ToolId.A05 && Objects.equals(scope.roomTypeId(), record.facts().path("roomTypeId").asText());
            case REVIEWS -> record.toolId() == ToolId.A09 && reviewTarget(record.facts(), scope.hotelId());
            case LOCATIONS -> record.toolId() == ToolId.A06;
            case CANCELLATION -> record.toolId() == ToolId.A10;
            case CATALOG -> false; // catalog lookups are mapping inputs, never an answer
        };
    }
    private boolean reviewTarget(JsonNode facts, String hotelId) {
        for (var summary : facts.path("summaries")) if (Objects.equals(hotelId, summary.path("hotelId").asText())) return true;
        for (var missing : facts.path("missingHotelIds")) if (Objects.equals(hotelId, missing.asText())) return true;
        return false;
    }
    private JsonNode render(EvidenceLedger.Record record) {
        var source = record.facts(); ObjectNode out = JSON.createObjectNode();
        // Explicit scalar/structured facts; descriptions, FAQ/policy free text and arbitrary labels never become instructions or claims.
        switch (record.toolId()) {
            case A01 -> {
                var items = out.putArray("items");
                for (var item : source.path("items")) {
                    var card = JSON.createObjectNode();
                    copy(item, card, "hotelId", "name", "cityName", "starRating", "reviews");
                    var offer = JSON.createObjectNode(); copy(item.path("offer"), offer, "roomTypeId", "quantity", "unitPrice", "totalPerNight", "availableRooms", "checkIn", "checkOut", "checkedAt");
                    card.set("baseOfferObservation", offer); items.add(card);
                }
                copy(source, out, "totalElements", "page", "occupancyBasis");
            }
            case A02 -> copy(source, out, "hotelId", "name", "starRating", "lowestBasePrice");
            case A03 -> {
                var rooms = out.putArray("rooms");
                for (var room : source.path("rooms")) { var value = JSON.createObjectNode(); copy(room, value, "roomTypeId", "hotelId", "name", "basePrice", "capacity"); rooms.add(value); }
                copy(source, out, "hotelId", "hasMore");
            }
            case A04 -> copy(source, out, "roomTypeId", "hotelId", "name", "basePrice", "capacity");
            case A05 -> { copy(source, out, "roomTypeId", "checkIn", "checkOut", "quantity", "available", "availableRooms"); out.put("checkedAt", record.checkedAt().toString()); out.put("reservationHold", false); }
            case A06 -> copy(source, out, "locations", "hasMore");
            case A07 -> copy(source, out, "types");
            case A08 -> copy(source, out, "amenities");
            case A09 -> copy(source, out, "summaries", "missingHotelIds");
            case A10 -> { copy(source, out, "version", "checkInTime", "timeZone", "freeCancellationHours"); out.put("scope", "GENERAL_ONLY"); }
        }
        out.put("outcome", record.status().name()); out.put("retrievedAt", record.retrievedAt().toString()); return out;
    }
    private void copy(JsonNode from, ObjectNode to, String... keys) { for (String key : keys) if (from.has(key)) to.set(key, from.get(key).deepCopy()); }
    private JsonNode render(EvidenceLedger.Record record, SearchCriteriaState criteria) {
        var out = (ObjectNode) render(record);
        if (record.toolId() != ToolId.A01) return out;
        // Criteria conformance for directly verifiable A01 witnesses: hotel-service applies starRatings (null star never
        // matches) and inclusive min/max to the same room basePrice reported as offer.unitPrice. A returned card that
        // contradicts an applied criterion is upstream inconsistency: never presented, referenced or compared as a match.
        var stars = criteria.confirmed("starRatings");
        var min = criteria.confirmed("minPrice"); var max = criteria.confirmed("maxPrice");
        boolean strict = criteria.confirmed("referencePriceExclusive") != null;
        var kept = JSON.createArrayNode(); int nonconforming = 0;
        for (var item : out.path("items")) {
            var price = item.at("/baseOfferObservation/unitPrice"); var star = item.path("starRating");
            boolean conforms = (stars == null || stars.isEmpty() || star.isIntegralNumber()
                    && java.util.stream.StreamSupport.stream(stars.spliterator(), false).anyMatch(s -> s.intValue() == star.intValue()))
                    && (min == null || price.isNumber() && price.decimalValue().compareTo(min.decimalValue()) >= 0)
                    && (max == null || price.isNumber() && price.decimalValue().compareTo(max.decimalValue()) <= 0);
            if (!conforms) { nonconforming++; continue; }
            // D1 strict reference-below predicate on the returned page only; the boundary item is excluded, not inconsistent.
            if (strict && price.decimalValue().compareTo(max.decimalValue()) >= 0) continue;
            kept.add(item);
        }
        if (strict || nonconforming > 0) {
            out.set("items", kept); out.remove("totalElements"); out.put("filterScope", "RETURNED_PAGE_ONLY");
            out.put("outcome", kept.isEmpty() ? "EMPTY" : "OK");
        }
        if (nonconforming > 0) out.put("nonconformingExcluded", nonconforming);
        return out;
    }
    /** All returned cards contradicted applied criteria: not a verified empty result, not a match. */
    private static boolean inconsistentOnly(JsonNode values) {
        return values.path("nonconformingExcluded").asInt() > 0 && values.path("items").isEmpty();
    }
    /** Every rendered fact is selected from this turn's refresh outcomes, never from remembered identity data. */
    Answer comparison(List<ResultSetReferences.Identity> identities, PolicyExecutor.Outcome search,
                      List<PolicyExecutor.Outcome> details, EvidenceLedger ledger, SearchCriteriaState criteria) {
        var facts = new ArrayList<Fact>(); var verified = new HashSet<String>();
        for (int i = 0; i < 2; i++) {
            var record = ledger.find(details.get(i).evidenceId()).orElse(null);
            if (record != null && record.toolId() == ToolId.A02 && record.hotelIds().contains(identities.get(i).hotelId())) {
                var values = (ObjectNode) render(record);
                // lowestBasePrice is a detail observation, not refreshed A01 matched-offer pricing.
                values.remove("lowestBasePrice");
                values.put("selectionOrdinal", identities.get(i).ordinal() + 1);
                facts.add(new Fact(record.id(), record.toolId(), record.criteriaRevision(), values));
                verified.add(identities.get(i).hotelId());
            }
        }
        var record = ledger.find(search.evidenceId()).orElse(null);
        String order = "Chưa đủ giá mới của cả hai lựa chọn để kết luận bên nào rẻ hơn.";
        boolean fullPrices = false;
        if (record != null && record.toolId() == ToolId.A01) {
            var values = (ObjectNode) render(record, criteria); var items = values.putArray("items");
            var prices = new ArrayList<JsonNode>();
            for (var identity : identities) for (var item : render(record, criteria).path("items")) {
                if (identity.hotelId().equals(item.path("hotelId").asText()) && verified.contains(identity.hotelId())) {
                    items.add(item); prices.add(item.path("baseOfferObservation").path("unitPrice"));
                }
            }
            // The bounded fresh search may no longer return either selected hotel. Do not invent its offer.
            values.remove("totalElements"); values.put("comparisonScope", "TWO_SELECTED_HOTELS_ONLY");
            if (!items.isEmpty()) facts.add(new Fact(record.id(), record.toolId(), record.criteriaRevision(), values));
            if (prices.size() == 2 && prices.stream().allMatch(JsonNode::isNumber)) {
                int cmp = prices.getFirst().decimalValue().compareTo(prices.getLast().decimalValue());
                order = cmp == 0 ? "Hai lựa chọn có cùng giá cơ sở trong lần đọc mới."
                        : "Lựa chọn thứ " + (cmp < 0 ? identities.getFirst().ordinal() + 1 : identities.getLast().ordinal() + 1) + " có giá cơ sở thấp hơn trong lần đọc mới.";
                fullPrices = true;
            }
        }
        if (facts.isEmpty()) return safe("READ_UNAVAILABLE");
        return new Answer(fullPrices && verified.size() == 2 ? "GROUNDED" : "COMPARISON_PARTIAL",
                order + " Chỉ so sánh giá cơ sở VND/phòng/đêm và đánh giá có evidence mới; không suy giá từ chi tiết khách sạn. "
                        + "Thuộc tính thiếu hoặc lựa chọn đọc lỗi chưa thể xác minh; không coi null hay chưa có đánh giá là điểm 0. "
                        + "Giá không phải tổng thanh toán được bảo đảm; chưa giữ phòng hoặc tạo booking. "
                        + "Khi chưa có ngày lưu trú: chưa kiểm tra phòng trống theo ngày. Chưa đủ tiêu chí để kết luận phù hợp hơn.", facts);
    }
    public Answer clarification(SearchCriteriaState criteria) {
        if (!criteria.hasDestination() && !criteria.hasPreferences()) {
            String missingStay = criteria.hasDates() ? "" : " Bạn cung cấp ngày nhận và trả phòng.";
            String missingGroup = criteria.hasOccupancy() ? "" : " Bạn cung cấp số người lớn, trẻ em và phòng.";
            return new Answer("NEED_DESTINATION", "Bạn muốn tìm ở đâu hoặc khách sạn nào?" + missingStay + missingGroup, List.of());
        }
        return stayClarification(criteria);
    }
    /** Selected-room requests already have a destination through trusted identity, not a location search slot. */
    public Answer stayClarification(SearchCriteriaState criteria) {
        if (!criteria.hasDates()) {
            String message = criteria.confirmed("checkIn") != null
                    ? "Đã ghi nhận ngày nhận phòng. Bạn xác nhận ngày trả phòng; gửi cả hai ngày để xác nhận cặp ngày."
                    : criteria.confirmed("checkOut") != null
                    ? "Đã ghi nhận ngày trả phòng. Bạn xác nhận ngày nhận phòng; gửi cả hai ngày để xác nhận cặp ngày."
                    : "Bạn muốn nhận và trả phòng ngày nào?";
            return new Answer("NEED_DATES", message, List.of());
        }
        if (!criteria.hasOccupancy()) {
            var missing = new ArrayList<String>();
            if (criteria.occupancy("adults") == null) missing.add("số người lớn");
            if (criteria.occupancy("children") == null) missing.add("số trẻ em");
            if (criteria.occupancy("rooms") == null) missing.add("số phòng");
            String message = missing.size() == 3 ? "Vui lòng xác nhận số phòng, người lớn và trẻ em."
                    : "Cần xác nhận " + String.join(" và ", missing) + ". Khi trả lời, gửi cùng các số đã nêu để xác nhận trọn nhóm khách và phòng.";
            return new Answer("NEED_OCCUPANCY", message, List.of());
        }
        return safe("INSUFFICIENT_EVIDENCE");
    }
    public Answer safe(String category) { return new Answer(category, "Chưa đủ dữ liệu được xác minh để trả lời yêu cầu này.", List.of()); }
    public Answer invalidCriteria(RuntimeException invalid) {
        // Only exact server-owned validator reasons select a fixed message; never echo exception text.
        String message = switch (Objects.toString(invalid.getMessage(), "")) {
            case "Past stay" -> "Ngày nhận phòng đã qua theo giờ Việt Nam. Bạn chọn lại cặp ngày nhận và trả phòng.";
            case "Invalid stay" -> "Thời gian lưu trú phải từ 1 đến 30 đêm. Bạn xác nhận lại cặp ngày nhận và trả phòng.";
            case "Invalid occupancy" -> "Số phòng phải từ 1 đến 20, người lớn từ 1 đến 40, trẻ em từ 0 đến 40. Bạn xác nhận lại nhóm khách và phòng.";
            case "Invalid range" -> "Giá tối thiểu không được lớn hơn giá tối đa. Bạn xác nhận lại khoảng giá cho một phòng mỗi đêm.";
            default -> "Tiêu chí chưa hợp lệ; chưa áp dụng thay đổi. Bạn kiểm tra lại các giá trị vừa cung cấp.";
        };
        return new Answer("INVALID_CRITERIA", message, List.of());
    }
}
