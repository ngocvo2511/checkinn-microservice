package com.example.revenueservice.client;

import com.example.revenueservice.dto.ProviderSales;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;

/** The service token is minted per request and sent only to the configured provider; never a global interceptor. */
public abstract class InternalSalesReportClient {
    private final RestTemplate rest;
    private final String base;
    private final JwtEncoder encoder;

    protected InternalSalesReportClient(RestTemplate rest, String base, String secret) {
        this.rest = rest;
        this.base = base;
        this.encoder = new NimbusJwtEncoder(new ImmutableSecret<>(secret.getBytes(StandardCharsets.UTF_8)));
    }

    public ProviderSales sales(String operatorId, LocalDate from, LocalDate to) {
        return get("/internal/reports/operators/{id}/sales?from={from}&to={to}", ProviderSales.class,
                operatorId, from.toString(), to.toString());
    }

    public ProviderSales.Totals summary(LocalDate from, LocalDate to) {
        return get("/internal/reports/sales/summary?from={from}&to={to}", ProviderSales.Totals.class,
                from.toString(), to.toString());
    }

    private <T> T get(String path, Class<T> type, Object... vars) {
        Instant now = Instant.now();
        String token = encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(),
                JwtClaimsSet.builder().subject("revenue-service").claim("role", "REVENUE_SERVICE")
                        .issuedAt(now).expiresAt(now.plusSeconds(300)).build())).getTokenValue();
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        try {
            T body = rest.exchange(base + path, HttpMethod.GET, new HttpEntity<>(headers), type, vars).getBody();
            if (body != null) return body;
        } catch (RestClientException ex) {
            throw unavailable();
        }
        throw unavailable();
    }

    private static ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Sales report source unavailable");
    }
}
