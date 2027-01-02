package com.example.bookingservice.admission;

import java.time.Duration;

public interface AdmissionLockStore {
    /** Sets the key to the token only if it is absent; the key expires after the lease. */
    boolean tryAcquire(String key, String token, Duration lease);

    enum Attempt { ACQUIRED, TAKEN, MARKED }

    /** Like {@link #tryAcquire}, unless the mark exists. One round trip, so checking the mark costs no extra call. */
    Attempt tryAcquireUnlessMarked(String key, String mark, String token, Duration lease);

    /** Deletes the key only while it still holds this token. */
    void release(String key, String token);

    /** Sets a key that only signals its presence until the time to live ends. */
    void mark(String key, Duration ttl);
}
