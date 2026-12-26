package com.example.aiagent.orchestration;

import com.example.aiagent.nlu.CatalogCities;
import com.example.aiagent.nlu.VietnameseContextResolver;
import com.fasterxml.jackson.databind.node.TextNode;
import java.time.*;
import java.util.*;
import java.util.concurrent.Executor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import static org.assertj.core.api.Assertions.*;

class CatalogCitiesTest {
    static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-26T03:00:00Z"), ZoneOffset.UTC);
    static final CatalogCities CITIES = new CatalogCities(List.of("Hà Nội", "TP. Hồ Chí Minh", "Đà Nẵng", "Hải Phòng", "Hội An", "Bến Tre", "Cần Thơ",
            "Hà Tiên", "Sa Pa", "Pleiku", "Kon Tum", "Ninh Bình"));
    static ConversationState state(Map<String, SearchCriteriaState.Slot> criteria) {
        return new ConversationState("c".repeat(22), 1, 0, List.of(), SearchCriteriaState.empty().update(criteria, CLOCK), List.of(), CLOCK.instant(), CLOCK.instant().plusSeconds(60));
    }
    static Optional<VietnameseContextResolver.Resolution> read(String message) { return CITIES.resolve(new VietnameseContextResolver(), message, state(Map.of()), CLOCK); }

    @ParameterizedTest @CsvSource(delimiter = '|', value = {
            "tìm khách sạn ở Hội An|Hội An", "Tìm khách sạn Hội An|Hội An", "tìm khách sạn ở hội an nhé|Hội An", "khách sạn tại Sa Pa|Sa Pa",
            "tìm khách sạn ở Hải Phòng|Hải Phòng", "khám phá khách sạn ở Pleiku|Pleiku", "tìm  khách sạn ở  Cần  Thơ.|Cần Thơ", "Đổi sang Ninh Bình|Ninh Bình"})
    void aCatalogCityTypedWithItsAccentsIsRead(String message, String city) {
        var read = read(message);
        assertThat(read).as(message).isPresent();
        assertThat(read.get().patch()).containsOnlyKeys("cityName");
        assertThat(read.get().patch().get("cityName").value().asText()).isEqualTo(city);
    }
    @Test void otherCriteriaOfTheSentenceAreKept() {
        var patch = read("tìm khách sạn ở Hải Phòng 4 sao tối đa 1 triệu mỗi đêm, 2 người lớn, hai phòng").orElseThrow().patch();
        assertThat(patch).containsOnlyKeys("cityName", "starRatings", "maxPrice", "adults", "rooms");
        assertThat(patch.get("cityName").value().asText()).isEqualTo("Hải Phòng");
        assertThat(patch.get("rooms").value().intValue()).isEqualTo(2);
        assertThat(patch.get("maxPrice").value().decimalValue()).isEqualByComparingTo("1000000");
    }
    @ParameterizedTest @ValueSource(strings = {
            "mình cần hai phòng", "tìm khách sạn ở hai phòng", "cho mình hỏi ăn sáng có không", "tìm khách sạn ở hoi an", "phòng ở bên trẻ em", "có hạ tiền không",
            "tìm khách sạn ở Hội An hoặc Sa Pa", "tìm khách sạn ở Hội An thay vì Đà Nẵng", "đi từ Hà Nội xuống ở Ninh Bình", "khách sạn Hội An Garden",
            "tìm khách sạn ở Hội An yên tĩnh", "khách sạn \"Hội An\"", "Hội An có gì chơi", "tìm khách sạn ở Đà Nẵng", "so sánh khách sạn Hội An với khách sạn kia"})
    void anythingElseIsLeftToTheUsualPath(String message) { assertThat(read(message)).as(message).isEmpty(); }

    @ParameterizedTest @CsvSource(delimiter = '|', value = {"hoi an|Hội An", "Hoi An|Hội An", "HỘI AN|Hội An", " hai  phong |Hải Phòng", "pleiku|Pleiku",
            "Hội Ân|", "Hà Tiền|", "hoian|", "Đảo Mây|", "Đà Nẵng|"})
    void aPlaceFromTheModelMayLackAccentsButNotCarryOthers(String place, String city) { assertThat(CITIES.named(place)).isEqualTo(city); }
    @Test void aSpellingTwoCitiesShareIsNotGuessed() {
        var cities = new CatalogCities(List.of("Hà Tiên", "Hạ Tiến"));
        assertThat(cities.named("ha tien")).isNull();
        assertThat(cities.named("Hạ Tiến")).isEqualTo("Hạ Tiến");
    }
    @Test void reviewedAndUnusableNamesAreNotTakenFromTheCatalog() {
        assertThat(CITIES.size()).isEqualTo(9);
        assertThat(new CatalogCities(Arrays.asList(null, "", "  ", "Phường 1", "a".repeat(200), "Hội An", "hội an")).size()).isEqualTo(1);
        assertThat(CatalogCities.NONE.resolve(new VietnameseContextResolver(), "tìm khách sạn ở Hội An", state(Map.of()), CLOCK)).isEmpty();
    }
    @Test void aNamedHotelIsNotMovedToAnotherCity() {
        var hotel = new SearchCriteriaState.Slot(TextNode.valueOf("Pilgrimage"), SearchCriteriaState.Origin.USER_PROVIDED);
        assertThat(CITIES.resolve(new VietnameseContextResolver(), "tìm khách sạn ở Hội An", state(Map.of("hotelName", hotel)), CLOCK)).isEmpty();
    }

    @Test void theCacheNeverMakesATurnWaitAndKeepsTheLastGoodNames() {
        var now = new Instant[] {CLOCK.instant()};
        var clock = new Clock() {
            @Override public ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(ZoneId zone) { return this; }
            @Override public Instant instant() { return now[0]; }
        };
        var pending = new ArrayDeque<Runnable>(); Executor later = pending::add;
        var answers = new ArrayDeque<List<String>>(); var calls = new int[1];
        var cache = new CityNameCache(() -> { calls[0]++; var next = answers.poll(); if (next == null) throw new IllegalStateException("down"); return next; }, clock, later);

        assertThat(cache.get().size()).isZero(); cache.get();
        assertThat(pending).as("one refresh at a time").hasSize(1);
        pending.remove().run();
        assertThat(cache.get().size()).isZero(); assertThat(pending).as("a failure is not retried at once").isEmpty();

        now[0] = now[0].plus(CityNameCache.RETRY); answers.add(List.of("Hội An", "Sa Pa"));
        assertThat(cache.get().size()).isZero(); pending.remove().run();
        assertThat(cache.get().size()).isEqualTo(2);
        now[0] = now[0].plus(CityNameCache.MAX_AGE.minusSeconds(1)); cache.get();
        assertThat(pending).isEmpty();

        now[0] = now[0].plusSeconds(1); answers.add(List.of());
        assertThat(cache.get().size()).as("the old names serve this turn").isEqualTo(2); pending.remove().run();
        assertThat(cache.get().size()).as("an empty catalog does not replace them").isEqualTo(2);
        now[0] = now[0].plus(CityNameCache.RETRY); answers.add(List.of("Hội An", "Sa Pa", "Pleiku")); cache.get(); pending.remove().run();
        assertThat(cache.get().size()).isEqualTo(3); assertThat(calls[0]).isEqualTo(4);
    }
}
