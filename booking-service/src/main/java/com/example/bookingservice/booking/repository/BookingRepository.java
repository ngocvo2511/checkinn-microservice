package com.example.bookingservice.booking.repository;

import java.util.UUID;
import com.example.bookingservice.booking.entity.Booking;
import com.example.bookingservice.booking.enums.BookingStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface BookingRepository extends JpaRepository<Booking, UUID> {
    @Query("SELECT b.id FROM Booking b WHERE b.paidReservationStatus = 'V1_PENDING' AND b.paidReservationNextAttemptAt <= ?1 ORDER BY b.paidReservationNextAttemptAt, b.id")
    List<UUID> findDuePaidReservations(LocalDateTime now, org.springframework.data.domain.Pageable page);
    @Query("SELECT b.id FROM Booking b WHERE b.onsiteReservationStatus = 'V1_PENDING' AND b.onsiteNextAttemptAt <= ?1 ORDER BY b.onsiteNextAttemptAt, b.id")
    List<UUID> findDueOnsite(LocalDateTime now, org.springframework.data.domain.Pageable page);
    java.util.Optional<Booking> findByIdempotencyKeyHash(String keyHash);
    java.util.Optional<Booking> findByOrderLegId(UUID orderLegId);

    @Query(value = "select cast(pg_advisory_xact_lock(hashtextextended(cast(?1 as text), 0)) as text)", nativeQuery = true)
    String lockCreationCommand(String keyHash);
    @Query("SELECT b.id FROM Booking b WHERE b.loyaltyStatus = 'PENDING' AND b.loyaltyNextAttemptAt <= ?1 ORDER BY b.loyaltyNextAttemptAt, b.id")
    List<UUID> findDueLoyalty(LocalDateTime now, org.springframework.data.domain.Pageable page);
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT b FROM Booking b WHERE b.id = ?1")
    java.util.Optional<Booking> findByIdForUpdate(UUID id);
    @Query("SELECT b.id FROM Booking b WHERE b.status = ?1")
    List<UUID> findIdsByStatus(BookingStatus status);
    @Query("""
            SELECT b.id FROM Booking b WHERE b.status IN (com.example.bookingservice.booking.enums.BookingStatus.PENDING,
                com.example.bookingservice.booking.enums.BookingStatus.PENDING_PAYMENT)
              AND b.onsiteReservationStatus IS NULL AND (b.paidAmount IS NULL OR b.paidAmount <= 0)
              AND b.holdExpiresAt < ?1 ORDER BY b.holdExpiresAt, b.id""")
    List<UUID> findExpiredHoldIds(LocalDateTime threshold, org.springframework.data.domain.Pageable page);
    @Query("""
            SELECT b.id FROM Booking b WHERE b.status = com.example.bookingservice.booking.enums.BookingStatus.CHECKED_IN
              AND b.onsiteReservationStatus IS NULL AND b.checkOutDate < ?1 ORDER BY b.checkOutDate, b.id""")
    List<UUID> findCheckOutDueIds(LocalDate today, org.springframework.data.domain.Pageable page);
    @Query("""
            SELECT b.id FROM Booking b WHERE b.status = com.example.bookingservice.booking.enums.BookingStatus.CONFIRMED
              AND b.onsiteReservationStatus IS NULL AND b.checkOutDate <= ?1 ORDER BY b.checkOutDate, b.id""")
    List<UUID> findNoShowDueIds(LocalDate today, org.springframework.data.domain.Pageable page);
    List<Booking> findByUserId(UUID userId);
    List<Booking> findByHotelId(UUID hotelId);
    List<Booking> findByStatus(BookingStatus status);
    List<Booking> findByCheckInDateBetween(LocalDate startDate, LocalDate endDate);

    @Query("""
    SELECT COUNT(b)
    FROM Booking b
    WHERE b.createdAt >= :startOfDay
      AND b.createdAt < :startOfNextDay
""")
    long countBookingsCreatedToday(
            @Param("startOfDay") LocalDateTime startOfDay,
            @Param("startOfNextDay") LocalDateTime startOfNextDay
    );

}
