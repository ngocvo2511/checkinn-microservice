package com.example.authservice.service;

import com.example.authservice.dto.AuthResponseDto;

/** {@code refreshToken} goes only into the HttpOnly cookie, never into the response body. */
public record AuthenticatedSession(AuthResponseDto response, RefreshTokenStore.IssuedToken refreshToken) {
}
