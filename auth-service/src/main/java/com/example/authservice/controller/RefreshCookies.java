package com.example.authservice.controller;

import com.example.authservice.service.RefreshTokenStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;

/** The path is the browser-visible gateway prefix, so the cookie never reaches other services. */
@Component
public class RefreshCookies {

    public static final String NAME = "rt";
    static final String PATH = "/api/auth";

    private final boolean secure;
    private final Clock clock;

    @Autowired
    public RefreshCookies(@Value("${app.cookies.secure:true}") boolean secure) {
        this(secure, Clock.systemUTC());
    }

    RefreshCookies(boolean secure, Clock clock) {
        this.secure = secure;
        this.clock = clock;
    }

    public String issue(RefreshTokenStore.IssuedToken token) {
        long remaining = Math.max(0, Duration.between(clock.instant(), token.expiresAt()).toSeconds());
        return base(token.value()).maxAge(remaining).build().toString();
    }

    public String clear() {
        return base("").maxAge(0).build().toString();
    }

    private ResponseCookie.ResponseCookieBuilder base(String value) {
        return ResponseCookie.from(NAME, value).httpOnly(true).secure(secure).sameSite("Strict").path(PATH);
    }
}
