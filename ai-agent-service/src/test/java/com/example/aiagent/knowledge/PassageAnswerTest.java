package com.example.aiagent.knowledge;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PassageAnswerTest {
    private static final List<Passage> PASSAGES = List.of(
            new Passage("policy:1:0", Passage.Type.POLICY, null, "Nhận phòng từ 14:00. Phụ thu 1.500.000 đồng cho giường thứ ba, giảm 50%.", 0.8),
            new Passage("help:tra-phong", Passage.Type.HELP, "Trả phòng", "Bạn báo trước 24 giờ. Gọi 0901234567.", 0.6));

    @Test
    void anAnswerKeepsItsSentencesAndSources() {
        var answer = PassageAnswer.parse(answered("Khách nhận phòng từ 14:00.", "1", "Phụ thu là 1.500.000 đồng.", "1,2,1"), PASSAGES);
        assertThat(answer.text()).isEqualTo("Khách nhận phòng từ 14:00. Phụ thu là 1.500.000 đồng.");
        assertThat(answer.sentences()).extracting(PassageAnswer.Sentence::sources).containsExactly(List.of(1), List.of(1, 2));
    }

    @ParameterizedTest
    @CsvSource(delimiter = ';', value = {
            "Khách nhận phòng từ 15:00.; 1; NUMBER_NOT_IN_SOURCE",
            "Bạn báo trước 24 giờ.; 1; NUMBER_NOT_IN_SOURCE",
            "Bạn báo trước hai mươi bốn giờ.; 2; NUMBER_NOT_IN_SOURCE",
            "Phụ thu 1500 đồng.; 1; NUMBER_NOT_IN_SOURCE",
            "Có phụ thu.; 3; UNKNOWN_SOURCE",
            "Có phụ thu.; 0; UNKNOWN_SOURCE",
            "Có phụ thu.; ''; UNKNOWN_SOURCE",
            "Xem tại checkinn.vn nhé.; 1; LINK",
            "Xem tại https://a nhé.; 1; LINK",
            "Gọi 0901234567.; 2; CONTACT",
            "Viết cho a@b.vn.; 2; CONTACT",
            "Có **phụ thu**.; 1; MARKUP",
            "<b>Có</b> phụ thu.; 1; MARKUP"})
    void oneBadSentenceRefusesTheWholeAnswer(String text, String sources, String code) {
        assertThatThrownBy(() -> PassageAnswer.parse(answered("Có phụ thu.", "1", text, sources), PASSAGES))
                .isInstanceOf(PassageAnswer.Refused.class).hasMessage(code);
    }

    @ParameterizedTest
    @CsvSource({"Phụ thu 1500000 đồng.", "Giảm 50% cho giường thứ ba.", "'Khách nhận phòng lúc 14:00, có phụ thu.'"})
    void theSameNumberMayBeWrittenWithoutItsSeparators(String text) {
        assertThat(PassageAnswer.parse("{\"status\":\"ANSWERED\",\"sentences\":[{\"text\":\"" + text + "\",\"sources\":[1]}]}", PASSAGES).text()).isEqualTo(text);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "Vui l&#242;ng nhận phòng từ 14:00.| Vui lòng nhận phòng từ 14:00.",
            "Vui l&#xF2;ng nhận phòng từ 14:00.| Vui lòng nhận phòng từ 14:00.",
            "Vui l&#Xf2;ng nhận phòng từ 14:00.| Vui lòng nhận phòng từ 14:00.",
            "Vui l&ograve;ng nhận phòng từ 14:00.| Vui lòng nhận phòng từ 14:00.",
            "Vui lo&#768;ng nhận phòng từ 14:00.| Vui lòng nhận phòng từ 14:00.",
            "Nhận phòng từ &#49;4:00.| Nhận phòng từ 14:00.",
            "Bed &amp; Breakfast có phụ thu.| Bed & Breakfast có phụ thu.",
            "Bed & Breakfast có phụ thu.| Bed & Breakfast có phụ thu.",
            "Khách sạn R&B có phụ thu; giảm 50%.| Khách sạn R&B có phụ thu; giảm 50%."})
    void htmlCharactersAreDecodedBeforeTheSentenceIsShown(String text, String shown) {
        assertThat(PassageAnswer.parse(answered("Có phụ thu.", "1", text, "1"), PASSAGES).sentences().get(1).text()).isEqualTo(shown);
    }

    /** Every check reads the decoded sentence, and nothing is decoded twice. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "&lt;b&gt;Có&lt;/b&gt; phụ thu.| MARKUP",
            "&#60;b&#62;Có phụ thu.| MARKUP",
            "&#42;&#42;Có&#42;&#42; phụ thu.| MARKUP",
            "Có&shy; phụ thu.| MARKUP",
            "Có &amp;lt;b&amp;gt; phụ thu.| MARKUP",
            "Vui l&amp;ograve;ng báo trước.| MARKUP",
            "Vui l&amp;#xF2;ng báo trước.| MARKUP",
            "Vui l&#x26;ograve;ng báo trước.| MARKUP",
            "Có &Abreve;n sáng.| MARKUP",
            "Có &#xFFFFFFF; phụ thu.| MARKUP",
            "Có phụ thu &#x1F600;.| MARKUP",
            "Có phụ thu &#65601;.| MARKUP",
            "Có phụ thu &#xD83D;.| MARKUP",
            "Xem &#104;ttp nhé.| LINK",
            "Xem checkinn&#46;vn nhé.| LINK",
            "Viết cho a&#64; nhé.| LINK",
            "Viết cho a&#64;b.vn.| CONTACT",
            "Gọi 09&#48;1234567.| CONTACT",
            "Nhận phòng từ 1&#53;:00.| NUMBER_NOT_IN_SOURCE",
            "Giảm b&#7843;y phần.| NUMBER_NOT_IN_SOURCE",
            "Kh&ocirc;ng có phụ thu.| DENIAL_NOT_IN_SOURCE",
            "&#32;| LENGTH"})
    void aCharacterWrittenAsHtmlPassesNoCheck(String text, String code) {
        assertThatThrownBy(() -> PassageAnswer.parse(answered("Có phụ thu.", "1", text, "1"), PASSAGES))
                .isInstanceOf(PassageAnswer.Refused.class).hasMessage(code);
    }

    @Test
    void theLengthIsThatOfTheDecodedSentence() {
        assertThat(PassageAnswer.parse(answered("&ograve;".repeat(200), "1", "Có.", "1"), PASSAGES).sentences().get(0).text()).isEqualTo("ò".repeat(200));
        assertThatThrownBy(() -> PassageAnswer.parse(answered("&ograve;".repeat(200) + "a".repeat(121), "1", "Có.", "1"), PASSAGES)).hasMessage("LENGTH");
    }

    /** The passages list two dishes, refuse pets and forbid smoking. A denial in other words than those of the passage is refused too. */
    @ParameterizedTest
    @CsvSource(delimiter = ';', value = {
            "Bữa sáng có bánh mì trứng và cà phê, không có phở.; 1; false",
            "Bữa sáng chưa có phở.; 1; false",
            "Khách sạn chẳng có phở đâu.; 1; false",
            "Khách sạn không có phở.; 2; false",
            "Khách sạn không nhận thú cưng.; 2; true",
            "Khách không được mang thú cưng vào phòng.; 2; false",
            "Khách sạn không cho hút thuốc.; 3; false",
            "Khách không được hút thuốc trong phòng.; 3; true",
            "Bữa sáng có bánh mì trứng, nhưng không có thông tin về phở.; 1; true",
            "Mình chưa thấy thông tin về phở.; 1; true",
            "Mình không tìm thấy thông tin về phở.; 1; true",
            "Không có thông tin về phở, và không có tivi.; 1; false",
            "Không có tivi, và không có thông tin về phở.; 1; false",
            "Bữa sáng có bánh mì trứng.; 1; true"})
    void aDenialNeedsAPassageThatDeniesTheSame(String text, String source, boolean accepted) {
        var passages = List.of(new Passage("policy:1:0", Passage.Type.POLICY, null, "Bữa sáng có bánh mì trứng và cà phê.", 0.8),
                new Passage("policy:2:0", Passage.Type.POLICY, null, "Khách sạn không nhận thú cưng của khách.", 0.7),
                new Passage("policy:3:0", Passage.Type.POLICY, null, "Cấm hút thuốc trong phòng.", 0.6));
        String raw = "{\"status\":\"ANSWERED\",\"sentences\":[{\"text\":\"Khách sạn có bữa sáng.\",\"sources\":[1]},{\"text\":\"" + text + "\",\"sources\":[" + source + "]}]}";
        if (accepted) assertThat(PassageAnswer.parse(raw, passages).sentences()).hasSize(2);
        else assertThatThrownBy(() -> PassageAnswer.parse(raw, passages)).hasMessage(PassageAnswer.UNSUPPORTED_DENIAL);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "null", "[]", "{\"status\":\"ANSWERED\"}", "{\"status\":\"MAYBE\",\"sentences\":[]}",
            "{\"status\":\"NOT_FOUND\",\"sentences\":[],\"note\":\"x\"}", "{\"status\":\"NOT_FOUND\",\"sentences\":[]} x",
            "{\"status\":\"ANSWERED\",\"sentences\":[{\"text\":\"Có.\",\"sources\":[\"1\"]}]}", "{\"status\":\"ANSWERED\",\"sentences\":[]}"})
    void anythingButTheAgreedShapeIsRefused(String raw) {
        assertThatThrownBy(() -> PassageAnswer.parse(raw, PASSAGES)).isInstanceOf(PassageAnswer.Refused.class);
    }

    @Test
    void aLongOrFourthSentenceIsRefused() {
        assertThatThrownBy(() -> PassageAnswer.parse(answered("a".repeat(400), "1", "Có.", "1"), PASSAGES)).hasMessage("LENGTH");
        String one = "{\"text\":\"Có.\",\"sources\":[1]}";
        assertThatThrownBy(() -> PassageAnswer.parse("{\"status\":\"ANSWERED\",\"sentences\":[" + String.join(",", one, one, one, one) + "]}", PASSAGES))
                .hasMessage("SENTENCE_COUNT");
    }

    @Test
    void onlyTheMaskedQuestionAndThePassagesAreSent() {
        String sent = PassageAnswer.request("Số của tôi là 0912345678, mấy giờ nhận phòng?", PASSAGES).messages().toString();
        assertThat(sent).contains("mấy giờ nhận phòng", "14:00", "Trả phòng").doesNotContain("0912345678").doesNotContain("0901234567").doesNotContain("policy:1:0");
    }

    private static String answered(String first, String firstSources, String second, String secondSources) {
        return "{\"status\":\"ANSWERED\",\"sentences\":[{\"text\":\"" + first + "\",\"sources\":[" + firstSources + "]},{\"text\":\""
                + second + "\",\"sources\":[" + secondSources + "]}]}";
    }
}
