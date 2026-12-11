package com.example.bookingservice.admission;

import java.time.Duration;

public interface AdmissionLockStore {
    /** Sets the key to the token only if it is absent; the key expires after the lease. */
    boolean tryAcquire(String key, String token, Duration lease);

    /** Deletes the key only while it still holds this token. */
    void release(String key, String token);
}
