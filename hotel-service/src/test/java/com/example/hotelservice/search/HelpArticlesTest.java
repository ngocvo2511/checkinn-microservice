package com.example.hotelservice.search;

import com.example.hotelservice.config.BusinessSettings;
import com.example.hotelservice.search.TextSearchUnavailableException.Reason;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(OutputCaptureExtension.class)
class HelpArticlesTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);

    @Test
    void everyArticleCanBeShownAsAnAnswer() {
        var catalog = articles(null).catalog();
        assertThat(catalog.articles()).hasSizeBetween(15, 25).extracting(HelpArticles.Article::id).doesNotHaveDuplicates()
                .allMatch(id -> id.matches("[a-z0-9]+(-[a-z0-9]+)*"));
        assertThat(catalog.articles()).allSatisfy(a -> {
            assertThat(a.group()).isNotBlank();
            assertThat(a.title()).endsWith("?");
            assertThat(a.body().split("\\s+")).as(a.id()).hasSizeBetween(60, 200);
            assertThat(a.body()).as(a.id()).doesNotContain("<", "http", "@", "[", "]", "{", "}", "|").doesNotContainPattern("\\d{8,}");
        });
    }

    @Test
    void withoutAModelTheArticlesAreStillThereButPassagesAreNotReady() {
        for (TextEmbedder embedder : new TextEmbedder[]{null, new TextEmbedder(null, 1, Duration.ZERO)}) {
            var articles = articles(embedder);
            articles.start();
            assertThat(articles.catalog().articles()).isNotEmpty();
            assertNotReady(() -> search(articles, embedder).help("điểm thưởng"));
        }
    }

    @Test
    void passagesAreNotReadyUntilTheVectorsAre() {
        var embedder = new TextEmbedder(new FakeEmbeddingModel(), 1, Duration.ZERO);
        assertNotReady(() -> search(articles(embedder), embedder).help("điểm thưởng"));
    }

    @Test
    void findsTheArticleAndReturnsItWordForWord(CapturedOutput output) {
        var embedder = new TextEmbedder(new FakeEmbeddingModel(), 1, Duration.ZERO);
        var articles = articles(embedder);
        articles.prepare(embedder);
        var found = search(articles, embedder).help("quen mat khau");
        assertThat(found).hasSize(3);
        assertThat(found.get(0).source()).isEqualTo("help:quen-mat-khau");
        assertThat(found.get(0).type()).isEqualTo("HELP");
        assertThat(articles.catalog().articles()).anyMatch(a -> a.title().equals(found.get(0).title()) && a.body().equals(found.get(0).content()));
        assertThat(found.get(0).score()).isGreaterThan(found.get(1).score());
        assertThat(output.getAll()).contains("[PASSAGE_SEARCH] scope=HELP queryLength=13").doesNotContain("quen mat khau");
        verifyNoInteractions(jdbc);
    }

    @Test
    void showsTheCurrentSettingsInTheArticleAndInTheAnswer() {
        var settings = settings(20);
        when(settings.amountPerEarnedPoint()).thenReturn(Optional.of(new BigDecimal("12500.00")));
        when(settings.discountPerPoint()).thenReturn(Optional.of(new BigDecimal("500")));
        when(settings.reviewPoints()).thenReturn(Optional.of(new BigDecimal("30")));
        var embedder = new TextEmbedder(new FakeEmbeddingModel(), 1, Duration.ZERO);
        var articles = new HelpArticles(new ObjectMapper(), beans(embedder).getBeanProvider(TextEmbedder.class), settings);
        articles.prepare(embedder);
        assertThat(body(articles, "giu-phong")).contains("được giữ trong 20 phút");
        assertThat(body(articles, "tich-diem")).contains("mỗi 12.500 đồng được 1 điểm").doesNotContain("Số điểm tính theo");
        assertThat(body(articles, "dung-diem")).contains("mỗi điểm giảm được 500 đồng");
        assertThat(body(articles, "viet-danh-gia")).contains("nhận thêm 30 điểm thưởng");
        // Changed after the vectors were made.
        when(settings.minutes()).thenReturn(25);
        assertThat(search(articles, embedder).help("phòng được giữ trong bao lâu khi chưa thanh toán"))
                .anySatisfy(p -> assertThat(p.content()).contains("được giữ trong 25 phút"));
    }

    @Test
    void leavesOutANumberThatIsNotKnown() {
        var articles = articles(null);
        assertThat(body(articles, "giu-phong")).contains("được giữ trong 15 phút");
        assertThat(body(articles, "tich-diem")).contains("Số điểm tính theo số tiền của đơn.").doesNotContain("đồng được 1 điểm");
        assertThat(body(articles, "dung-diem")).doesNotContain("mỗi điểm giảm được");
        assertThat(body(articles, "viet-danh-gia")).contains("nếu chương trình thưởng điểm cho đánh giá đang được áp dụng");
    }

    private static String body(HelpArticles articles, String id) {
        return articles.catalog().articles().stream().filter(a -> a.id().equals(id)).findFirst().orElseThrow().body();
    }

    static BusinessSettings settings(int holdMinutes) {
        var settings = mock(BusinessSettings.class);
        when(settings.minutes()).thenReturn(holdMinutes);
        return settings;
    }

    private PassageSearch search(HelpArticles articles, TextEmbedder embedder) {
        var none = new StaticListableBeanFactory();
        return new PassageSearch(articles, beans(embedder).getBeanProvider(TextEmbedder.class), none.getBeanProvider(SearchSchema.class),
                none.getBeanProvider(SearchIndexStore.class), jdbc);
    }

    static HelpArticles articles(TextEmbedder embedder) {
        return new HelpArticles(new ObjectMapper(), beans(embedder).getBeanProvider(TextEmbedder.class), settings(15));
    }

    private static StaticListableBeanFactory beans(TextEmbedder embedder) {
        return new StaticListableBeanFactory(embedder == null ? Map.of() : Map.of("textEmbedder", embedder));
    }

    private static void assertNotReady(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(TextSearchUnavailableException.class,
                e -> assertThat(e.getReason()).isEqualTo(Reason.SEARCH_NOT_READY));
    }
}
