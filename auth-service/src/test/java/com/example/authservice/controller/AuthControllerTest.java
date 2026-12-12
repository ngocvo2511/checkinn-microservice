package com.example.authservice.controller;

import com.checkinn.user.grpc.UserResponse;
import com.example.authservice.dto.OtpVerificationResponse;
import com.example.authservice.exception.GlobalExceptionHandler;
import com.example.authservice.exception.OtpRateLimitedException;
import com.example.authservice.service.*;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

class AuthControllerTest {
    private static final String EMAIL = "synthetic@example.invalid";
    private static final String REGISTER_BODY = "{\"username\":\"synthetic\",\"email\":\"" + EMAIL + "\",\"password\":\"synthetic-long-password\",\"fullName\":\"Synthetic\"}";

    private final UUID userId = UUID.randomUUID();
    private final UserGrpcClient users = mock(UserGrpcClient.class);
    private final JwtService jwt = mock(JwtService.class);
    private final RefreshTokenStore refresh = mock(RefreshTokenStore.class);
    private final OtpService otp = mock(OtpService.class);
    private final TokenRevocationService revocations = mock(TokenRevocationService.class);
    private final AuthService auth = new AuthService(users, jwt, revocations, refresh);
    private MockMvc mvc;

    @BeforeEach void setUp() {
        var account = UserResponse.newBuilder().setId(userId.toString()).setEmail(EMAIL).setFullName("Synthetic")
                .setRole("USER").setSessionGeneration("").build();
        when(users.register(any(), any(), any(), any(), any())).thenReturn(account);
        when(users.getUserById(userId)).thenReturn(account);
        when(revocations.currentGeneration(userId)).thenReturn("gen-7");
        when(jwt.generateToken(eq(userId), any(), any())).thenReturn("synthetic-access");
        when(jwt.getAccessTtlSeconds()).thenReturn(900L);
        when(refresh.issue(eq(userId), any())).thenReturn(new RefreshTokenStore.IssuedToken("synthetic-refresh-value-0123456789abcdef", "family", Instant.now().plus(7, ChronoUnit.DAYS)));
        mvc = MockMvcBuilders.standaloneSetup(new AuthController(auth, otp, mock(SessionService.class), new RefreshCookies(true)))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    private HttpServletResponse postJson(String path, String json) throws Exception {
        return mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(json)).andReturn().getResponse();
    }

    @Test void registerIssuesASessionWhileTheFlagIsOn() throws Exception {
        for (String path : new String[]{"/register", "/register-owner"}) {
            var response = (org.springframework.mock.web.MockHttpServletResponse) postJson(path, REGISTER_BODY);
            assertThat(response.getStatus()).isEqualTo(200);
            assertThat(response.getHeader(HttpHeaders.SET_COOKIE)).startsWith("rt=");
            assertThat(response.getContentAsString()).contains("synthetic-access");
        }
    }

    @Test void registerReturnsOnlyVerificationRequiredWhenTheFlagIsOff() throws Exception {
        ReflectionTestUtils.setField(auth, "issueSessionOnRegister", false);
        for (String path : new String[]{"/register", "/register-owner"}) {
            var response = (org.springframework.mock.web.MockHttpServletResponse) postJson(path, REGISTER_BODY);
            assertThat(response.getStatus()).isEqualTo(200);
            assertThat(response.getHeader(HttpHeaders.SET_COOKIE)).isNull();
            assertThat(response.getContentAsString()).contains("\"verificationRequired\":true").contains(EMAIL)
                    .doesNotContain("token").doesNotContain(userId.toString());
        }
        verifyNoInteractions(refresh);
    }

    @Test void verifyWithRegisterPurposeReturnsTheLoginShapeAndCookie() throws Exception {
        when(otp.verifyOtp(EMAIL, "123456")).thenReturn(OtpVerificationResponse.builder().verified(true).email(EMAIL).userId(userId.toString()).build());
        var response = (org.springframework.mock.web.MockHttpServletResponse) postJson("/otp/verify",
                "{\"email\":\"" + EMAIL + "\",\"otpCode\":\"123456\",\"purpose\":\"REGISTER\"}");
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getHeader(HttpHeaders.SET_COOKIE)).startsWith("rt=");
        assertThat(response.getContentAsString()).contains("synthetic-access", userId.toString(), "\"emailVerified\":true")
                .doesNotContain("synthetic-refresh-value");
    }

    @Test void verifyWithoutPurposeOrWhenRejectedIssuesNoSessionAndHidesTheAccountId() throws Exception {
        when(otp.verifyOtp(EMAIL, "123456")).thenReturn(OtpVerificationResponse.builder().verified(true).email(EMAIL).userId(userId.toString()).build());
        var plain = (org.springframework.mock.web.MockHttpServletResponse) postJson("/otp/verify", "{\"email\":\"" + EMAIL + "\",\"otpCode\":\"123456\"}");
        assertThat(plain.getHeader(HttpHeaders.SET_COOKIE)).isNull();
        assertThat(plain.getContentAsString()).contains("\"verified\":true").doesNotContain(userId.toString());
        when(otp.verifyOtp(EMAIL, "000000")).thenReturn(OtpVerificationResponse.builder().verified(false).email(EMAIL).build());
        var rejected = (org.springframework.mock.web.MockHttpServletResponse) postJson("/otp/verify",
                "{\"email\":\"" + EMAIL + "\",\"otpCode\":\"000000\",\"purpose\":\"REGISTER\"}");
        assertThat(rejected.getHeader(HttpHeaders.SET_COOKIE)).isNull();
        assertThat(rejected.getContentAsString()).contains("\"verified\":false");
    }

    @Test void otpRateLimitKeepsStatusCodeAndRetryAfter() throws Exception {
        when(otp.verifyOtp(any(), any())).thenThrow(new OtpRateLimitedException(42));
        when(otp.resendOtp(any())).thenThrow(new OtpRateLimitedException(42));
        when(otp.generateAndSendOtp(any())).thenThrow(new OtpRateLimitedException(42));
        var verify = (org.springframework.mock.web.MockHttpServletResponse) postJson("/otp/verify", "{\"email\":\"" + EMAIL + "\",\"otpCode\":\"1\"}");
        var resend = (org.springframework.mock.web.MockHttpServletResponse) mvc.perform(post("/otp/resend").param("email", EMAIL)).andReturn().getResponse();
        var forgot = (org.springframework.mock.web.MockHttpServletResponse) mvc.perform(post("/forgot-password").param("email", EMAIL)).andReturn().getResponse();
        for (var response : java.util.List.of(verify, resend, forgot)) {
            assertThat(response.getStatus()).isEqualTo(429);
            assertThat(response.getHeader("Retry-After")).isEqualTo("42");
            assertThat(response.getContentAsString()).contains("OTP_RATE_LIMITED");
        }
    }

    @Test void sessionAfterVerificationUsesTheCurrentGenerationNotTheEmptyOneFromGetUserById() throws Exception {
        when(otp.verifyOtp(EMAIL, "123456")).thenReturn(OtpVerificationResponse.builder().verified(true).email(EMAIL).userId(userId.toString()).build());
        postJson("/otp/verify", "{\"email\":\"" + EMAIL + "\",\"otpCode\":\"123456\",\"purpose\":\"REGISTER\"}");
        verify(jwt).generateToken(eq(userId), any(), eq("gen-7"));
        verify(refresh).issue(userId, "gen-7");
    }

    @Test void ineligibleAccountGetsThePlainVerifiedReplyWithoutSession() throws Exception {
        for (var status : java.util.List.of(io.grpc.Status.NOT_FOUND, io.grpc.Status.FAILED_PRECONDITION)) {
            doThrow(status.asRuntimeException()).when(users).getUserById(userId);
            when(otp.verifyOtp(EMAIL, "123456")).thenReturn(OtpVerificationResponse.builder().verified(true).email(EMAIL).userId(userId.toString()).build());
            var response = (org.springframework.mock.web.MockHttpServletResponse) postJson("/otp/verify",
                    "{\"email\":\"" + EMAIL + "\",\"otpCode\":\"123456\",\"purpose\":\"REGISTER\"}");
            assertThat(response.getStatus()).isEqualTo(200);
            assertThat(response.getHeader(HttpHeaders.SET_COOKIE)).isNull();
            assertThat(response.getContentAsString()).contains("\"verified\":true").doesNotContain(userId.toString());
        }
    }

    @Test void verifiedReplyWithoutUserIdIssuesNoSession() throws Exception {
        when(otp.verifyOtp(EMAIL, "123456")).thenReturn(OtpVerificationResponse.builder().verified(true).email(EMAIL).build());
        var response = (org.springframework.mock.web.MockHttpServletResponse) postJson("/otp/verify",
                "{\"email\":\"" + EMAIL + "\",\"otpCode\":\"123456\",\"purpose\":\"REGISTER\"}");
        assertThat(response.getHeader(HttpHeaders.SET_COOKIE)).isNull();
        verifyNoInteractions(refresh);
    }
}
