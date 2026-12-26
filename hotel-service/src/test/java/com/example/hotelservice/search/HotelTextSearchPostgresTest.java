package com.example.hotelservice.search;

import com.example.hotelservice.Hotel.dto.response.HotelOfferPageResponse.RatedOffer;
import com.example.hotelservice.Hotel.dto.response.HotelResponse;
import com.example.hotelservice.Review.dto.response.ReviewSummaryResponse;
import com.example.hotelservice.search.HotelTextSearch.Ranking;
import com.example.hotelservice.search.TextSearchUnavailableException.Reason;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Started by docker/text-search-schema-test.py. */
@EnabledIfEnvironmentVariable(named = "TEXT_SEARCH_SCHEMA_TEST", matches = "true")
@ExtendWith(OutputCaptureExtension.class)
class HotelTextSearchPostgresTest {
    private final SearchDatabase database = new SearchDatabase();
    private final JdbcTemplate jdbc = database.jdbc;
    private final SearchIndexStore store = new SearchIndexStore(database.schema);
    private UUID quiet;
    private UUID beach;
    private UUID lively;

    @BeforeEach
    void index() {
        quiet = database.hotel("Mây", "Không gian yên tĩnh, có ban công ngắm hoàng hôn bên bãi tắm.");
        beach = database.hotel("Sóng", "Biển biển biển, ngay cạnh biển.");
        lively = database.hotel("Phố", "Khu phố sôi động và náo nhiệt về đêm.");
        refresh(new FakeEmbeddingModel());
    }

    @Test
    void everyModeReturnsTheSameHotelsInItsOwnOrder() {
        for (var mode : SearchMode.values()) {
            var ranking = search(new FakeEmbeddingModel(), "vắng vẻ", mode, quiet, beach, lively);
            assertThat(ranking.matches()).containsOnlyKeys(quiet, beach, lively);
            assertThat(ranking.matches().values().stream().map(m -> m.rank())).containsExactlyInAnyOrder(1, 2, 3);
            assertThat(ranking.info().mode()).isEqualTo(mode);
            assertThat(ranking.info().reranked()).isEqualTo(mode == SearchMode.HYBRID);
        }
    }

    @Test
    void meaningFindsAHotelThatSharesNoWordWithTheQuery() {
        var semantic = search(new FakeEmbeddingModel(), "vắng vẻ", SearchMode.SEMANTIC, quiet, beach, lively);
        assertThat(semantic.matches().get(quiet).rank()).isEqualTo(1);
        assertThat(semantic.matches().get(quiet).sources()).containsExactly(SourceType.HOTEL);
        var keyword = search(new FakeEmbeddingModel(), "vắng vẻ", SearchMode.KEYWORD, quiet, beach, lively);
        assertThat(keyword.matches().values()).allSatisfy(m -> assertThat(m.score()).isZero());
        assertThat(keyword.info().modelVersion()).isNull();
    }

    @Test
    void rerankingPutsTheHotelThatMeetsEveryWishFirst() {
        String wishes = "yên tĩnh, gần biển, ban công ngắm hoàng hôn";
        assertThat(search(new FakeEmbeddingModel(), wishes, SearchMode.HYBRID, quiet, beach, lively).matches().get(quiet).rank()).isEqualTo(1);
    }

    @Test
    void aSharedAmenityTextDoesNotBeatTheHotelsOwnDescription() {
        UUID category = UUID.randomUUID();
        jdbc.update("INSERT INTO hotel_amenity_categories VALUES (?, ?, 'Biển', true)", category, lively);
        jdbc.update("INSERT INTO hotel_amenities (category_id, title) VALUES (?, 'Bãi tắm')", category);
        refresh(new FakeEmbeddingModel());
        var matches = search(new FakeEmbeddingModel(), "biển", SearchMode.SEMANTIC, beach, lively).matches();
        assertThat(matches.get(beach).rank()).isEqualTo(1);
        assertThat(matches.get(lively).sources()).containsExactly(SourceType.AMENITY);
    }

    @Test
    void onlyTheGivenHotelsAreRanked() {
        assertThat(search(new FakeEmbeddingModel(), "biển", SearchMode.SEMANTIC, lively).matches()).containsOnlyKeys(lively);
        assertThat(search(new FakeEmbeddingModel(), "biển", SearchMode.HYBRID).matches()).isEmpty();
    }

    @Test
    void vectorsOfAnotherModelAreNeverCompared() {
        jdbc.update("UPDATE search.chunks SET model_version = 'other' WHERE hotel_id = ?", quiet);
        assertThat(search(new FakeEmbeddingModel(), "vắng vẻ", SearchMode.SEMANTIC, quiet, beach).matches().get(quiet).score()).isZero();

        var next = new FakeEmbeddingModel("fake-2");
        assertUnavailable(Reason.SEARCH_NOT_READY, () -> search(next, "vắng vẻ", SearchMode.SEMANTIC, quiet));
        assertUnavailable(Reason.SEARCH_NOT_READY, () -> search(next, "vắng vẻ", SearchMode.HYBRID, quiet));
        assertThat(search(next, "yên tĩnh", SearchMode.KEYWORD, quiet, beach).matches().get(quiet).rank()).isEqualTo(1);
    }

    @Test
    void hotelsNotIndexedYetComeLast() {
        UUID unknown = new UUID(0, 1);
        for (var mode : SearchMode.values()) {
            var match = search(new FakeEmbeddingModel(), "yên tĩnh", mode, unknown, quiet, lively).matches().get(unknown);
            assertThat(match.rank()).isEqualTo(3);
            assertThat(match.sources()).isEmpty();
        }
    }

    @Test
    void aChangedIndexIsUsedByTheNextSearch() {
        var before = search(new FakeEmbeddingModel(), "sân thượng", SearchMode.KEYWORD, quiet, lively);
        jdbc.update("UPDATE hotels SET description = 'Có sân thượng.' WHERE id = ?", lively);
        refresh(new FakeEmbeddingModel());
        var service = service(new FakeEmbeddingModel());
        assertThat(rank(service, "sân thượng", SearchMode.KEYWORD, quiet, lively).matches().get(lively).score()).isPositive();
        jdbc.update("UPDATE hotels SET description = 'Có hồ bơi.' WHERE id = ?", lively);
        refresh(new FakeEmbeddingModel());
        var after = rank(service, "sân thượng", SearchMode.KEYWORD, quiet, lively);
        assertThat(after.matches().get(lively).score()).isZero();
        assertThat(after.info().indexRevision()).isGreaterThan(before.info().indexRevision());
    }

    @Test
    void withoutAModelOnlyKeywordSearchAnswers() {
        assertUnavailable(Reason.SEARCH_NOT_READY, () -> search(null, "yên tĩnh", SearchMode.HYBRID, quiet));
        assertThat(search(null, "yên tĩnh", SearchMode.KEYWORD, quiet).matches().get(quiet).score()).isPositive();
    }

    @Test
    void nothingIsReadyBeforeTheFirstCompleteRun() {
        jdbc.update("UPDATE search.index_state SET completed_at = NULL");
        for (var mode : SearchMode.values())
            assertUnavailable(Reason.SEARCH_NOT_READY, () -> search(new FakeEmbeddingModel(), "yên tĩnh", mode, quiet));
    }

    @Test
    void repeatedSearchesAreEqualAndTheQueryIsNotLogged(CapturedOutput output) {
        String query = "yên tĩnh, gọi 0901234567";
        var first = search(new FakeEmbeddingModel(), query, SearchMode.HYBRID, quiet, beach, lively);
        assertThat(search(new FakeEmbeddingModel(), query, SearchMode.HYBRID, lively, quiet, beach)).isEqualTo(first);
        assertThat(output.getAll()).contains("[TEXT_SEARCH] mode=HYBRID").doesNotContain("0901234567");
    }

    private Ranking search(EmbeddingModel model, String query, SearchMode mode, UUID... hotels) {
        return rank(service(model), query, mode, hotels);
    }

    private static Ranking rank(HotelTextSearch service, String query, SearchMode mode, UUID... hotels) {
        return service.rank(service.prepare(query, mode, true), offers(hotels));
    }

    private HotelTextSearch service(EmbeddingModel model) {
        return new HotelTextSearch(database.schema, store, new TextEmbedder(model, 1, Duration.ZERO), jdbc);
    }

    private void refresh(EmbeddingModel model) {
        new SearchIndexer(database.dataSource, new HotelContentReader(new ObjectMapper()), mock(NearbySights.class),
                new TextEmbedder(model, 1, Duration.ZERO), store).run(false);
    }

    private static List<RatedOffer> offers(UUID... hotels) {
        return Arrays.stream(hotels).map(id -> {
            var hotel = mock(HotelResponse.class);
            when(hotel.id()).thenReturn(id);
            return new RatedOffer(hotel, null, new ReviewSummaryResponse(id, 0, null), null);
        }).toList();
    }

    private static void assertUnavailable(Reason reason, org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(TextSearchUnavailableException.class, e -> assertThat(e.getReason()).isEqualTo(reason));
    }
}
