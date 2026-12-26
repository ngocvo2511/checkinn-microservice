package com.example.hotelservice.search;

import com.example.hotelservice.search.SearchIndexer.Outcome;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.client.RestClientException;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Started by docker/text-search-schema-test.py. */
@EnabledIfEnvironmentVariable(named = "TEXT_SEARCH_SCHEMA_TEST", matches = "true")
class SearchIndexPostgresTest {
    private final SearchDatabase database = new SearchDatabase();
    private final JdbcTemplate jdbc = database.jdbc;
    private final SearchIndexStore store = new SearchIndexStore(database.schema);
    private final NearbySights sights = mock(NearbySights.class);
    private final FakeEmbeddingModel model = new FakeEmbeddingModel();

    @BeforeEach
    void noSights() {
        when(sights.describe(anyDouble(), anyDouble())).thenReturn(Optional.empty());
    }

    @Test
    void indexesEveryPublicSourceAndNothingPrivate() {
        UUID hotel = fullHotel();
        when(sights.describe(16.07, 108.22)).thenReturn(Optional.of("Gần biển."));
        assertThat(run(model, false)).isEqualTo(Outcome.SUCCEEDED);

        assertThat(types(hotel)).containsExactly("AMENITY", "HOTEL", "NEARBY", "POLICY", "REVIEW", "ROOM");
        String all = String.join("\n", jdbc.queryForList("SELECT content FROM search.chunks", String.class));
        assertThat(all).contains("Khách sạn Sóng. Khách sạn tại Sơn Trà, Đà Nẵng.", "Tiện nghi chung: Hồ bơi, Wi-Fi.",
                        "Giường: 1 giường đôi.", "Tiện nghi phòng: Ban công, Bàn làm việc.", "Hủy phòng: Miễn phí.", "Có chỗ đỗ xe không? Có.",
                        "[số điện thoại]", "[email]")
                .doesNotContain("0912345678", "private@owner.test", "TAX-PRIVATE", "0987654321", "me@guest.test", "Phòng đã đóng",
                        "Tiện nghi đã tắt", "Bình luận chờ duyệt");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM search.chunks WHERE embedding IS NULL OR model_version <> 'fake-1'", Long.class)).isZero();
        var state = store.state(jdbc);
        assertThat(state.modelVersion()).isEqualTo("fake-1");
        assertThat(state.completedAt()).isNotNull();
        assertThat(store.lastRun(jdbc)).get().satisfies(r -> {
            assertThat(r.status()).isEqualTo("SUCCEEDED");
            assertThat(r.hotels()).isEqualTo(1);
            assertThat(r.embedded()).isEqualTo(r.chunks());
        });
    }

    @Test
    void embedsOnlyWhatChanged() {
        UUID changed = database.hotel("A", "Yên tĩnh.");
        jdbc.update("INSERT INTO room_types (hotel_id, name) VALUES (?, 'Phòng đôi')", changed);
        database.hotel("B", "Sôi động.");
        run(model, false);
        long revision = store.state(jdbc).revision();
        model.calls = 0;

        run(model, false);
        assertThat(model.calls).isZero();
        assertThat(store.state(jdbc).revision()).isEqualTo(revision);

        jdbc.update("UPDATE hotels SET description = 'Gần biển.' WHERE id = ?", changed);
        run(model, false);
        assertThat(model.calls).isEqualTo(1);
        assertThat(store.state(jdbc).revision()).isEqualTo(revision + 1);

        run(model, true);
        assertThat(model.calls).isEqualTo(1 + 3);
    }

    @Test
    void shorterDescriptionRemovesItsLastParts() {
        UUID hotel = database.hotel("A", "Một câu có đúng sáu từ. ".repeat(100));
        run(model, false);
        assertThat(count(hotel)).isGreaterThan(2);
        jdbc.update("UPDATE hotels SET description = 'Ngắn.' WHERE id = ?", hotel);
        run(model, false);
        assertThat(count(hotel)).isEqualTo(1);
    }

    @Test
    void hiddenHotelsLeaveTheIndex() {
        UUID kept = database.hotel("A", "x");
        UUID inactive = database.hotel("B", "x");
        UUID rejected = database.hotel("C", "x");
        UUID deleted = database.hotel("D", "x");
        run(model, false);
        jdbc.update("UPDATE hotels SET is_active = false WHERE id = ?", inactive);
        jdbc.update("UPDATE hotels SET approved_status = 'REJECTED' WHERE id = ?", rejected);
        jdbc.update("DELETE FROM hotels WHERE id = ?", deleted);
        run(model, false);
        assertThat(jdbc.queryForList("SELECT DISTINCT hotel_id FROM search.chunks", UUID.class)).containsExactly(kept);
        assertThat(store.lastRun(jdbc).orElseThrow().removed()).isEqualTo(3);
    }

    @Test
    void onlyOneRunAtATime() throws Exception {
        database.hotel("A", "x");
        try (var other = database.dataSource.getConnection(); var statement = other.createStatement()) {
            statement.execute("SELECT pg_advisory_lock(" + SearchIndexer.LOCK + ")");
            assertThat(run(model, false)).isEqualTo(Outcome.ALREADY_RUNNING);
            assertThat(store.lastRun(jdbc)).isEmpty();
        }
        // The lock ends with the connection, so a crashed service cannot block later runs.
        org.junit.jupiter.api.Assertions.assertTimeout(Duration.ofSeconds(10), () -> {
            while (run(model, false) != Outcome.SUCCEEDED) Thread.sleep(50);
        });
        assertThat(run(model, false)).isEqualTo(Outcome.SUCCEEDED);
    }

    @Test
    void aNewModelVersionReplacesEveryVector() {
        database.hotel("A", "x");
        database.hotel("B", "y");
        run(model, false);
        var next = new FakeEmbeddingModel("fake-2");
        assertThat(store.state(jdbc).modelVersion()).isEqualTo("fake-1");
        run(next, false);
        assertThat(next.calls).isEqualTo(2);
        assertThat(jdbc.queryForList("SELECT DISTINCT model_version FROM search.chunks", String.class)).containsExactly("fake-2");
        assertThat(store.state(jdbc).modelVersion()).isEqualTo("fake-2");
    }

    @Test
    void withoutAModelTheTextIsIndexedAndTheVectorsFollowLater() {
        UUID hotel = database.hotel("A", "x");
        assertThat(run(null, false)).isEqualTo(Outcome.SUCCEEDED);
        assertThat(count(hotel)).isEqualTo(1);
        assertThat(store.state(jdbc).completedAt()).isNotNull();
        assertThat(store.state(jdbc).modelVersion()).isNull();
        run(model, false);
        assertThat(model.calls).isEqualTo(1);
        assertThat(store.state(jdbc).modelVersion()).isEqualTo("fake-1");
        run(null, false);
        assertThat(jdbc.queryForObject("SELECT count(embedding) FROM search.chunks", Long.class)).isEqualTo(1);
    }

    @Test
    void anOutageOfPlaceServiceKeepsTheOldSightsAndAsksOnlyOnce() {
        UUID first = located(database.hotel("A", "x"));
        located(database.hotel("B", "x"));
        when(sights.describe(16.07, 108.22)).thenReturn(Optional.of("Gần biển."));
        run(model, false);
        reset(sights);
        when(sights.describe(anyDouble(), anyDouble())).thenThrow(new RestClientException("down"));
        jdbc.update("UPDATE hotels SET description = 'mới' WHERE id = ?", first);
        assertThat(run(model, false)).isEqualTo(Outcome.SUCCEEDED);
        verify(sights, times(1)).describe(anyDouble(), anyDouble());
        assertThat(types(first)).contains("NEARBY");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM search.chunks WHERE content LIKE '%mới%'", Long.class)).isEqualTo(1);

        reset(sights);
        when(sights.describe(anyDouble(), anyDouble())).thenReturn(Optional.empty());
        run(model, false);
        assertThat(types(first)).doesNotContain("NEARBY");
    }

    @Test
    void hotelsWithoutAUsablePositionSkipTheSights() {
        UUID text = database.hotel("A", "x");
        jdbc.update("UPDATE hotels SET address = '{\"latitude\": \"?\", \"longitude\": 500}' WHERE id = ?", text);
        database.hotel("B", "x");
        assertThat(run(model, false)).isEqualTo(Outcome.SUCCEEDED);
        verify(sights, never()).describe(anyDouble(), anyDouble());
    }

    @Test
    void aFailedRunIsRecordedAndTheNextOneContinues() {
        database.hotel("A", "x");
        database.hotel("B", "x");
        var failing = new FakeEmbeddingModel() {
            @Override public synchronized float[] embed(String text) {
                if (calls == 1) throw new IllegalStateException("broken");
                return super.embed(text);
            }
        };
        assertThat(run(failing, false)).isEqualTo(Outcome.FAILED);
        assertThat(store.lastRun(jdbc).orElseThrow().errorCode()).isEqualTo("IllegalStateException");
        assertThat(store.state(jdbc).completedAt()).isNull();
        run(model, false);
        assertThat(model.calls).isEqualTo(1);
        assertThat(store.state(jdbc).completedAt()).isNotNull();
    }

    @Test
    void anInterruptedRunIsMarkedAndOldRunsArePruned() {
        jdbc.update("INSERT INTO search.index_runs (kind, status) SELECT 'REFRESH', 'RUNNING' FROM generate_series(1, 230)");
        run(model, false);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM search.index_runs WHERE status = 'RUNNING'", Long.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM search.index_runs", Long.class)).isLessThanOrEqualTo(201);
    }

    private Outcome run(EmbeddingModel model, boolean rebuild) {
        return new SearchIndexer(database.dataSource, new HotelContentReader(new ObjectMapper()), sights,
                new TextEmbedder(model, 1, Duration.ZERO), store).run(rebuild);
    }

    private UUID located(UUID hotel) {
        jdbc.update("UPDATE hotels SET address = '{\"latitude\": 16.07, \"longitude\": 108.22}' WHERE id = ?", hotel);
        return hotel;
    }

    private long count(UUID hotel) {
        return jdbc.queryForObject("SELECT count(*) FROM search.chunks WHERE hotel_id = ?", Long.class, hotel);
    }

    private List<String> types(UUID hotel) {
        return jdbc.queryForList("SELECT DISTINCT source_type FROM search.chunks WHERE hotel_id = ? ORDER BY 1", String.class, hotel);
    }

    private UUID fullHotel() {
        UUID hotel = located(database.hotel("Khách sạn Sóng", "Liên hệ 0987654321 hoặc me@guest.test."));
        UUID province = UUID.randomUUID(), city = UUID.randomUUID(), on = UUID.randomUUID(), off = UUID.randomUUID(), policy = UUID.randomUUID();
        jdbc.update("INSERT INTO provinces VALUES (?, 'Đà Nẵng')", province);
        jdbc.update("INSERT INTO cities VALUES (?, 'Sơn Trà', ?)", city, province);
        jdbc.update("UPDATE hotels SET city_id = ? WHERE id = ?", city, hotel);
        jdbc.update("INSERT INTO hotel_amenity_categories VALUES (?, ?, 'Tiện nghi chung', true), (?, ?, 'Tiện nghi đã tắt', false)", on, hotel, off, hotel);
        jdbc.update("INSERT INTO hotel_amenities (category_id, title, is_active) VALUES (?, 'Wi-Fi', true), (?, 'Hồ bơi', true), (?, 'Tiện nghi đã tắt', false), (?, 'Khác', true)", on, on, on, off);
        jdbc.update("INSERT INTO room_types (hotel_id, name, capacity, amenities) VALUES (?, 'Phòng đôi', '{\"bedType\": \"1 giường đôi\"}', '[\"Ban công\", \"Bàn làm việc\", 5]')", hotel);
        jdbc.update("INSERT INTO room_types (hotel_id, name, is_active) VALUES (?, 'Phòng đã đóng', false)", hotel);
        jdbc.update("INSERT INTO policy_category_types VALUES (?, 'Hủy phòng')", policy);
        jdbc.update("INSERT INTO hotel_policies (hotel_id, category_id, content) VALUES (?, ?, 'Miễn phí.')", hotel, policy);
        jdbc.update("INSERT INTO hotel_questions (hotel_id, question, answer) VALUES (?, 'Có chỗ đỗ xe không?', 'Có.')", hotel);
        jdbc.update("INSERT INTO hotel_reviews (hotel_id, title, content) SELECT ?, 'Tốt', 'Lần ' || g FROM generate_series(1, 35) g", hotel);
        jdbc.update("INSERT INTO hotel_reviews (hotel_id, content, status) VALUES (?, 'Bình luận chờ duyệt', 'PENDING')", hotel);
        run(model, false);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM search.chunks WHERE source_type = 'REVIEW'", Long.class)).isEqualTo(30);
        model.calls = 0;
        jdbc.update("DELETE FROM search.chunks");
        return hotel;
    }
}
