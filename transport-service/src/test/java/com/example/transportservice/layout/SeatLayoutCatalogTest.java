package com.example.transportservice.layout;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SeatLayoutCatalogTest {

    @Test
    void shipsTheFixedLayouts() throws Exception {
        var catalog = new SeatLayoutCatalog(new ObjectMapper());
        assertThat(catalog.require("SLEEPER_34_V1").capacity()).isEqualTo(34);
        assertThat(catalog.require("COACH_45_V1").capacity()).isEqualTo(45);
        assertThat(catalog.require("SLEEPER_34_V1").hasSeat("B17")).isTrue();
        assertThat(catalog.require("SLEEPER_34_V1").hasSeat("C01")).isFalse();
        assertThat(catalog.find("CUSTOM")).isEmpty();
    }
}
