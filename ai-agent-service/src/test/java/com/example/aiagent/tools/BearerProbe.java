package com.example.aiagent.tools;

/** Test-only: what Authorization header a personal booking call would send (fake booking-service side). */
public final class BearerProbe {
    private BearerProbe() {}
    public static String header(UserBearer bearer) { return bearer.header(); }
}
