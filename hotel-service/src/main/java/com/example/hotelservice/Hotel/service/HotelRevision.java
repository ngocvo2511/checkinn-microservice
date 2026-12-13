package com.example.hotelservice.Hotel.service;

import com.example.hotelservice.Hotel.entity.Hotel;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/** Bumps the hotel's approval revision when reviewable child content changes. */
@Component
@RequiredArgsConstructor
public class HotelRevision {
    private final AccommodationTypeService accommodationTypes;
    private final EntityManager entityManager;

    /** Locks the hotel row (hotel before any child row) and increments its revision once per transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Hotel touch(UUID hotelId) {
        Hotel hotel = accommodationTypes.lockHotel(hotelId);
        // Hibernate only applies a lock mode stronger than the one held; OPTIMISTIC_FORCE_INCREMENT ranks below
        // the PESSIMISTIC_WRITE taken by lockHotel and would be silently skipped.
        entityManager.lock(hotel, LockModeType.PESSIMISTIC_FORCE_INCREMENT);
        return hotel;
    }

    /**
     * Like {@link #touch} but reloads the row after locking. For callers that read the hotel earlier in the
     * same persistence context (open-in-view) and hold no pending changes: the locked select alone keeps the
     * stale managed state, so a status change committed meanwhile would be missed.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Hotel touchCurrent(UUID hotelId) {
        Hotel hotel = accommodationTypes.lockHotel(hotelId);
        entityManager.refresh(hotel, LockModeType.PESSIMISTIC_WRITE);
        entityManager.lock(hotel, LockModeType.PESSIMISTIC_FORCE_INCREMENT);
        return hotel;
    }
}
