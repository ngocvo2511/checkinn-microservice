package com.example.hotelservice.search;

import com.example.hotelservice.Hotel.dto.response.HotelOfferPageResponse.RatedOffer;
import com.example.hotelservice.Hotel.dto.response.HotelResponse;
import com.example.hotelservice.Review.dto.response.ReviewSummaryResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Rehearses the hosted (Supabase) setup of docker/README.md. Started by docker/text-search-schema-test.py. */
@EnabledIfEnvironmentVariable(named = "TEXT_SEARCH_SCHEMA_TEST", matches = "true")
class HostedDatabaseRehearsalTest {
    private final SearchDatabase database = SearchDatabase.hosted();
    private final SearchIndexStore store = new SearchIndexStore(database.schema);

    @Test
    void theApplicationRoleRebuildsAndSearchesWithinThreeConnections() throws Exception {
        UUID quiet = database.hotel("Mây", "Không gian yên tĩnh, có ban công ngắm hoàng hôn bên bãi tắm.");
        UUID lively = database.hotel("Phố", "Khu phố sôi động và náo nhiệt về đêm.");
        var offers = List.of(offer(lively), offer(quiet));
        var embedder = new TextEmbedder(new FakeEmbeddingModel(), 1, Duration.ofSeconds(5));
        var indexer = new SearchIndexer(database.dataSource, new HotelContentReader(new ObjectMapper()), mock(NearbySights.class), embedder, store);
        indexer.run(true);

        var search = new HotelTextSearch(database.schema, store, embedder, database.jdbc);
        for (var mode : SearchMode.values()) {
            var ranking = search.rank(search.prepare("yên tĩnh", mode, true), offers);
            assertThat(ranking.matches().get(quiet).rank()).as(mode.name()).isEqualTo(1);
        }

        try (var clients = Executors.newFixedThreadPool(7)) {
            var rebuild = clients.submit(() -> indexer.run(true));
            var searches = IntStream.range(0, 60).mapToObj(i -> clients.submit((Callable<Integer>) () ->
                    search.rank(search.prepare("yên tĩnh", SearchMode.HYBRID, true), offers).matches().get(quiet).rank())).toList();
            for (var result : searches) assertThat(result.get()).isEqualTo(1);
            rebuild.get();
        }
        assertThat(new JdbcTemplate(database.dataSource).queryForObject("SELECT current_user", String.class)).isEqualTo("checkinn_hotel_app");
        try (var pool = (HikariDataSource) database.dataSource) {
            assertThat(pool.getHikariPoolMXBean().getTotalConnections()).isLessThanOrEqualTo(3);
            assertThat(pool.getHikariPoolMXBean().getActiveConnections()).isZero();
        }
    }

    private static RatedOffer offer(UUID id) {
        var hotel = mock(HotelResponse.class);
        when(hotel.id()).thenReturn(id);
        return new RatedOffer(hotel, null, new ReviewSummaryResponse(id, 0, null), null);
    }
}
