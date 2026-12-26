package com.example.hotelservice.search;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.ExpectedCount.times;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.queryParam;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class NearbySightsTest {
    private final RestClient.Builder builder = RestClient.builder().baseUrl("http://place-service");
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private Instant now = Instant.parse("2026-12-25T00:00:00Z");
    private final NearbySights sights = new NearbySights(builder.build(), new Clock() {
        @Override public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    });

    @Test
    void namesSightsNearestFirstWithDistanceAndMarksBeaches() {
        answer(times(1), sight("Cầu Rồng", "LANDMARK", 16.0135) + "," + sight("Bãi biển Mỹ Khê", "BEACH", 16.0036));
        assertThat(sights.describe(16.0, 108.0)).contains(
                "Gần biển. Địa điểm lân cận: Bãi biển Mỹ Khê (bãi biển, 400 m), Cầu Rồng (1,5 km).");
        server.verify();
    }

    @Test
    void keepsTheNearestBeachEvenWhenTenBetterKnownSightsExist() {
        String known = IntStream.range(0, 12).mapToObj(i -> sight("Điểm " + i, "MUSEUM", 16.001)).collect(Collectors.joining(","));
        answer(times(1), known + "," + sight("Bãi xa", "BEACH", 16.02) + "," + sight("Bãi gần", "BEACH", 16.01));
        assertThat(sights.describe(16.0, 108.0).orElseThrow()).contains("Bãi gần").doesNotContain("Bãi xa")
                .satisfies(text -> assertThat(text.split("\\(")).hasSize(NearbySights.MAX_SIGHTS + 1));
    }

    @Test
    void nothingNearbyIsAnAnswerAndIsReused() {
        answer(times(1), "");
        assertThat(sights.describe(16.0, 108.0)).isEmpty();
        assertThat(sights.describe(16.0, 108.0)).isEmpty();
        server.verify();
    }

    @Test
    void readsAgainAfterSixHours() {
        answer(times(2), sight("Cầu Rồng", "LANDMARK", 16.001));
        sights.describe(16.0, 108.0);
        now = now.plus(Duration.ofHours(7));
        sights.describe(16.0, 108.0);
        server.verify();
    }

    @Test
    void anOutageIsReportedAndNotRemembered() {
        server.expect(times(2), request -> {}).andRespond(withServerError());
        for (int i = 0; i < 2; i++) assertThatThrownBy(() -> sights.describe(16.0, 108.0)).isInstanceOf(RestClientException.class);
        server.verify();
    }

    private void answer(org.springframework.test.web.client.ExpectedCount count, String sights) {
        server.expect(count, requestTo(org.hamcrest.Matchers.startsWith("http://place-service/places/planning-candidates?")))
                .andExpect(queryParam("kind", "SIGHT")).andExpect(queryParam("radiusKm", "3.0"))
                .andRespond(withSuccess("[" + sights + "]", MediaType.APPLICATION_JSON));
    }

    private static String sight(String name, String theme, double latitude) {
        return "{\"id\":\"00000000-0000-0000-0000-000000000001\",\"name\":\"" + name + "\",\"theme\":\"" + theme
                + "\",\"latitude\":" + latitude + ",\"longitude\":108.0,\"hours\":[]}";
    }
}
