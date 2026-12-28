package com.example.hotelservice.search;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class NegatedWordsTest {
    @ParameterizedTest
    @CsvSource(nullValues = "-", value = {
            "không có hồ bơi, có hồ bơi",
            "khong co ho boi, co ho boi",
            "giá phòng chưa gồm bữa sáng, gồm bữa sáng",
            "cấm hút thuốc, hút thuốc",
            "thiếu hồ bơi, hồ bơi",
            "thích tiệc tùng hơn là người cần yên tĩnh, người cần yên tĩnh",
            "không có thang máy nên phải xách vali, có thang máy",
            "không còn phòng, còn phòng",
            "không hồ bơi nhưng có bồn tắm, hồ bơi",
            "có thang máy không, -",
            "không gian yên tĩnh, -",
            "không khí trong lành, -",
            "không chỉ yên tĩnh, -",
            "không thiếu chỗ ăn, -",
            "không thu phí đỗ xe, -",
            "không xa biển, -",
            "không quá xa biển, -",
            "không quá 5 phút ra biển, -",
            "chưa đầy 100 m ra biển, -",
            "khu vui chơi thiếu nhi, -",
    })
    void findsOnlyTheDeniedWords(String phrase, String expected) {
        var words = List.of(phrase.split(" "));
        var negated = NegatedWords.in(words);
        var denied = new ArrayList<String>();
        for (int i = 0; i < negated.length; i++) if (negated[i]) denied.add(words.get(i));
        assertThat(String.join(" ", denied)).isEqualTo(expected == null ? "" : expected);
    }
}
