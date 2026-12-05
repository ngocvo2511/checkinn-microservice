package com.example.bookingservice.leg;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface LegPendingHoldRepository extends JpaRepository<LegPendingHold, UUID> {

    @Query("SELECT p.holdId FROM LegPendingHold p WHERE p.bookingId = ?1")
    List<UUID> findHoldIds(UUID bookingId);

    @Modifying
    @Query("DELETE FROM LegPendingHold p WHERE p.bookingId = ?1")
    int deleteByBooking(UUID bookingId);
}
