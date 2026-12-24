package com.example.aiagent.nlu;

import com.example.aiagent.itinerary.Pace;
import com.example.aiagent.itinerary.Theme;
import dev.langchain4j.data.message.UserMessage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class ItineraryExtractionTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 23);

    private static ItineraryReading complete(String message, String answer) {
        return ItineraryExtraction.complete(ItineraryReader.read(message, TODAY), answer, message, TODAY);
    }

    @Test
    void sendsOnlyTheDateAndTheMaskedMessage() {
        var request = ItineraryExtraction.request("lịch trình Huế, gọi 0912345678 hoặc an@example.com", TODAY);
        String user = ((UserMessage) request.messages().getLast()).singleText();
        assertThat(user).contains("2026-12-23", "lịch trình Huế").doesNotContain("0912345678", "an@example.com");
        assertThat(request.messages()).hasSize(2);
        assertThat(request.toolSpecifications()).isNullOrEmpty();
    }

    @Test
    void fillsWhatTheRulesCouldNotRead() {
        var reading = complete("lịch trình Huế 2 ngày từ 10/1/2027, cứ từ từ mà tận hưởng, mê đền đài, nhớ có Hổ Quyền",
                "{\"pace\":{\"value\":\"RELAXED\",\"span\":\"cứ từ từ mà tận hưởng\"},\"interests\":[{\"theme\":\"HISTORICAL\",\"span\":\"mê đền đài\"}],\"include\":[{\"span\":\"Hổ Quyền\"}]}");
        assertThat(reading.pace()).isEqualTo(Pace.RELAXED);
        assertThat(reading.interests()).contains(Theme.HISTORICAL);
        assertThat(reading.include()).containsExactly("Hổ Quyền");
        assertThat(reading.complete()).isTrue();
    }

    @Test
    void keepsTheDestinationDatesAndLengthReadByTheRules() {
        var reading = complete("lịch trình Huế 2 ngày từ 10/1/2027, ghé Đà Nẵng 5 ngày sau",
                "{\"destination\":{\"span\":\"Đà Nẵng\"},\"dates\":{\"span\":\"5 ngày sau\"}}");
        assertThat(reading.destinations()).first().isEqualTo("Huế");
        assertThat(reading.start()).isEqualTo("2027-01-10");
    }

    @Test
    void dropsValuesWhoseWordsAreNotInTheMessage() {
        var reading = complete("lịch trình Huế từ 10/1/2027",
                "{\"days\":{\"value\":4,\"span\":\"4 ngày\"},\"pace\":{\"value\":\"PACKED\",\"span\":\"nhanh\"},\"meals\":{\"value\":false,\"span\":\"tự ăn\"},"
                        + "\"interests\":[{\"theme\":\"BEACH\",\"span\":\"biển\"}],\"include\":[{\"span\":\"Đại Nội\"},{\"span\":\"uế\"}],\"exclude\":[{\"span\":\"\"}]}");
        assertThat(reading.days()).isNull();
        assertThat(reading.pace()).isNull();
        assertThat(reading.meals()).isNull();
        assertThat(reading.interests()).isEmpty();
        assertThat(reading.include()).isEmpty();
        assertThat(reading.exclude()).isEmpty();
    }

    @Test
    void readsTheDayCountFromTheWordsAndNotFromTheModel() {
        String message = "lịch trình Huế từ 10/1/2027 tầm độ 3 ngày thôi";
        assertThat(complete(message, "{\"days\":{\"value\":5,\"span\":\"3 ngày\"}}").days()).isEqualTo(3);
        assertThat(complete("lịch trình Huế từ 10/1/2027", "{\"days\":{\"value\":10,\"span\":\"10/1/2027\"}}").days()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "null", "[]", "Huế", "{\"destination\":\"Huế\"}", "{\"plan\":{}}", "{\"days\":{\"value\":2.5,\"span\":\"x\"}}", "{\"pace\":{\"value\":\"FAST\",\"span\":\"x\"}}",
            "{\"interests\":[{\"theme\":\"SHOPPING\",\"span\":\"x\"}]}", "{\"meals\":{\"value\":\"no\",\"span\":\"x\"}}", "{\"days\":null,\"days\":null}", "{} {}", "```json\n{}\n```"})
    void refusesAnAnswerOfAnotherShape(String answer) {
        assertThatIllegalArgumentException().isThrownBy(() -> complete("lịch trình Huế", answer));
    }
}
