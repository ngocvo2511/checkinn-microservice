package com.example.aiagent.api;

/**
 * Read-only view of the CheckInn session store (Redis in production). Two commands only: key existence (revocation)
 * and string GET (session generation). Any failure must be thrown, never mapped to "absent": callers fail closed.
 */
public interface SessionStateLookup {
    boolean exists(String key);

    /** @return the stored string value, or {@code null} only when the key genuinely does not exist. */
    String get(String key);
}
