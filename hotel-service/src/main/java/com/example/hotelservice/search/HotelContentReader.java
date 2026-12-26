package com.example.hotelservice.search;

import com.example.hotelservice.search.ContentChunk.Key;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

/** Reads public hotel content. The queries never select owner, contact, licence or guest columns. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty("hotel.text-search.enabled")
public class HotelContentReader {
    static final int MAX_REVIEWS = 30;
    static final String PUBLIC_HOTEL = "h.is_active AND h.approved_status = 'APPROVED'";
    private static final Map<String, String> TYPE_NAMES =
            Map.of("HOTEL", "Khách sạn", "VILLA", "Biệt thự", "APARTMENT", "Căn hộ", "GUEST_HOUSE", "Nhà khách");

    private final ObjectMapper json;

    /** {@code latitude} and {@code longitude} are null when the hotel has no usable position. */
    public record HotelContent(UUID hotelId, Double latitude, Double longitude, List<ContentChunk> chunks) {}

    public List<UUID> publicHotelIds(JdbcTemplate jdbc) {
        return jdbc.queryForList("SELECT h.id FROM hotels h WHERE " + PUBLIC_HOTEL + " ORDER BY h.id", UUID.class);
    }

    /** Hotels hidden since their ids were listed are left out. */
    public List<HotelContent> read(JdbcTemplate jdbc, List<UUID> hotelIds) {
        var named = new NamedParameterJdbcTemplate(jdbc);
        var ids = Map.of("ids", hotelIds);
        Map<UUID, HotelContent> hotels = new LinkedHashMap<>();
        named.query("""
                SELECT h.id, h.name, h.accommodation_type, h.description, c.name AS city, p.name AS province,
                       h.address ->> 'latitude' AS latitude, h.address ->> 'longitude' AS longitude
                FROM hotels h LEFT JOIN cities c ON c.id = h.city_id LEFT JOIN provinces p ON p.id = c.parent_id
                WHERE h.id IN (:ids) AND %s ORDER BY h.id
                """.formatted(PUBLIC_HOTEL), ids, row -> {
            UUID id = row.getObject("id", UUID.class);
            String place = Stream.of(row.getString("city"), row.getString("province"))
                    .filter(Objects::nonNull).distinct().collect(Collectors.joining(", "));
            String type = TYPE_NAMES.getOrDefault(Objects.toString(row.getString("accommodation_type"), ""), "Chỗ nghỉ");
            String heading = row.getString("name") + ". " + type + (place.isEmpty() ? "" : " tại " + place) + ".";
            var content = new HotelContent(id, coordinate(row.getString("latitude"), 90), coordinate(row.getString("longitude"), 180), new ArrayList<>());
            add(content, SourceType.HOTEL, id, heading + "\n" + Objects.toString(row.getString("description"), ""));
            hotels.put(id, content);
        });
        if (hotels.isEmpty()) return List.of();

        named.query("""
                SELECT c.hotel_id, c.id, c.title, string_agg(a.title, ', ' ORDER BY a.title, a.id) AS items
                FROM hotel_amenity_categories c JOIN hotel_amenities a ON a.category_id = c.id
                WHERE c.hotel_id IN (:ids) AND c.is_active AND a.is_active GROUP BY c.hotel_id, c.id, c.title
                """, ids, row -> {
            add(hotels.get(row.getObject("hotel_id", UUID.class)), SourceType.AMENITY, row.getObject("id", UUID.class),
                    row.getString("title") + ": " + row.getString("items") + ".");
        });
        named.query("""
                SELECT hotel_id, id, name, description, capacity ->> 'bedType' AS bed, amenities::text AS amenities
                FROM room_types WHERE hotel_id IN (:ids) AND is_active
                """, ids, row -> {
            String bed = Objects.toString(row.getString("bed"), "");
            String amenities = labels(row.getString("amenities"));
            add(hotels.get(row.getObject("hotel_id", UUID.class)), SourceType.ROOM, row.getObject("id", UUID.class),
                    row.getString("name") + ".\n" + Objects.toString(row.getString("description"), "")
                            + (bed.isBlank() ? "" : "\nGiường: " + bed + ".")
                            + (amenities.isEmpty() ? "" : "\nTiện nghi phòng: " + amenities + "."));
        });
        named.query("""
                SELECT p.hotel_id, p.id, coalesce(t.name || ': ', '') || p.content AS content
                FROM hotel_policies p LEFT JOIN policy_category_types t ON t.id = p.category_id
                WHERE p.hotel_id IN (:ids) AND p.is_active
                UNION ALL
                SELECT q.hotel_id, q.id, q.question || ' ' || coalesce(q.answer, '')
                FROM hotel_questions q WHERE q.hotel_id IN (:ids) AND q.is_active
                """, ids, row -> {
            add(hotels.get(row.getObject("hotel_id", UUID.class)), SourceType.POLICY, row.getObject("id", UUID.class), row.getString("content"));
        });
        named.query("""
                SELECT hotel_id, id, title, content FROM (
                    SELECT r.hotel_id, r.id, r.title, r.content,
                           row_number() OVER (PARTITION BY r.hotel_id ORDER BY r.created_at DESC, r.id) AS age
                    FROM hotel_reviews r WHERE r.hotel_id IN (:ids) AND r.status = 'PUBLISHED'
                      AND (btrim(coalesce(r.title, '')) <> '' OR btrim(coalesce(r.content, '')) <> '')) newest
                WHERE age <= %d
                """.formatted(MAX_REVIEWS), ids, row -> {
            add(hotels.get(row.getObject("hotel_id", UUID.class)), SourceType.REVIEW, row.getObject("id", UUID.class),
                    Objects.toString(row.getString("title"), "") + "\n" + Objects.toString(row.getString("content"), ""));
        });
        return List.copyOf(hotels.values());
    }

    private static void add(HotelContent hotel, SourceType type, UUID sourceId, String text) {
        // Hidden between two of the queries.
        if (hotel == null || text == null) return;
        var parts = ContentText.split(ContentText.clean(text));
        for (int i = 0; i < parts.size(); i++) hotel.chunks().add(new ContentChunk(hotel.hotelId(), new Key(type, sourceId, i), parts.get(i)));
    }

    private String labels(String amenities) {
        if (amenities == null) return "";
        try {
            JsonNode node = json.readTree(amenities);
            return StreamSupport.stream(node.spliterator(), false).filter(JsonNode::isTextual).map(JsonNode::asText)
                    .filter(label -> !label.isBlank()).collect(Collectors.joining(", "));
        } catch (JsonProcessingException e) {
            return "";
        }
    }

    private static Double coordinate(String value, double limit) {
        try {
            double parsed = value == null ? Double.NaN : Double.parseDouble(value);
            return Math.abs(parsed) <= limit ? parsed : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
