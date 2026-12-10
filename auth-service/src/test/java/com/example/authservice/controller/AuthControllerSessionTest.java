package com.example.authservice.controller;

import com.example.authservice.dto.AuthResponseDto;
import com.example.authservice.dto.LoginRequestDto;
import com.example.authservice.dto.RegisterRequestDto;
import com.example.authservice.exception.GlobalExceptionHandler;
import com.example.authservice.service.AuthService;
import com.example.authservice.service.AuthenticatedSession;
import com.example.authservice.service.OtpService;
import com.example.authservice.service.RefreshTokenStore;
import com.example.authservice.service.SessionRejectedException;
import com.example.authservice.service.SessionService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

class AuthControllerSessionTest {
    private static final String ORIGIN = "http://localhost:3000";
    private static final String REFRESH_VALUE = "SyntheticRefreshValue_0123456789abcdefghijkl";

    final Instant now = Instant.parse("2026-01-01T00:00:00Z");
    final AuthService auth = mock(AuthService.class);
    final SessionService sessions = mock(SessionService.class);
    MockMvc mvc;

    @BeforeEach void setUp() {
        mvc = mvc(true);
    }

    MockMvc mvc(boolean secure) {
        var cookies = new RefreshCookies(secure, Clock.fixed(now, ZoneOffset.UTC));
        return MockMvcBuilders.standaloneSetup(new AuthController(auth, mock(OtpService.class), sessions, cookies))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    AuthenticatedSession session() {
        return new AuthenticatedSession(AuthResponseDto.builder().token("synthetic-access").expiresIn(900)
                .userId(UUID.randomUUID()).role("CUSTOMER").build(),
                new RefreshTokenStore.IssuedToken(REFRESH_VALUE, "synthetic-family", now.plus(Duration.ofDays(7))));
    }

    MockHttpServletResponse postJson(String path, String json) throws Exception {
        return mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(json)).andReturn().getResponse();
    }

    static void assertRefreshCookie(MockHttpServletResponse response, boolean secure) {
        String cookie = response.getHeader(HttpHeaders.SET_COOKIE);
        assertThat(cookie).startsWith("rt=" + REFRESH_VALUE + ";")
                .contains("Path=/api/auth", "Max-Age=604800", "HttpOnly", "SameSite=Strict");
        if (secure) assertThat(cookie).contains("Secure"); else assertThat(cookie).doesNotContain("Secure");
    }

    @Test void loginSetsTheRefreshCookieAndKeepsItOutOfTheBody() throws Exception {
        when(auth.login(any(LoginRequestDto.class))).thenReturn(session());
        var response = postJson("/login", "{\"usernameOrEmail\":\"synthetic\",\"password\":\"synthetic\"}");

        assertThat(response.getStatus()).isEqualTo(200);
        assertRefreshCookie(response, true);
        assertThat(response.getContentAsString()).contains("\"token\":\"synthetic-access\"", "\"expiresIn\":900")
                .doesNotContain(REFRESH_VALUE).doesNotContain("refresh");
    }

    @Test void cookieIsNotSecureWhenDisabledForLocalHttp() throws Exception {
        mvc = mvc(false);
        when(auth.login(any(LoginRequestDto.class))).thenReturn(session());
        assertRefreshCookie(postJson("/login", "{\"usernameOrEmail\":\"synthetic\",\"password\":\"synthetic\"}"), false);
    }

    @Test void registrationSetsTheRefreshCookie() throws Exception {
        when(auth.register(any(RegisterRequestDto.class), any())).thenReturn(session());
        for (String path : new String[]{"/register", "/register-owner"}) {
            var response = postJson(path, "{\"username\":\"synthetic\",\"email\":\"synthetic@example.invalid\",\"password\":\"synthetic-password\"}");
            assertThat(response.getStatus()).isEqualTo(200);
            assertRefreshCookie(response, true);
            assertThat(response.getContentAsString()).doesNotContain(REFRESH_VALUE);
        }
    }

    @Test void failedLoginSetsNoCookie() throws Exception {
        when(auth.login(any(LoginRequestDto.class))).thenThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Bad credentials"));
        var response = postJson("/login", "{\"usernameOrEmail\":\"synthetic\",\"password\":\"wrong\"}");
        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getHeader(HttpHeaders.SET_COOKIE)).isNull();
    }

    @Test void refreshReadsOnlyTheCookieAndOriginAndReturnsTheLoginShape() throws Exception {
        when(sessions.refresh(ORIGIN, "presented-value")).thenReturn(session());
        var response = mvc.perform(post("/refresh").header(HttpHeaders.ORIGIN, ORIGIN)
                .cookie(new Cookie("rt", "presented-value"))).andReturn().getResponse();

        assertThat(response.getStatus()).isEqualTo(200);
        assertRefreshCookie(response, true);
        assertThat(response.getContentAsString()).contains("\"token\":\"synthetic-access\"").doesNotContain(REFRESH_VALUE);
    }

    @Test void refreshWithoutCookiePassesNullAndIs401() throws Exception {
        when(sessions.refresh(eq(ORIGIN), isNull()))
                .thenThrow(new SessionRejectedException(HttpStatus.UNAUTHORIZED, "Session expired", false));
        var response = mvc.perform(post("/refresh").header(HttpHeaders.ORIGIN, ORIGIN)).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getHeader(HttpHeaders.SET_COOKIE)).isNull();
        assertThat(response.getContentAsString()).contains("\"code\":\"UNAUTHORIZED\"");
    }

    @Test void deadRefreshTokenIsClearedFromTheBrowser() throws Exception {
        when(sessions.refresh(ORIGIN, "presented-value"))
                .thenThrow(new SessionRejectedException(HttpStatus.UNAUTHORIZED, "Session expired", true));
        var response = mvc.perform(post("/refresh").header(HttpHeaders.ORIGIN, ORIGIN)
                .cookie(new Cookie("rt", "presented-value"))).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getHeader(HttpHeaders.SET_COOKIE)).startsWith("rt=;").contains("Max-Age=0", "Path=/api/auth");
    }

    @Test void unavailableRefreshKeepsTheCookie() throws Exception {
        when(sessions.refresh(ORIGIN, "presented-value"))
                .thenThrow(new SessionRejectedException(HttpStatus.SERVICE_UNAVAILABLE, "Unavailable", false));
        var response = mvc.perform(post("/refresh").header(HttpHeaders.ORIGIN, ORIGIN)
                .cookie(new Cookie("rt", "presented-value"))).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(503);
        assertThat(response.getHeader(HttpHeaders.SET_COOKIE)).isNull();
    }

    @Test void logoutClearsTheCookieEvenWithoutAnAccessToken() throws Exception {
        var response = mvc.perform(post("/logout").header(HttpHeaders.ORIGIN, ORIGIN)
                .cookie(new Cookie("rt", "presented-value"))).andReturn().getResponse();

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getHeader(HttpHeaders.SET_COOKIE)).startsWith("rt=;").contains("Max-Age=0", "Path=/api/auth", "HttpOnly");
        verify(sessions).logout(ORIGIN, null, "presented-value");
    }

    @Test void logoutPassesTheBearerToken() throws Exception {
        mvc.perform(post("/logout").header(HttpHeaders.ORIGIN, ORIGIN).header(HttpHeaders.AUTHORIZATION, "Bearer synthetic-access"));
        verify(sessions).logout(ORIGIN, "Bearer synthetic-access", null);
    }

    @Test void logoutFromAForeignOriginIs403AndLeavesTheCookie() throws Exception {
        doThrow(new SessionRejectedException(HttpStatus.FORBIDDEN, "Origin not allowed", false))
                .when(sessions).logout(eq("https://evil.example"), any(), any());
        var response = mvc.perform(post("/logout").header(HttpHeaders.ORIGIN, "https://evil.example")
                .cookie(new Cookie("rt", "presented-value"))).andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getHeader(HttpHeaders.SET_COOKIE)).isNull();
    }

    @Test void authServiceAddsNoCorsHeadersOfItsOwn() throws Exception {
        assertThat(AuthController.class.getAnnotation(CrossOrigin.class)).isNull();
        assertThatThrownBy(() -> Class.forName("com.example.authservice.config.CorsConfig")).isInstanceOf(ClassNotFoundException.class);

        when(auth.login(any(LoginRequestDto.class))).thenReturn(session());
        var response = mvc.perform(post("/login").header(HttpHeaders.ORIGIN, ORIGIN).contentType(MediaType.APPLICATION_JSON)
                .content("{\"usernameOrEmail\":\"synthetic\",\"password\":\"synthetic\"}")).andReturn().getResponse();
        assertThat(response.getHeaderNames()).noneMatch(name -> name.toLowerCase().startsWith("access-control-"));
    }
}
