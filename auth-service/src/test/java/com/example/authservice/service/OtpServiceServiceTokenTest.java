package com.example.authservice.service;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class OtpServiceServiceTokenTest {
    static final String SECRET = "unit-only-service-token-key-not-production-0123456789";
    final RestTemplate http = new RestTemplate();
    final MockRestServiceServer server = MockRestServiceServer.bindTo(http).build();
    final OtpService otp = new OtpService(http, new ServiceTokenProvider(SECRET));

    OtpServiceServiceTokenTest() { ReflectionTestUtils.setField(otp, "userServiceUrl", "http://synthetic-user.invalid"); }

    @Test void everyOtpCallCarriesAnAuthServiceTokenScopedToUserService() {
        var captured = new java.util.ArrayList<String>();
        server.expect(requestTo("http://synthetic-user.invalid/api/otp/verify")).andExpect(method(HttpMethod.POST))
                .andExpect(request -> captured.add(request.getHeaders().getFirst("Authorization")))
                .andRespond(withSuccess("{\"verified\":false}", MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://synthetic-user.invalid/api/otp/resend?email=synthetic%40example.invalid"))
                .andExpect(request -> captured.add(request.getHeaders().getFirst("Authorization")))
                .andRespond(withSuccess("{\"success\":true}", MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://synthetic-user.invalid/api/otp/generate?email=synthetic%40example.invalid"))
                .andExpect(request -> captured.add(request.getHeaders().getFirst("Authorization")))
                .andRespond(withSuccess("{\"success\":true}", MediaType.APPLICATION_JSON));
        otp.verifyOtp("synthetic@example.invalid", "123456");
        otp.resendOtp("synthetic@example.invalid");
        otp.generateAndSendOtp("synthetic@example.invalid");
        server.verify();
        assertThat(captured).hasSize(3).allSatisfy(header -> {
            assertThat(header).startsWith("Bearer ");
            var claims = Jwts.parserBuilder().setSigningKey(Keys.hmacShaKeyFor(SECRET.getBytes())).build().parseClaimsJws(header.substring(7)).getBody();
            assertThat(claims.getSubject()).isEqualTo("auth-service");
            assertThat(claims.get("role")).isEqualTo("AUTH_SERVICE");
            assertThat(claims.get("aud")).isEqualTo("user-service");
            assertThat(claims.getExpiration().getTime() - claims.getIssuedAt().getTime()).isLessThanOrEqualTo(300_000);
        });
    }

    @Test void upstream429BecomesARateLimitCarryingRetryAfter() {
        server.expect(requestTo("http://synthetic-user.invalid/api/otp/verify"))
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).header("Retry-After", "37"));
        assertThatThrownBy(() -> otp.verifyOtp("synthetic@example.invalid", "123456"))
                .isInstanceOfSatisfying(com.example.authservice.exception.OtpRateLimitedException.class,
                        error -> assertThat(error.getRetryAfterSeconds()).isEqualTo(37));
    }
}
