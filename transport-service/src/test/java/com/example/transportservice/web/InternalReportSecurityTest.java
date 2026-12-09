package com.example.transportservice.web;

import com.example.transportservice.config.SecurityConfig;
import com.example.transportservice.security.RevenueServiceTokenVerifier;
import com.example.transportservice.security.TokenRevocationService;
import com.example.transportservice.service.SalesReportService;
import com.example.transportservice.service.SalesReportService.OperatorSales;
import com.example.transportservice.service.SalesReportService.Summary;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Date;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = InternalReportController.class,
        properties = {"jwt.secret=" + InternalReportSecurityTest.SECRET, "spring.cloud.discovery.enabled=false",
                "eureka.client.enabled=false", "spring.boot.admin.client.enabled=false"})
@Import({SecurityConfig.class, ApiExceptionHandler.class, RevenueServiceTokenVerifier.class, InternalReportSecurityTest.Clocks.class})
class InternalReportSecurityTest {

    static final String SECRET = "test-only-secret-key-with-at-least-32-bytes!!";
    private static final String SALES = "/internal/reports/operators/" + UUID.randomUUID() + "/sales?from=2027-03-01&to=2027-03-31";
    private static final String SUMMARY = "/internal/reports/sales/summary?from=2027-03-01&to=2027-03-31";

    @TestConfiguration
    static class Clocks {
        @Bean
        Clock clock() {
            return Clock.systemUTC();
        }
    }

    @Autowired MockMvc mvc;
    @MockBean TokenRevocationService revocations;
    @MockBean SalesReportService reports;

    static String bearer(String subject, String role) throws Exception {
        return bearer(subject, role, 300);
    }

    static String bearer(String subject, String role, long lifetimeSeconds) throws Exception {
        Instant now = Instant.now();
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), new JWTClaimsSet.Builder()
                .subject(subject).claim("role", role).issueTime(Date.from(now)).expirationTime(Date.from(now.plusSeconds(lifetimeSeconds))).build());
        jwt.sign(new MACSigner(SECRET.getBytes(StandardCharsets.UTF_8)));
        return "Bearer " + jwt.serialize();
    }

    @Test
    void revenueServiceTokenReadsFactsWithoutTouchingTheRevocationStore() throws Exception {
        when(reports.summary(any(), any())).thenReturn(new Summary(LocalDate.parse("2027-03-01"), LocalDate.parse("2027-03-31"), 1, 2, 3, 4, 5, 6, 7));
        when(reports.operatorSales(any(), any(), any())).thenReturn(new OperatorSales("o", LocalDate.parse("2027-03-01"), LocalDate.parse("2027-03-31"), List.of()));
        mvc.perform(get(SUMMARY).header("Authorization", bearer("revenue-service", "REVENUE_SERVICE")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.confirmedUnits").value(1));
        mvc.perform(get(SALES).header("Authorization", bearer("revenue-service", "REVENUE_SERVICE")))
                .andExpect(status().isOk());
        verifyNoInteractions(revocations);
    }

    @Test
    void otherIdentitiesAreForbidden() throws Exception {
        for (String[] who : new String[][]{{"order-service", "ORDER_SERVICE"}, {UUID.randomUUID().toString(), "TRANSPORT_OPERATOR"},
                {UUID.randomUUID().toString(), "ADMIN"}, {"revenue-service", "ORDER_SERVICE"}, {"order-service", "REVENUE_SERVICE"}}) {
            mvc.perform(get(SALES).header("Authorization", bearer(who[0], who[1]))).andExpect(status().isForbidden());
            mvc.perform(get(SUMMARY).header("Authorization", bearer(who[0], who[1]))).andExpect(status().isForbidden());
        }
        verifyNoInteractions(reports);
    }

    @Test
    void longLivedUserTokensAreForbiddenNotUnauthorized() throws Exception {
        mvc.perform(get(SALES).header("Authorization", bearer(UUID.randomUUID().toString(), "ADMIN", 86_400)))
                .andExpect(status().isForbidden());
        mvc.perform(get(SUMMARY).header("Authorization", bearer(UUID.randomUUID().toString(), "TRANSPORT_OPERATOR", 86_400)))
                .andExpect(status().isForbidden());
        mvc.perform(get(SUMMARY).header("Authorization", bearer("revenue-service", "REVENUE_SERVICE", 86_400)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void missingOrInvalidTokenIsUnauthorized() throws Exception {
        mvc.perform(get(SALES)).andExpect(status().isUnauthorized());
        mvc.perform(get(SUMMARY).header("Authorization", "Bearer garbage")).andExpect(status().isUnauthorized());
        verifyNoInteractions(reports);
    }
}
