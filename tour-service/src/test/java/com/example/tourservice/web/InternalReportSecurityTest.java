package com.example.tourservice.web;

import com.example.tourservice.config.SecurityConfig;
import com.example.tourservice.repository.SalesReportQueries;
import com.example.tourservice.repository.SalesReportQueries.Totals;
import com.example.tourservice.security.TokenRevocationService;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(controllers = InternalReportController.class,
        properties = {"jwt.secret=" + InternalReportSecurityTest.SECRET, "spring.cloud.discovery.enabled=false",
                "eureka.client.enabled=false", "spring.boot.admin.client.enabled=false"})
@Import({SecurityConfig.class, ApiExceptionHandler.class})
class InternalReportSecurityTest {

    static final String SECRET = "test-only-secret-key-with-at-least-32-bytes!!";
    private static final String SUMMARY = "/internal/reports/sales/summary";

    @Autowired MockMvc mvc;
    @MockBean TokenRevocationService revocations;
    @MockBean SalesReportQueries queries;

    static String token(String subject, String role, long lifetimeSeconds) throws Exception {
        Instant now = Instant.now();
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), new JWTClaimsSet.Builder()
                .subject(subject).claim("role", role).issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(lifetimeSeconds))).build());
        jwt.sign(new MACSigner(SECRET.getBytes(StandardCharsets.UTF_8)));
        return "Bearer " + jwt.serialize();
    }

    @Test
    void onlyRevenueServiceMayRead() throws Exception {
        when(queries.summary(any(), any())).thenReturn(new Totals(0, 0, 0, 0, 0, 0, 0));
        mvc.perform(get(SUMMARY).param("from", "2027-03-01").param("to", "2027-03-31")
                .header("Authorization", token("revenue-service", "REVENUE_SERVICE", 300))).andExpect(status().isOk());
        verifyNoInteractions(revocations);
    }

    @Test
    void otherIdentitiesAreForbiddenAndMissingOrInvalidTokensUnauthorized() throws Exception {
        String[][] others = {{"order-service", "ORDER_SERVICE"}, {UUID.randomUUID().toString(), "TOUR_OPERATOR"},
                {UUID.randomUUID().toString(), "ADMIN"}, {"revenue-service", "ORDER_SERVICE"}};
        for (String[] other : others) {
            for (long lifetime : new long[]{300, 86_400}) {
                mvc.perform(get(SUMMARY).param("from", "2027-03-01").param("to", "2027-03-31")
                        .header("Authorization", token(other[0], other[1], lifetime))).andExpect(status().isForbidden());
            }
        }
        mvc.perform(get(SUMMARY).param("from", "2027-03-01").param("to", "2027-03-31")).andExpect(status().isUnauthorized());
        mvc.perform(get(SUMMARY).param("from", "2027-03-01").param("to", "2027-03-31")
                .header("Authorization", "Bearer garbage")).andExpect(status().isUnauthorized());
        mvc.perform(get(SUMMARY).param("from", "2027-03-01").param("to", "2027-03-31")
                .header("Authorization", token("revenue-service", "REVENUE_SERVICE", 3600))).andExpect(status().isUnauthorized());
        verifyNoInteractions(queries);
    }

    @Test
    void rejectsInvalidRanges() throws Exception {
        String auth = token("revenue-service", "REVENUE_SERVICE", 300);
        mvc.perform(get(SUMMARY).param("from", "2027-03-31").param("to", "2027-03-01").header("Authorization", auth))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/internal/reports/operators/" + UUID.randomUUID() + "/sales").param("from", "2027-01-01")
                .param("to", "2028-01-02").header("Authorization", auth)).andExpect(status().isBadRequest());
        mvc.perform(get("/internal/reports/operators/" + UUID.randomUUID() + "/sales").param("from", "2027-01-01")
                .param("to", "2027-12-31").header("Authorization", auth)).andExpect(status().isOk());
    }

    @Test
    void payloadCarriesNoGuestSlotOrOrderIdentifiers() throws Exception {
        UUID operator = UUID.randomUUID(), tour = UUID.randomUUID();
        when(queries.byOperator(eq(operator), any(), any())).thenReturn(List.of(new SalesReportQueries.Row(tour, "Fansipan",
                java.time.LocalDate.parse("2027-03-05"), 3, 1200000, 1, 400000, 300000, 0, 0)));
        mvc.perform(get("/internal/reports/operators/" + operator + "/sales").param("from", "2027-03-01").param("to", "2027-03-31")
                .header("Authorization", token("revenue-service", "REVENUE_SERVICE", 300)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rows[0].listingId").value(tour.toString()))
                .andExpect(jsonPath("$.rows[0].serviceDate").value("2027-03-05"))
                .andExpect(jsonPath("$.rows[0].guestRefundedAmount").value(300000))
                .andExpect(jsonPath("$.rows[0].length()").value(10))
                .andExpect(jsonPath("$.rows[0].orderId").doesNotExist())
                .andExpect(jsonPath("$.rows[0].holdId").doesNotExist())
                .andExpect(jsonPath("$.rows[0].ownerUserId").doesNotExist());
    }
}
