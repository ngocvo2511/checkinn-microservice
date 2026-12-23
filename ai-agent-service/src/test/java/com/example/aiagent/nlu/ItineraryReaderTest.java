package com.example.aiagent.nlu;

import com.example.aiagent.itinerary.Pace;
import com.example.aiagent.itinerary.Theme;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class ItineraryReaderTest {

    /** A Wednesday. */
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 23);

    private static ItineraryReading read(String message) {
        return ItineraryReader.read(message, TODAY);
    }

    @Test
    void readsACompleteRequest() {
        var reading = read("Lên lịch trình 3 ngày ở Đà Lạt từ 10/1/2027, thích thiên nhiên, đi thong thả");

        assertThat(reading.destinations()).containsExactly("Đà Lạt");
        assertThat(reading.start()).isEqualTo("2027-01-10");
        assertThat(reading.end()).isNull();
        assertThat(reading.days()).isEqualTo(3);
        assertThat(reading.interests()).containsExactly(Theme.NATURE);
        assertThat(reading.pace()).isEqualTo(Pace.RELAXED);
        assertThat(reading.complete()).isTrue();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', nullValues = "-", value = {
            "lịch trình Huế từ 10/1/2027 đến 12/1/2027 | 2027-01-10 | 2027-01-12 | -",
            "lịch trình Huế 10-12/1/2027 | 2027-01-10 | 2027-01-12 | -",
            "lịch trình Huế từ 10 đến 12/1/2027 | 2027-01-10 | 2027-01-12 | -",
            "lịch trình Huế từ ngày 10 đến ngày 12 tháng 1 năm 2027 | 2027-01-10 | 2027-01-12 | -",
            "lịch trình Huế ngày 10 tháng 1 năm 2027, 2 ngày | 2027-01-10 | - | 2",
            "lich trinh hue 10/1/27 3n2d | 2027-01-10 | - | 3",
            "lịch trình Huế 28/12 đến 2/1/2027 | 2026-12-28 | 2027-01-02 | -",
            "lịch trình Huế 5/1 trong 2 ngày | 2027-01-05 | - | 2",
            "lịch trình 3 ngày 2 đêm ở Huế từ ngày mai | 2026-12-24 | - | 3",
            "lịch trình ba ngày ở Huế bắt đầu từ hôm nay | 2026-12-23 | - | 3",
            "lịch trình 2 ngày ở Huế, 5 ngày nữa đi | 2026-12-28 | - | 2",
            "lịch trình Huế cuối tuần này | 2026-12-26 | 2026-12-27 | -",
            "lịch trình 3 ngày Huế cuối tuần sau | 2027-01-02 | - | 3",
            "lịch trình 2 ngày Huế từ thứ sáu tuần sau | 2027-01-01 | - | 2",
            "lên lịch trình 3 ngày tới Đà Lạt | - | - | 3",
            "lịch trình một tuần ở Huế từ 10/1/2027 | 2027-01-10 | - | 7",
            "lịch trình Huế 2 ngày từ 10/1/2027 | 2027-01-10 | - | 2",
            "lịch trình Huế hai ngày từ ngày 10/1/2027 | 2027-01-10 | - | 2",
            "lịch trình Huế từ thứ ba ngày 12/1/2027 | 2027-01-12 | - | -",
    })
    void readsDatesAndLength(String message, LocalDate start, LocalDate end, Integer days) {
        var reading = read(message);
        assertThat(reading.start()).isEqualTo(start);
        assertThat(reading.end()).isEqualTo(end);
        assertThat(reading.days()).isEqualTo(days);
        assertThat(reading.unreadDate()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"lịch trình 3 ngày ở Huế tháng sau", "lịch trình Huế dịp Tết", "lịch trình Huế 31/2/2027", "lịch trình Huế đầu tháng 3", "lịch trình Huế ngày 15"})
    void leavesAVagueOrImpossibleDateUnread(String message) {
        assertThat(read(message).start()).isNull();
        assertThat(read(message).unreadDate()).isTrue();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "lịch trình ở Đà Lạt | Đà Lạt", "lich trinh da lat | Đà Lạt", "lịch trình Sài Gòn 2 ngày | TP. Hồ Chí Minh", "lên plan đi tphcm | TP. Hồ Chí Minh",
            "lịch trình từ Hà Nội đi Đà Nẵng | Đà Nẵng", "lịch trình du lịch Sapa | Sa Pa", "lịch trình 2 ngày ở Bảo Lộc | Bảo Lộc",
            "lịch trình Huế ghé Đại Nội Huế | Huế"})
    void readsTheDestination(String message, String destination) {
        assertThat(read(message).destinations()).containsExactly(destination);
    }

    @Test
    void keepsSeveralDestinationsApartAndInventsNone() {
        assertThat(read("lịch trình Đà Nẵng và Hội An 3 ngày").destinations()).containsExactlyInAnyOrder("Đà Nẵng", "Hội An");
        assertThat(read("lên lịch trình 3 ngày cho mình").destinations()).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', nullValues = "-", value = {
            "đi thong thả thôi | RELAXED", "đi chậm rãi hơn | RELAXED", "không vội | RELAXED", "đừng đi dày đặc quá | RELAXED", "lịch dày đặc | PACKED", "đi nhiều điểm | PACKED",
            "vừa phải thôi | BALANCED", "lịch trình Huế | -"})
    void readsThePace(String message, Pace pace) {
        assertThat(read(message).pace()).isEqualTo(pace);
    }

    @Test
    void tellsKindsOfPlacesFromOtherWordsWithTheSameLetters() {
        assertThat(read("thích biển và chợ đêm").interests()).containsExactlyInAnyOrder(Theme.BEACH, Theme.MARKET);
        assertThat(read("lịch trình cho mình đến Huế").interests()).isEmpty();
        assertThat(read("lịch trình Huế thích chùa và bảo tàng").interests()).containsExactlyInAnyOrder(Theme.RELIGIOUS, Theme.MUSEUM);
        assertThat(read("thich bao tang").interests()).containsExactly(Theme.MUSEUM);
        var disliked = read("không thích bảo tàng, thích biển");
        assertThat(disliked.interests()).containsExactly(Theme.BEACH);
        assertThat(disliked.dislikes()).containsExactly(Theme.MUSEUM);
    }

    @Test
    void readsPlacesToIncludeAndExclude() {
        var reading = read("Lịch trình 2 ngày ở Đà Lạt từ 10/1/2027, nhất định phải ghé Ga Đà Lạt và chùa Linh Phước, không đi Thung lũng Tình yêu");
        assertThat(reading.include()).containsExactly("Ga Đà Lạt", "chùa Linh Phước");
        assertThat(reading.exclude()).containsExactly("Thung lũng Tình yêu");
        assertThat(reading.destinations()).containsExactly("Đà Lạt");
        assertThat(reading.interests()).isEmpty();
        assertThat(read("bỏ chùa Linh Phước").exclude()).containsExactly("chùa Linh Phước");
        assertThat(read("bo chua linh phuoc di").exclude()).containsExactly("chua linh phuoc");
        assertThat(read("thêm Hồ Xuân Hương nhé").include()).containsExactly("Hồ Xuân Hương");
        assertThat(read("thêm bảo tàng").interests()).isEqualTo(Set.of(Theme.MUSEUM));
        assertThat(read("bỏ bảo tàng").dislikes()).isEqualTo(Set.of(Theme.MUSEUM));
    }

    @Test
    void readsChangesInLengthAndMeals() {
        assertThat(read("thêm 1 ngày").dayChange()).isEqualTo(1);
        assertThat(read("bớt một ngày đi").dayChange()).isEqualTo(-1);
        assertThat(read("đổi thành 4 ngày").days()).isEqualTo(4);
        assertThat(read("đổi thành 4 ngày").dayChange()).isNull();
        assertThat(read("không cần xếp bữa ăn").meals()).isFalse();
        assertThat(read("mình tự lo ăn uống").meals()).isFalse();
        assertThat(read("thêm bữa ăn").meals()).isTrue();
        assertThat(read("lịch trình Huế").meals()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"đổi thành 4 ngày", "đi thong thả hơn", "thêm 1 ngày", "bỏ chùa Linh Phước", "thích biển hơn", "thêm Hồ Xuân Hương nhé", "không cần bữa ăn"})
    void understandsEveryWordOfTheUsualAdjustments(String message) {
        var reading = read(message);
        assertThat(reading.complete()).isTrue();
        assertThat(reading.adjusts()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"khách sạn 4 sao gần biển", "2 người lớn 1 phòng", "phòng này còn trống không", "giá dưới 1 triệu"})
    void doesNotClaimToUnderstandHotelRequests(String message) {
        assertThat(read(message).complete()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Lên lịch trình 3 ngày ở Đà Lạt", "lap ke hoach du lich hue", "lên plan đi Đà Nẵng 2 ngày", "Lên lịch trình từ khách sạn mình đã chọn", "gợi ý lịch tham quan Hội An"})
    void routesItineraryRequests(String message) {
        assertThat(ItineraryRouting.requested(message)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"khách sạn ở Đà Lạt cuối tuần này cho 2 người", "Tìm khách sạn cho lịch trình 3 ngày ở Huế", "lập kế hoạch kinh doanh", "xem phòng", "Đà Nẵng"})
    void leavesOtherMessagesAlone(String message) {
        assertThat(ItineraryRouting.requested(message)).isFalse();
    }

    @Test
    void recognisesSavingAndHotelWords() {
        for (String save : List.of("lưu lịch trình này", "Lưu lại giúp mình", "chốt lịch trình")) assertThat(ItineraryRouting.save(save)).as(save).isTrue();
        assertThat(ItineraryRouting.save("lên lịch trình đi")).isFalse();
        for (String hotel : List.of("bỏ giới hạn giá", "bỏ địa điểm", "thêm hồ bơi", "thêm 1 trẻ em")) assertThat(ItineraryRouting.aboutHotels(hotel)).as(hotel).isTrue();
        for (String place : List.of("bỏ chùa Linh Phước", "Bảo Lộc", "Hải Phòng", "thêm động Phong Nha", "Gia Lai")) assertThat(ItineraryRouting.aboutHotels(place)).as(place).isFalse();
        assertThat(ItineraryRouting.aboutHotels("tìm phòng nhà nghỉ")).isTrue();
        assertThat(ItineraryRouting.requested("cho xem lịch trình Hải Phòng 2 ngày")).isTrue();
        assertThat(ItineraryRouting.requested("tìm khách sạn ở Hải Phòng")).isFalse();
    }

    @Test
    void namesMayContainWordsThatCloseASentence() {
        for (String name : List.of("Quảng trường Lâm Viên", "Ngôi nhà quái dị", "Tháp Nhạn", "Vịnh Nha Trang", "Động Phong Nha", "Công viên Thống Nhất", "Rạp Công Nhân")) {
            assertThat(read("thêm " + name + " nha").include()).as(name).containsExactly(name);
        }
    }
}
