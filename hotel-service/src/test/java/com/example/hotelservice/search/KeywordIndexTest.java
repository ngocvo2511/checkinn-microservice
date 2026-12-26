package com.example.hotelservice.search;

import com.example.hotelservice.search.KeywordIndex.Text;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class KeywordIndexTest {
    private final UUID a = new UUID(0, 1);
    private final UUID b = new UUID(0, 2);
    private final UUID c = new UUID(0, 3);

    @Test
    void aRareWordCountsMoreThanCommonOnes() {
        var index = index("Khách sạn đẹp có phòng rộng, phòng sạch", "Khách sạn có phòng và bồn tắm", "Khách sạn có phòng phòng phòng");
        var hits = index.search("khách sạn có phòng bồn tắm", Set.of(a, b, c));
        assertThat(hits.get(b).score()).isGreaterThan(hits.get(a).score()).isGreaterThan(hits.get(c).score());
    }

    @Test
    void twoSyllableWordsAreMatchedAsAUnit() {
        var index = index("Có ban công nhìn ra vườn", "Công ty du lịch, ban ngày mở cửa", "Hồ bơi");
        var hits = index.search("ban công", Set.of(a, b, c));
        assertThat(hits.get(a).score()).isGreaterThan(2 * hits.get(b).score());
        assertThat(hits).doesNotContainKey(c);
    }

    @Test
    void pairsDoNotCrossPunctuation() {
        assertThat(KeywordIndex.terms("Gần biển, có BAN CÔNG")).containsExactly("gần", "biển", "gần biển", "có", "ban", "có ban", "công", "ban công");
    }

    @Test
    void aQueryWithoutAccentsMatchesAccentedText() {
        var index = index("Ban công nhìn ra biển", "Trung tâm thành phố", "Đồi thông");
        assertThat(index.search("ban cong nhin ra bien", Set.of(a, b, c))).containsOnlyKeys(a);
        assertThat(index.search("doi thong", Set.of(a, b, c))).containsOnlyKeys(c);
    }

    @Test
    void anAccentedQueryDoesNotMatchOtherAccents() {
        assertThat(index("Bên bờ biển", "Biến tấu", "Hồ").search("biển", Set.of(a, b, c))).containsOnlyKeys(a);
    }

    @Test
    void combiningAccentsAreTheSameLetters() {
        String decomposed = java.text.Normalizer.normalize("biển", java.text.Normalizer.Form.NFD);
        assertThat(index("Gần biển", "x", "y").search(decomposed, Set.of(a, b, c))).containsOnlyKeys(a);
    }

    @Test
    void onlyRequestedHotelsAreReturnedButRarityUsesTheWholeCatalogue() {
        var index = index("biển", "biển", "núi");
        assertThat(index.search("biển", Set.of(b))).containsOnlyKeys(b);
        assertThat(index.search("biển", Set.of(b)).get(b).score()).isEqualTo(index.search("biển", Set.of(a, b, c)).get(b).score());
    }

    @Test
    void namesTheSourcesThatExplainTheMatch() {
        var index = new KeywordIndex(1, List.of(new Text(a, SourceType.HOTEL, "Khách sạn có phòng"),
                new Text(a, SourceType.ROOM, "Phòng có bồn tắm"), new Text(b, SourceType.HOTEL, "Khách sạn có phòng"),
                new Text(c, SourceType.HOTEL, "Khách sạn có phòng")));
        assertThat(index.search("khách sạn có bồn tắm", Set.of(a)).get(a).sources()).containsExactly(SourceType.ROOM);
    }

    @Test
    void emptyIndexAndSymbolsOnlyHaveNoHits() {
        assertThat(new KeywordIndex(0, List.of()).search("biển", Set.of(a))).isEmpty();
        assertThat(index("x", "y", "z").search("!!! ???", Set.of(a))).isEmpty();
    }

    private KeywordIndex index(String... texts) {
        var ids = List.of(a, b, c);
        var list = new ArrayList<Text>();
        for (int i = 0; i < texts.length; i++) list.add(new Text(ids.get(i), SourceType.HOTEL, texts[i]));
        return new KeywordIndex(1, list);
    }
}
