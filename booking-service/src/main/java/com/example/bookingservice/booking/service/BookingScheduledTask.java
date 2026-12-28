package com.example.bookingservice.booking.service;

import com.example.bookingservice.booking.entity.Booking;
import com.example.bookingservice.booking.enums.BookingStatus;
import com.example.bookingservice.booking.repository.BookingRepository;
import com.example.bookingservice.messaging.BookingStatusSnapshots;
import com.example.bookingservice.messaging.HotelEventPublisher;
import com.example.bookingservice.payment.enums.PaymentStatus;
import com.example.bookingservice.payment.repository.PaymentRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Calendar-driven booking transitions. Each job selects due ids without locks, then handles every booking in its own
 * transaction under the row lock, so one failure neither rolls back nor blocks the others and stays due for the next run.
 */
@Slf4j
@Service
public class BookingScheduledTask {

    private final BookingRepository bookingRepository;
    private final PaymentRepository paymentRepository;
    private final HotelEventPublisher events;
    private final Clock clock;
    private final TransactionOperations perBooking;
    private final int batchSize;

    @Autowired
    public BookingScheduledTask(BookingRepository bookingRepository, PaymentRepository paymentRepository,
                                HotelEventPublisher events, Clock clock, PlatformTransactionManager transactionManager,
                                @Value("${booking.scheduler.batch-size:500}") int batchSize) {
        this(bookingRepository, paymentRepository, events, clock, requiresNew(transactionManager), batchSize);
    }

    BookingScheduledTask(BookingRepository bookingRepository, PaymentRepository paymentRepository, HotelEventPublisher events,
                         Clock clock, TransactionOperations perBooking, int batchSize) {
        if (batchSize < 1) throw new IllegalArgumentException("booking.scheduler.batch-size must be positive");
        this.bookingRepository = bookingRepository;
        this.paymentRepository = paymentRepository;
        this.events = events;
        this.clock = clock;
        this.perBooking = perBooking;
        this.batchSize = batchSize;
    }

    private static TransactionTemplate requiresNew(PlatformTransactionManager transactionManager) {
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return template;
    }

    /**
     * Cancels PENDING / PENDING_PAYMENT bookings whose hold has expired. The VNPay window is bounded by the hold
     * created at booking time; choosing VNPay does not extend it.
     */
    @Scheduled(cron = "0 */5 * * * *", zone = CancellationPolicy.ZONE_ID)
    public void processExpiredPaymentHolds() {
        // holdExpiresAt is written as JVM-default-zone local time (see HotelLegService), so compare in that zone.
        LocalDateTime threshold = LocalDateTime.now(clock.withZone(ZoneId.systemDefault()));
        int cancelled = drain("expired-hold", page -> bookingRepository.findExpiredHoldIds(threshold, page),
                booking -> cancelExpiredHold(booking, threshold));
        if (cancelled > 0) log.info("Processed {} expired holds", cancelled);
    }

    private boolean cancelExpiredHold(Booking booking, LocalDateTime threshold) {
        if (booking.getOnsiteReservationStatus() != null) return false;
        if ((booking.getStatus() != BookingStatus.PENDING && booking.getStatus() != BookingStatus.PENDING_PAYMENT)
                || (booking.getPaidAmount() != null && booking.getPaidAmount().signum() > 0)) return false;
        if (booking.getHoldExpiresAt() == null || !booking.getHoldExpiresAt().isBefore(threshold)) return false;

        booking.setStatus(BookingStatus.CANCELLED);
        bookingRepository.save(booking);
        events.publishBookingStatus(BookingStatusSnapshots.from(booking, clock));

        paymentRepository.findFirstByBookingIdOrderByCreatedAtDesc(booking.getId()).ifPresent(payment -> {
            if (payment.getStatus() == PaymentStatus.PENDING || payment.getStatus() == PaymentStatus.ONSITE_PENDING) {
                payment.setStatus(PaymentStatus.CANCELLED);
                paymentRepository.save(payment);
                log.info("Cancelled payment {} for expired booking {}", payment.getId(), booking.getId());
            }
        });
        log.info("Cancelled expired hold for booking: {} (holdExpiresAt: {})", booking.getId(), booking.getHoldExpiresAt());
        return true;
    }

    /** Checks out CHECKED_IN bookings whose departure date has passed. CONFIRMED stays are never checked out. */
    @Scheduled(cron = "0 0 0 * * *", zone = CancellationPolicy.ZONE_ID)
    public void processAutoCheckOut() {
        LocalDate today = today();
        int checkedOut = drain("auto-check-out", page -> bookingRepository.findCheckOutDueIds(today, page), booking -> {
            if (booking.getOnsiteReservationStatus() != null || booking.getStatus() != BookingStatus.CHECKED_IN
                    || booking.getCheckOutDate() == null || !booking.getCheckOutDate().isBefore(today)) return false;
            return transition(booking, BookingStatus.CHECKED_OUT);
        });
        if (checkedOut > 0) log.info("Processed {} auto check-outs", checkedOut);
    }

    /**
     * Marks NO_SHOW for CONFIRMED bookings from their departure date on. Until then the host can still record a late or
     * forgotten check-in, which NO_SHOW would rule out for good; the host may mark a no-show earlier.
     */
    @Scheduled(cron = "0 0 2 * * *", zone = CancellationPolicy.ZONE_ID)
    public void processNoShow() {
        LocalDate today = today();
        int noShows = drain("no-show", page -> bookingRepository.findNoShowDueIds(today, page), booking -> {
            if (booking.getOnsiteReservationStatus() != null || booking.getStatus() != BookingStatus.CONFIRMED
                    || booking.getCheckOutDate() == null || booking.getCheckOutDate().isAfter(today)) return false;
            return transition(booking, BookingStatus.NO_SHOW);
        });
        if (noShows > 0) log.info("Processed {} no-show bookings", noShows);
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(CancellationPolicy.ZONE));
    }

    private boolean transition(Booking booking, BookingStatus status) {
        booking.setStatus(status);
        bookingRepository.save(booking);
        events.publishBookingStatus(BookingStatusSnapshots.from(booking, clock));
        log.info("Scheduler moved booking {} to {}", booking.getId(), status);
        return true;
    }

    /**
     * Processed rows leave the due query, so page 0 is re-read until a short page. A page with no progress means only
     * failing rows remain at its head; they wait for the next run instead of being retried in a loop.
     */
    private int drain(String job, Function<Pageable, List<UUID>> due, Predicate<Booking> apply) {
        int total = 0;
        while (true) {
            List<UUID> ids = due.apply(PageRequest.of(0, batchSize));
            int changed = run(job, ids, apply);
            total += changed;
            if (ids.size() < batchSize || changed == 0) return total;
        }
    }

    private int run(String job, List<UUID> ids, Predicate<Booking> apply) {
        int changed = 0;
        for (UUID id : ids) {
            try {
                Boolean done = perBooking.execute(status -> bookingRepository.findByIdForUpdate(id).map(apply::test).orElse(false));
                if (Boolean.TRUE.equals(done)) changed++;
            } catch (RuntimeException ex) {
                log.error("Scheduled job {} failed for booking {}; it stays due for the next run", job, id, ex);
            }
        }
        return changed;
    }
}
