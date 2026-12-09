package com.example.bookingservice.leg;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

@Service
public class LegPendingHolds {

    private final LegPendingHoldRepository holds;
    private final Clock clock;

    public LegPendingHolds(LegPendingHoldRepository holds, Clock clock) {
        this.holds = holds;
        this.clock = clock;
    }

    /** Committed on its own so the re-hold stays known to Release/Cancel even if the Confirm transaction is lost. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(UUID bookingId, UUID holdId) {
        if (!holds.existsById(holdId)) holds.save(new LegPendingHold(holdId, bookingId, clock.instant()));
    }

    public List<UUID> holdIds(UUID bookingId) {
        return holds.findHoldIds(bookingId);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void clear(UUID bookingId) {
        holds.deleteByBooking(bookingId);
    }
}
