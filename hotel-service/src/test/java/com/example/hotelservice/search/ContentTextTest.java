package com.example.hotelservice.search;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class ContentTextTest {
    @ParameterizedTest
    @ValueSource(strings = {"0901234567", "090 123 4567", "0901.234.567", "+84 901 234 567", "84901234567", "(024) 3825 1234"})
    void masksPhoneNumbers(String phone) {
        assertThat(ContentText.clean("Gọi " + phone + " nhé")).isEqualTo("Gọi [số điện thoại] nhé");
    }

    @Test
    void masksEmailAddresses() {
        assertThat(ContentText.clean("Viết cho an.nguyen+ks@mail.example.com.vn, cảm ơn")).isEqualTo("Viết cho [email], cảm ơn");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Giá 1.500.000đ một đêm", "Từ 1500000000 đồng", "Nhận phòng 14:00, trả phòng 12:00", "Cách biển 300 m, phòng 22 m²", "Xây năm 2008, sửa năm 2024"})
    void keepsOrdinaryNumbers(String text) {
        assertThat(ContentText.clean(text)).isEqualTo(text);
    }

    @Test
    void splitsLongTextBetweenSentencesWithoutLosingWords() {
        String sentence = "Khách sạn yên tĩnh có ban công nhìn ra biển rộng. ";
        var parts = ContentText.split(sentence.repeat(50));
        assertThat(parts).hasSizeGreaterThan(1).allSatisfy(p -> {
            assertThat(p.split(" ").length).isLessThanOrEqualTo(ContentText.MAX_WORDS);
            assertThat(p).startsWith("Khách").endsWith(".");
        });
        assertThat(String.join(" ", parts)).isEqualTo(sentence.repeat(50).strip());
    }

    @Test
    void cutsASentenceThatIsLongerThanTheLimit() {
        var parts = ContentText.split("từ ".repeat(450));
        assertThat(parts).hasSize(3);
        assertThat(parts.get(2).split(" ")).hasSize(50);
    }

    @Test
    void blankTextHasNoParts() {
        assertThat(ContentText.split(ContentText.clean(null))).isEmpty();
        assertThat(ContentText.split(" \n ")).isEmpty();
    }
}
