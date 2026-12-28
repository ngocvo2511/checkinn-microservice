package com.example.bookingservice.booking.service;
import static com.example.bookingservice.contract.TestIds.*;

import com.example.bookingservice.booking.entity.Booking;
import com.example.bookingservice.booking.enums.BookingStatus;
import com.example.bookingservice.booking.repository.BookingRepository;
import com.example.bookingservice.messaging.HotelEventPublisher;
import com.example.bookingservice.messaging.event.BookingStatusEvent;
import com.example.bookingservice.payment.entity.Payment;
import com.example.bookingservice.payment.enums.PaymentMethod;
import com.example.bookingservice.payment.enums.PaymentStatus;
import com.example.bookingservice.payment.repository.PaymentRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Pageable;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class BookingScheduledTaskTest {
    // 01:00 on 5 June in Vietnam while it is still 4 June in UTC.
    private static final Instant NOW = Instant.parse("2026-06-04T18:00:00Z");
    private static final LocalDate VN_TODAY = LocalDate.of(2026, 6, 5);

    private BookingRepository bookingRepository;
    private PaymentRepository paymentRepository;
    private HotelEventPublisher events;
    private AtomicInteger transactions;
    private BookingScheduledTask bookingScheduledTask;

    @BeforeEach
    void setUp() {
        bookingRepository = mock(BookingRepository.class);
        paymentRepository = mock(PaymentRepository.class);
        events = mock(HotelEventPublisher.class);
        transactions = new AtomicInteger();
        bookingScheduledTask = task(500);
        when(bookingRepository.save(any(Booking.class))).thenAnswer(invocation -> invocation.getArgument(0));
    }

    private BookingScheduledTask task(int batchSize) {
        TransactionOperations perBooking = new TransactionOperations() {
            @Override public <T> T execute(TransactionCallback<T> action) {
                transactions.incrementAndGet();
                return action.doInTransaction(null);
            }
        };
        return new BookingScheduledTask(bookingRepository, paymentRepository, events, Clock.fixed(NOW, ZoneOffset.UTC), perBooking, batchSize);
    }

    private Booking stored(String name, BookingStatus status, LocalDate checkIn, LocalDate checkOut) {
        Booking booking = Booking.builder().id(id(name)).hotelId(id("hotel")).status(status).paidAmount(BigDecimal.ZERO)
                .checkInDate(checkIn).checkOutDate(checkOut).build();
        when(bookingRepository.findByIdForUpdate(id(name))).thenReturn(Optional.of(booking));
        return booking;
    }

    @Test void calendarJobsUseVietnamDateNotUtc() {
        Booking neverArrived = stored("never-arrived", BookingStatus.CONFIRMED, VN_TODAY.minusDays(1), VN_TODAY);
        when(bookingRepository.findNoShowDueIds(eq(VN_TODAY), any(Pageable.class))).thenReturn(List.of(id("never-arrived")));
        Booking departedYesterday = stored("left-4-june", BookingStatus.CHECKED_IN, VN_TODAY.minusDays(2), VN_TODAY.minusDays(1));
        when(bookingRepository.findCheckOutDueIds(eq(VN_TODAY), any(Pageable.class))).thenReturn(List.of(id("left-4-june")));

        bookingScheduledTask.processNoShow();
        bookingScheduledTask.processAutoCheckOut();

        assertThat(neverArrived.getStatus()).isEqualTo(BookingStatus.NO_SHOW);
        assertThat(departedYesterday.getStatus()).isEqualTo(BookingStatus.CHECKED_OUT);
    }

    @Test void confirmedBookingOnItsArrivalDateStaysConfirmed() {
        Booking arrivingToday = stored("arriving", BookingStatus.CONFIRMED, VN_TODAY, VN_TODAY.plusDays(1));
        when(bookingRepository.findNoShowDueIds(eq(VN_TODAY), any(Pageable.class))).thenReturn(List.of(id("arriving")));
        when(bookingRepository.findCheckOutDueIds(eq(VN_TODAY), any(Pageable.class))).thenReturn(List.of(id("arriving")));

        bookingScheduledTask.processNoShow();
        bookingScheduledTask.processAutoCheckOut();

        assertThat(arrivingToday.getStatus()).isEqualTo(BookingStatus.CONFIRMED);
        verify(bookingRepository, never()).save(any());
    }

    @Test void missedArrivalStaysConfirmedUntilTheDepartureDate() {
        Booking late = stored("late", BookingStatus.CONFIRMED, VN_TODAY.minusDays(3), VN_TODAY.plusDays(1));
        when(bookingRepository.findNoShowDueIds(eq(VN_TODAY), any(Pageable.class))).thenReturn(List.of(id("late")));

        bookingScheduledTask.processNoShow();

        assertThat(late.getStatus()).isEqualTo(BookingStatus.CONFIRMED);
        verify(bookingRepository, never()).save(any());
    }

    @Test void confirmedBookingAfterDepartureIsNeverCheckedOut() {
        Booking neverArrived = stored("never-arrived", BookingStatus.CONFIRMED, VN_TODAY.minusDays(3), VN_TODAY.minusDays(1));
        when(bookingRepository.findCheckOutDueIds(eq(VN_TODAY), any(Pageable.class))).thenReturn(List.of(id("never-arrived")));

        bookingScheduledTask.processAutoCheckOut();

        assertThat(neverArrived.getStatus()).isEqualTo(BookingStatus.CONFIRMED);
        verify(bookingRepository, never()).save(any());
    }

    @Test void checkedInBookingOnDepartureDateIsNotCheckedOutYet() {
        Booking leavingToday = stored("leaving", BookingStatus.CHECKED_IN, VN_TODAY.minusDays(1), VN_TODAY);
        when(bookingRepository.findCheckOutDueIds(eq(VN_TODAY), any(Pageable.class))).thenReturn(List.of(id("leaving")));

        bookingScheduledTask.processAutoCheckOut();

        assertThat(leavingToday.getStatus()).isEqualTo(BookingStatus.CHECKED_IN);
    }

    @Test void oneFailingBookingDoesNotStopTheOthersAndStaysDue() {
        Booking first = stored("first", BookingStatus.CONFIRMED, VN_TODAY.minusDays(1), VN_TODAY);
        Booking failing = Booking.builder().id(id("failing")).status(BookingStatus.CONFIRMED)
                .checkInDate(VN_TODAY.minusDays(1)).checkOutDate(VN_TODAY).build();
        when(bookingRepository.findByIdForUpdate(id("failing")))
                .thenThrow(new org.springframework.dao.PessimisticLockingFailureException("lock timeout"))
                .thenReturn(Optional.of(failing));
        Booking last = stored("last", BookingStatus.CONFIRMED, VN_TODAY.minusDays(1), VN_TODAY);
        when(bookingRepository.findNoShowDueIds(eq(VN_TODAY), any(Pageable.class)))
                .thenReturn(List.of(id("first"), id("failing"), id("last")))
                .thenReturn(List.of(id("failing")));

        bookingScheduledTask.processNoShow();

        assertThat(first.getStatus()).isEqualTo(BookingStatus.NO_SHOW);
        assertThat(last.getStatus()).isEqualTo(BookingStatus.NO_SHOW);
        assertThat(failing.getStatus()).isEqualTo(BookingStatus.CONFIRMED);
        assertThat(transactions.get()).isEqualTo(3);

        bookingScheduledTask.processNoShow();

        assertThat(failing.getStatus()).isEqualTo(BookingStatus.NO_SHOW);
    }

    @Test void batchSizeCapsEachRun() {
        when(bookingRepository.findNoShowDueIds(eq(VN_TODAY), any(Pageable.class))).thenReturn(List.of());
        task(25).processNoShow();
        ArgumentCaptor<Pageable> page = ArgumentCaptor.forClass(Pageable.class);
        verify(bookingRepository).findNoShowDueIds(eq(VN_TODAY), page.capture());
        assertThat(page.getValue().getPageSize()).isEqualTo(25);
    }

    @Test void backlogLargerThanOneBatchDrainsInTheSameRun() {
        Booking a = stored("a", BookingStatus.CONFIRMED, VN_TODAY.minusDays(1), VN_TODAY);
        Booking b = stored("b", BookingStatus.CONFIRMED, VN_TODAY.minusDays(1), VN_TODAY);
        Booking c = stored("c", BookingStatus.CONFIRMED, VN_TODAY.minusDays(1), VN_TODAY);
        when(bookingRepository.findNoShowDueIds(eq(VN_TODAY), any(Pageable.class)))
                .thenReturn(List.of(id("a"), id("b")))
                .thenReturn(List.of(id("c")));

        task(2).processNoShow();

        assertThat(List.of(a.getStatus(), b.getStatus(), c.getStatus())).containsOnly(BookingStatus.NO_SHOW);
        verify(bookingRepository, org.mockito.Mockito.times(2)).findNoShowDueIds(eq(VN_TODAY), any(Pageable.class));
    }

    @Test void fullPageWithoutProgressStopsTheRun() {
        when(bookingRepository.findByIdForUpdate(any())).thenThrow(new org.springframework.dao.PessimisticLockingFailureException("lock timeout"));
        when(bookingRepository.findCheckOutDueIds(eq(VN_TODAY), any(Pageable.class))).thenReturn(List.of(id("x"), id("y")));

        task(2).processAutoCheckOut();

        verify(bookingRepository, org.mockito.Mockito.times(1)).findCheckOutDueIds(eq(VN_TODAY), any(Pageable.class));
        assertThat(transactions.get()).isEqualTo(2);
    }

    @Test void statusEventIsStampedInVietnamLocalTime() {
        stored("no-show", BookingStatus.CONFIRMED, VN_TODAY.minusDays(1), VN_TODAY);
        when(bookingRepository.findNoShowDueIds(eq(VN_TODAY), any(Pageable.class))).thenReturn(List.of(id("no-show")));
        bookingScheduledTask.processNoShow();
        ArgumentCaptor<BookingStatusEvent> event = ArgumentCaptor.forClass(BookingStatusEvent.class);
        verify(events).publishBookingStatus(event.capture());
        assertThat(event.getValue().getEventAt()).isEqualTo(LocalDateTime.of(2026, 6, 5, 1, 0));
    }

    @Test void onsiteUnknownConfirmationMustNotExpireAsAnUnpaidHold() {
        var booking = Booking.builder().id(id("onsite")).status(BookingStatus.PENDING_PAYMENT).paidAmount(BigDecimal.ZERO)
                .holdExpiresAt(holdThreshold().minusHours(1)).onsiteReservationStatus("V1_PENDING").build();
        when(bookingRepository.findExpiredHoldIds(any(), any(Pageable.class))).thenReturn(List.of(id("onsite")));
        when(bookingRepository.findByIdForUpdate(id("onsite"))).thenReturn(Optional.of(booking));
        bookingScheduledTask.processExpiredPaymentHolds();
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.PENDING_PAYMENT);
        verifyNoInteractions(paymentRepository);
    }

    @Test void onsiteConfirmedBookingCannotBecomeNoShowOrCheckedOutByCalendar() {
        var booking = Booking.builder().id(id("onsite")).status(BookingStatus.CONFIRMED).paidAmount(BigDecimal.ZERO)
                .checkInDate(VN_TODAY.minusDays(3)).checkOutDate(VN_TODAY.minusDays(2))
                .onsiteReservationStatus("V1_CONFIRMED").build();
        when(bookingRepository.findNoShowDueIds(any(), any(Pageable.class))).thenReturn(List.of(id("onsite")));
        when(bookingRepository.findCheckOutDueIds(any(), any(Pageable.class))).thenReturn(List.of(id("onsite")));
        when(bookingRepository.findByIdForUpdate(id("onsite"))).thenReturn(Optional.of(booking));
        bookingScheduledTask.processAutoCheckOut();
        bookingScheduledTask.processNoShow();
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.CONFIRMED);
        verify(bookingRepository, never()).save(any());
    }

    private static LocalDateTime holdThreshold() {
        return LocalDateTime.ofInstant(NOW, ZoneId.systemDefault());
    }

    @Test void expiredHoldThresholdUsesTheZoneHoldsAreWrittenIn() {
        when(bookingRepository.findExpiredHoldIds(any(), any(Pageable.class))).thenReturn(List.of());
        bookingScheduledTask.processExpiredPaymentHolds();
        verify(bookingRepository).findExpiredHoldIds(eq(holdThreshold()), any(Pageable.class));
    }

    @Test
    void processExpiredPaymentHoldsCancelsExpiredBookingAndActivePayment() {
        Booking expiredBooking = Booking.builder()
                .id(id("booking-1"))
                .userId(id("user-1"))
                .hotelId(id("hotel-1"))
                .hotelName("Tripto Hotel")
                .checkInDate(VN_TODAY.plusDays(1))
                .checkOutDate(VN_TODAY.plusDays(2))
                .adults(2)
                .children(0)
                .status(BookingStatus.PENDING_PAYMENT)
                .totalAmount(BigDecimal.valueOf(1_000_000))
                .paidAmount(BigDecimal.ZERO)
                .contactName("Test User")
                .contactEmail("test@example.com")
                .contactPhone("0900000000")
                .holdId(id("hold-1"))
                .holdExpiresAt(holdThreshold().minusMinutes(1))
                .build();

        Payment activePayment = Payment.builder()
                .id(id("payment-1"))
                .bookingId(id("booking-1"))
                .amount(BigDecimal.valueOf(1_000_000))
                .method(PaymentMethod.VNPAY)
                .status(PaymentStatus.PENDING)
                .build();

        when(bookingRepository.findExpiredHoldIds(any(), any(Pageable.class))).thenReturn(List.of(id("booking-1")));
        when(bookingRepository.findByIdForUpdate(id("booking-1"))).thenReturn(Optional.of(expiredBooking));
        when(paymentRepository.findFirstByBookingIdOrderByCreatedAtDesc(id("booking-1"))).thenReturn(Optional.of(activePayment));
        when(paymentRepository.save(any(Payment.class))).thenAnswer(invocation -> invocation.getArgument(0));

        bookingScheduledTask.processExpiredPaymentHolds();

        assertThat(expiredBooking.getStatus()).isEqualTo(BookingStatus.CANCELLED);
        assertThat(activePayment.getStatus()).isEqualTo(PaymentStatus.CANCELLED);
        verify(bookingRepository).save(expiredBooking);
        verify(paymentRepository).save(activePayment);
    }

    @Test void receivedMoneyAwaitingInventoryReconciliationIsNotAutoCancelled() {
        Booking booking = Booking.builder().id(id("booking-1")).status(BookingStatus.PENDING_PAYMENT)
                .paidAmount(BigDecimal.TEN).holdExpiresAt(holdThreshold().minusHours(1)).build();
        when(bookingRepository.findExpiredHoldIds(any(), any(Pageable.class))).thenReturn(List.of(id("booking-1")));
        when(bookingRepository.findByIdForUpdate(id("booking-1"))).thenReturn(Optional.of(booking));
        bookingScheduledTask.processExpiredPaymentHolds();
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.PENDING_PAYMENT);
        verifyNoInteractions(paymentRepository);
        verify(bookingRepository, never()).save(any());
    }

    @Test void bookingConfirmedWhileSchedulerWaitsForLockIsNotCancelled() {
        Booking booking = Booking.builder().id(id("booking-1")).status(BookingStatus.CONFIRMED)
                .paidAmount(BigDecimal.TEN).holdExpiresAt(holdThreshold().minusHours(1)).build();
        when(bookingRepository.findExpiredHoldIds(any(), any(Pageable.class))).thenReturn(List.of(id("booking-1")));
        when(bookingRepository.findByIdForUpdate(id("booking-1"))).thenReturn(Optional.of(booking));

        bookingScheduledTask.processExpiredPaymentHolds();

        assertThat(booking.getStatus()).isEqualTo(BookingStatus.CONFIRMED);
        verifyNoInteractions(paymentRepository);
        verify(bookingRepository, never()).save(any());
        verify(bookingRepository, never()).findByStatus(any());
    }

    @Test void cancelledBookingIsNotOverwrittenByAutomaticCheckout() {
        Booking booking = stored("booking-1", BookingStatus.CANCELLED, VN_TODAY.minusDays(2), VN_TODAY.minusDays(1));
        when(bookingRepository.findCheckOutDueIds(any(), any(Pageable.class))).thenReturn(List.of(id("booking-1")));

        bookingScheduledTask.processAutoCheckOut();

        assertThat(booking.getStatus()).isEqualTo(BookingStatus.CANCELLED);
        verify(bookingRepository, never()).save(any());
    }
}
