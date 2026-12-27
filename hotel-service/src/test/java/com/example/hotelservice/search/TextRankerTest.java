package com.example.hotelservice.search;

import com.example.hotelservice.search.TextRanker.Rating;
import com.example.hotelservice.search.TextRanker.Scored;
import com.example.hotelservice.search.TextRanker.Wish;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

class TextRankerTest {
    private final UUID a = new UUID(0, 1);
    private final UUID b = new UUID(0, 2);
    private final UUID c = new UUID(0, 3);

    @Test
    void splitsAQueryIntoWishes() {
        assertThat(TextRanker.wishes("yên tĩnh, gần biển và có ban công; bàn làm việc")).containsExactly("yên tĩnh", "gần biển", "có ban công", "bàn làm việc");
        assertThat(TextRanker.wishes("vàng")).containsExactly("vàng");
        assertThat(TextRanker.wishes(",,")).containsExactly(",,");
        assertThat(TextRanker.wishes("aa,bb,cc,dd,ee,ff,gg,aa")).hasSize(TextRanker.MAX_WISHES);
    }

    @Test
    void fusionUsesRanksAndPrefersHotelsFoundByBoth() {
        var fused = TextRanker.fuse(List.of(scored(a, 900), scored(b, 1)), List.of(scored(c, 0.9), scored(b, 0.8)));
        assertThat(ids(fused)).containsExactly(b, a, c);
        assertThat(fused.get(0).score()).isEqualTo(2.0 / 62);
    }

    @Test
    void meetingEveryWishBeatsMeetingOneVeryWell() {
        var fused = List.of(scored(b, 0.033), scored(a, 0.032), scored(c, 0.031));
        var wishes = List.of(similar(0.86, 0.90, 0.80), similar(0.86, 0.80, 0.80), similar(0.86, 0.80, 0.80));
        assertThat(ids(TextRanker.rerank(fused, wishes, Map.of())).get(0)).isEqualTo(a);
    }

    @Test
    void keywordEvidenceOfAWishOutweighsATinyDifferenceInMeaning() {
        var fused = List.of(scored(b, 0.03), scored(a, 0.03));
        var wish = new Wish(Map.of(a, scored(a, 0.850), b, scored(b, 0.856)), Map.of(a, scored(a, 4)), Map.of());
        assertThat(ids(TextRanker.rerank(fused, List.of(wish), Map.of()))).containsExactly(a, b);
    }

    @Test
    void aHotelThatDeniesTheWishFallsBehindOneThatDoesNotMentionIt() {
        var fused = List.of(scored(b, 0.033), scored(a, 0.032), scored(c, 0.031));
        var meaning = Map.of(a, scored(a, 0.90), b, scored(b, 0.89), c, scored(c, 0.80));
        var wish = new Wish(meaning, Map.of(b, scored(b, 4)), Map.of(a, 1.0));
        assertThat(ids(TextRanker.rerank(fused, List.of(wish), Map.of()))).containsExactly(b, c, a);
    }

    @Test
    void aFewPerfectReviewsDoNotBeatManyGoodOnes() {
        var tie = List.of(scored(a, 0.03), scored(b, 0.03), scored(c, 0.03));
        var ratings = Map.of(a, new Rating(1, 10), b, new Rating(80, 9.2), c, new Rating(50, 6));
        assertThat(ids(TextRanker.rerank(tie, List.of(), ratings))).containsExactly(b, a, c);
    }

    @Test
    void tiesBreakByIdAndTheResultIsRepeatable() {
        var tie = List.of(scored(c, 1), scored(a, 1), scored(b, 1));
        assertThat(ids(TextRanker.ordered(tie))).containsExactly(a, b, c);
        var first = TextRanker.rerank(TextRanker.fuse(tie, tie), List.of(similar(1, 1, 1)), Map.of());
        assertThat(TextRanker.rerank(TextRanker.fuse(tie, tie), List.of(similar(1, 1, 1)), Map.of())).isEqualTo(first);
    }

    @Test
    void hotelsAfterTheRerankedOnesKeepTheirOrderAndNeverScoreHigher() {
        var fused = IntStream.range(0, 40).mapToObj(i -> scored(new UUID(1, i), 1.0 / (61 + i))).toList();
        var result = TextRanker.rerank(fused, List.of(), Map.of());
        assertThat(result).hasSize(40);
        assertThat(ids(result).subList(30, 40)).isEqualTo(ids(fused).subList(30, 40));
        assertThat(result).isSortedAccordingTo((x, y) -> Double.compare(y.score(), x.score()));
    }

    @Test
    void aHotelWithoutVectorsCanStillBeRanked() {
        var fused = List.of(scored(a, 0.03), scored(b, 0.02));
        var result = TextRanker.rerank(fused, List.of(new Wish(Map.of(b, scored(b, 0.9)), Map.of(b, scored(b, 2)), Map.of())), Map.of());
        assertThat(ids(result)).containsExactly(b, a);
        assertThat(TextRanker.rerank(List.of(), List.of(), Map.of())).isEmpty();
    }

    private Wish similar(double forA, double forB, double forC) {
        return new Wish(Map.of(a, scored(a, forA), b, scored(b, forB), c, scored(c, forC)), Map.of(), Map.of());
    }

    private static Scored scored(UUID id, double score) {
        return new Scored(id, score, Set.of(SourceType.HOTEL));
    }

    private static List<UUID> ids(List<Scored> hotels) {
        return hotels.stream().map(Scored::hotelId).toList();
    }
}
