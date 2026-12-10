package com.example.revenueservice.client;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.server.ResponseStatusException;

import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class InternalSalesReportClientTest {
    private static final String SECRET = "synthetic-test-only-key-32-characters";
    private static final LocalDate FROM = LocalDate.parse("2027-03-01"), TO = LocalDate.parse("2027-03-31");
    private static final String SALES = "{\"operatorId\":\"op\",\"from\":\"2027-03-01\",\"to\":\"2027-03-31\",\"rows\":[{\"listingId\":\"r1\","
            + "\"listingTitle\":\"A to B\",\"serviceDate\":\"2027-03-05\",\"confirmedUnits\":3,\"confirmedAmount\":1200000,"
            + "\"guestCancelledUnits\":1,\"guestCancelledAmount\":400000,\"guestRefundedAmount\":300000,"
            + "\"providerCancelledUnits\":0,\"providerCancelledAmount\":0,\"extra\":1}]}";

    @Test void salesRequestCarriesShortLivedRevenueServiceToken() {
        var rest = new RestTemplate();
        var server = MockRestServiceServer.bindTo(rest).build();
        var client = new TransportSalesReportClient(rest, "http://transport", SECRET);
        server.expect(requestTo("http://transport/internal/reports/operators/op/sales?from=2027-03-01&to=2027-03-31"))
                .andExpect(request -> {
                    var token = NimbusJwtDecoder.withSecretKey(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256")).build()
                            .decode(request.getHeaders().getFirst("Authorization").substring(7));
                    assertThat(token.getSubject()).isEqualTo("revenue-service");
                    assertThat(token.getClaimAsString("role")).isEqualTo("REVENUE_SERVICE");
                    assertThat(token.getAudience()).isNullOrEmpty();
                    assertThat(Duration.between(token.getIssuedAt(), token.getExpiresAt()).getSeconds()).isLessThanOrEqualTo(300);
                }).andRespond(withSuccess(SALES, MediaType.APPLICATION_JSON));
        var sales = client.sales("op", FROM, TO);
        assertThat(sales.rows()).hasSize(1);
        assertThat(sales.rows().get(0).guestRefundedAmount()).isEqualTo(300000);
        server.verify();
    }

    @Test void summaryUsesTourBaseAndParsesTotals() {
        var rest = new RestTemplate();
        var server = MockRestServiceServer.bindTo(rest).build();
        var client = new TourSalesReportClient(rest, "http://tour", SECRET);
        server.expect(requestTo("http://tour/internal/reports/sales/summary?from=2027-03-01&to=2027-03-31"))
                .andRespond(withSuccess("{\"from\":\"2027-03-01\",\"to\":\"2027-03-31\",\"confirmedUnits\":2,\"confirmedAmount\":900}", MediaType.APPLICATION_JSON));
        assertThat(client.summary(FROM, TO).confirmedAmount()).isEqualTo(900);
        server.verify();
    }

    @Test void serverErrorMapsTo503() {
        var rest = new RestTemplate();
        var server = MockRestServiceServer.bindTo(rest).build();
        server.expect(requestTo("http://tour/internal/reports/sales/summary?from=2027-03-01&to=2027-03-31")).andRespond(withServerError());
        assertUnavailable(() -> new TourSalesReportClient(rest, "http://tour", SECRET).summary(FROM, TO));
    }

    @Test void timeoutMapsTo503() {
        var rest = new RestTemplate();
        var server = MockRestServiceServer.bindTo(rest).build();
        server.expect(requestTo("http://tour/internal/reports/sales/summary?from=2027-03-01&to=2027-03-31"))
                .andRespond(request -> { throw new SocketTimeoutException("read timed out"); });
        assertUnavailable(() -> new TourSalesReportClient(rest, "http://tour", SECRET).summary(FROM, TO));
    }

    @Test void forbiddenFromProviderFailsClosed() {
        var rest = new RestTemplate();
        var server = MockRestServiceServer.bindTo(rest).build();
        server.expect(requestTo("http://tour/internal/reports/operators/op/sales?from=2027-03-01&to=2027-03-31")).andRespond(withStatus(HttpStatus.FORBIDDEN));
        assertUnavailable(() -> new TourSalesReportClient(rest, "http://tour", SECRET).sales("op", FROM, TO));
    }

    private static void assertUnavailable(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(ResponseStatusException.class,
                ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
    }
}
