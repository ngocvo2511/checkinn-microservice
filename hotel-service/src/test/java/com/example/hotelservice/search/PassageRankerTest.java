package com.example.hotelservice.search;

import com.example.hotelservice.search.PassageRanker.Candidate;
import com.example.hotelservice.search.PassageRanker.Ranked;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PassageRankerTest {
    private static final Candidate<String> PETS = new Candidate<>("pets", "Thú cưng: không nhận chó mèo.", 0.84);
    private static final Candidate<String> POOL = new Candidate<>("pool", "Hồ bơi mở cửa từ 6 giờ đến 21 giờ.", 0.84);

    @Test
    void theWordsOfTheQuestionDecideBetweenEquallySimilarPassages() {
        assertThat(rank("có cho mang thú cưng không", POOL, PETS)).extracting(Ranked::passage).containsExactly("pets", "pool");
    }

    @Test
    void aQuestionTypedWithoutAccentsMatchesAccentedText() {
        assertThat(rank("thu cung", POOL, PETS).get(0)).satisfies(r -> {
            assertThat(r.passage()).isEqualTo("pets");
            assertThat(r.score()).isEqualTo(0.65);
        });
        assertThat(rank("thứ cúng", POOL, PETS).get(0).score()).isEqualTo(0.35);
    }

    @Test
    void aPassageThatDeniesSomethingAnswersAQuestionAboutIt() {
        var noPool = new Candidate<>("no pool", "Khách sạn không có hồ bơi.", 0.84);
        var parking = new Candidate<>("parking", "Có bãi đỗ xe miễn phí.", 0.84);
        assertThat(rank("có hồ bơi không", parking, noPool).get(0).passage()).isEqualTo("no pool");
        assertThat(rank("co ho boi khong", parking, noPool).get(0).passage()).isEqualTo("no pool");
    }

    @Test
    void theScoreIsAbsoluteSoTheBestOfUnrelatedPassagesStaysLow() {
        var unrelated = List.of(new Candidate<>("a", "Bãi đỗ xe miễn phí.", 0.7), new Candidate<>("b", "Lễ tân 24 giờ.", 0.75));
        assertThat(PassageRanker.rank("spa", unrelated, 3)).allSatisfy(r -> assertThat(r.score()).isZero());
        assertThat(PassageRanker.rank("lễ tân", List.of(new Candidate<>("b", "Lễ tân", 1)), 3).get(0).score()).isEqualTo(1);
    }

    @Test
    void meaningAloneCanFindAPassageAndTheLimitHolds() {
        var similar = new Candidate<>("similar", "Không gian yên ả.", 0.92);
        assertThat(PassageRanker.rank("ít ồn", List.of(POOL, similar, PETS), 1)).extracting(Ranked::passage).containsExactly("similar");
        assertThat(PassageRanker.rank("ít ồn", List.<Candidate<String>>of(), 3)).isEmpty();
        assertThat(PassageRanker.rank("??", List.of(PETS), 3)).hasSize(1);
    }

    @SafeVarargs
    private static List<Ranked<String>> rank(String question, Candidate<String>... candidates) {
        return PassageRanker.rank(question, List.of(candidates), 4);
    }
}
