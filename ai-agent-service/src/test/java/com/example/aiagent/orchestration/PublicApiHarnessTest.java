package com.example.aiagent.orchestration;

import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

/** The port-leak check must not match a port's digits inside a longer number such as a nanosecond timestamp. */
class PublicApiHarnessTest {

    @Test
    void portInsideTimestampDigitsIsNotALeak() {
        assertThat(PublicApiHarness.mentionsPort("{\"timestamp\":\"2026-12-12T10:11:25.637997600Z\"}", 6379)).isFalse();
        assertThat(PublicApiHarness.mentionsPort("{\"id\":\"163790\"}", 6379)).isFalse();
    }

    @Test
    void portStandingAloneIsALeak() {
        assertThat(PublicApiHarness.mentionsPort("connect redis:6379 refused", 6379)).isTrue();
        assertThat(PublicApiHarness.mentionsPort("{\"port\":6379}", 6379)).isTrue();
        assertThat(PublicApiHarness.mentionsPort("6379", 6379)).isTrue();
        assertThat(PublicApiHarness.mentionsPort(null, 6379)).isFalse();
    }
}
