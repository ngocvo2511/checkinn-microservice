package com.example.hotelservice.search;

import com.example.hotelservice.search.PassageSearch.Passage;
import com.example.hotelservice.search.TextSearchUnavailableException.Reason;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityNotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;

import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/** Started by docker/text-search-schema-test.py. */
@EnabledIfEnvironmentVariable(named = "TEXT_SEARCH_SCHEMA_TEST", matches = "true")
class PassageSearchPostgresTest {
    private final SearchDatabase database = new SearchDatabase();
    private final SearchIndexStore store = new SearchIndexStore(database.schema);
    private final UUID balcony = UUID.randomUUID();
    private final UUID plain = UUID.randomUUID();
    private UUID hotel;
    private UUID other;

    @BeforeEach
    void index() {
        hotel = database.hotel("Mây", "Khách sạn nhỏ trên đồi.");
        other = database.hotel("Sóng", "Ngay cạnh biển.");
        database.jdbc.update("INSERT INTO hotel_policies (hotel_id, content) VALUES (?, 'Không nhận thú cưng.')", hotel);
        database.jdbc.update("INSERT INTO hotel_questions (hotel_id, question, answer) VALUES (?, 'Có chỗ đậu ô tô không?', 'Có bãi đỗ xe miễn phí.')", hotel);
        database.jdbc.update("INSERT INTO hotel_policies (hotel_id, content) VALUES (?, 'Nhận thú cưng dưới 5 kg.')", other);
        database.jdbc.update("INSERT INTO hotel_reviews (hotel_id, content) VALUES (?, 'Thú cưng thú cưng thú cưng ở đây rất vui.')", hotel);
        database.jdbc.update("INSERT INTO room_types (id, hotel_id, name, description) VALUES (?, ?, 'Phòng Đồi', 'Có ban công rộng.')", balcony, hotel);
        database.jdbc.update("INSERT INTO room_types (id, hotel_id, name, description) VALUES (?, ?, 'Phòng Vườn', 'Không có ban công.')", plain, hotel);
        new SearchIndexer(database.dataSource, new HotelContentReader(new ObjectMapper()), mock(NearbySights.class), embedder("fake-1"), store).run(false);
    }

    @Test
    void readsOnlyTheContentOfTheAskedHotelAndNeverAReview() {
        var found = search("fake-1").hotel(hotel, null, "có cho mang thú cưng không");
        assertThat(found).hasSizeLessThanOrEqualTo(4);
        assertThat(found.get(0)).satisfies(p -> {
            assertThat(p.content()).isEqualTo("Không nhận thú cưng.");
            assertThat(p.type()).isEqualTo("POLICY");
            assertThat(p.source()).matches("policy:[0-9a-f-]{36}:0");
        });
        assertThat(found).extracting(Passage::content).noneMatch(c -> c.contains("5 kg") || c.contains("rất vui"));
        assertThat(found).extracting(Passage::score).isSortedAccordingTo(java.util.Comparator.reverseOrder());
    }

    @Test
    void aRoomQuestionLeavesOutTheOtherRooms() {
        assertThat(search("fake-1").hotel(hotel, balcony, "ban công")).extracting(Passage::content)
                .anyMatch(c -> c.contains("Phòng Đồi")).noneMatch(c -> c.contains("Phòng Vườn"));
        assertThat(search("fake-1").hotel(hotel, null, "ban công")).extracting(Passage::content).anyMatch(c -> c.contains("Phòng Vườn"));
        database.jdbc.update("UPDATE room_types SET is_active = false WHERE id = ?", balcony);
        assertThat(search("fake-1").hotel(hotel, balcony, "ban công")).extracting(Passage::type).doesNotContain("ROOM");
    }

    @Test
    void aHotelHiddenAfterIndexingIsNotFound() {
        database.jdbc.update("UPDATE hotels SET approved_status = 'PENDING' WHERE id = ?", hotel);
        assertThatThrownBy(() -> search("fake-1").hotel(hotel, null, "thú cưng")).isInstanceOf(EntityNotFoundException.class);
        database.jdbc.update("UPDATE hotels SET is_active = false WHERE id = ?", other);
        assertThatThrownBy(() -> search("fake-1").hotel(other, null, "thú cưng")).isInstanceOf(EntityNotFoundException.class);
        assertThatThrownBy(() -> search("fake-1").hotel(UUID.randomUUID(), null, "thú cưng")).isInstanceOf(EntityNotFoundException.class);
    }

    @Test
    void vectorsOfAnotherModelAreNotReady() {
        assertThatThrownBy(() -> search("fake-2").hotel(hotel, null, "thú cưng")).isInstanceOfSatisfying(TextSearchUnavailableException.class,
                e -> assertThat(e.getReason()).isEqualTo(Reason.SEARCH_NOT_READY));
    }

    private PassageSearch search(String version) {
        var beans = new DefaultListableBeanFactory();
        beans.registerSingleton("embedder", embedder(version));
        beans.registerSingleton("schema", database.schema);
        beans.registerSingleton("store", store);
        return new PassageSearch(HelpArticlesTest.articles(null), beans.getBeanProvider(TextEmbedder.class), beans.getBeanProvider(SearchSchema.class),
                beans.getBeanProvider(SearchIndexStore.class), database.jdbc);
    }

    private static TextEmbedder embedder(String version) {
        return new TextEmbedder(new FakeEmbeddingModel(version), 1, Duration.ofSeconds(1));
    }
}
