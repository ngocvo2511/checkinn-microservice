package com.example.hotelservice.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class BusinessSettingsTest {
    private final RestClient.Builder builder = RestClient.builder().baseUrl("http://regulations");
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private Instant now = Instant.parse("2026-12-28T00:00:00Z");
    private final BusinessSettings settings = new BusinessSettings(builder.build(), new Clock() {
        @Override public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }, 15);

    @Test
    void readsAllSettingsOnceAndFollowsAChangeWithinAMinute() {
        answer(setting("HOLD_EXPIRY_MINUTES", "20", true) + "," + setting("POINTS_EARN_CONVERSION_RATE", "10000", true) + ","
                + setting("POINTS_REDEMPTION_CONVERSION_RATE", "500.00", true) + "," + setting("REVIEW_REWARD_POINTS", "0", true));
        answer(setting("HOLD_EXPIRY_MINUTES", "30", true));
        assertThat(settings.minutes()).isEqualTo(20);
        assertThat(settings.amountPerEarnedPoint().orElseThrow()).isEqualByComparingTo("10000");
        assertThat(settings.discountPerPoint().orElseThrow()).isEqualByComparingTo("500");
        assertThat(settings.reviewPoints()).isEmpty();
        now = now.plusSeconds(59);
        assertThat(settings.minutes()).isEqualTo(20);
        now = now.plusSeconds(1);
        assertThat(settings.minutes()).isEqualTo(30);
        server.verify();
    }

    @Test
    void anOutageKeepsTheHoldTimeButHidesTheOtherValuesAndIsNotRetriedAtOnce() {
        answer(setting("HOLD_EXPIRY_MINUTES", "20", true) + "," + setting("POINTS_EARN_CONVERSION_RATE", "10000", true));
        server.expect(once(), requestTo("http://regulations/api/regulations")).andRespond(withServerError());
        assertThat(settings.minutes()).isEqualTo(20);
        now = now.plusSeconds(60);
        assertThat(settings.minutes()).isEqualTo(20);
        assertThat(settings.amountPerEarnedPoint()).isEmpty();
        server.verify();
    }

    @Test
    void usesTheDefaultWhenNothingWasEverRead() {
        server.expect(once(), requestTo("http://regulations/api/regulations")).andRespond(withServerError());
        assertThat(settings.minutes()).isEqualTo(15);
        assertThat(settings.discountPerPoint()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"4", "61", "15.5", "-10", "abc", ""})
    void refusesAStoredHoldTimeOutsideTheLimits(String value) {
        answer(setting("HOLD_EXPIRY_MINUTES", value, true));
        assertThat(settings.minutes()).isEqualTo(15);
    }

    @Test
    void ignoresASettingThatIsSwitchedOff() {
        answer(setting("HOLD_EXPIRY_MINUTES", "30", false));
        assertThat(settings.minutes()).isEqualTo(15);
    }

    private void answer(String rows) {
        server.expect(once(), requestTo("http://regulations/api/regulations")).andRespond(withSuccess("[" + rows + "]", MediaType.APPLICATION_JSON));
    }

    private static String setting(String key, String value, boolean active) {
        return "{\"regulationKey\":\"%s\",\"name\":\"n\",\"value\":\"%s\",\"active\":%s,\"version\":1}".formatted(key, value, active);
    }
}
