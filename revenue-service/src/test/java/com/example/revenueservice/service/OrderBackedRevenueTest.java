package com.example.revenueservice.service;
import static com.example.revenueservice.contract.TestIds.*;

import com.example.revenueservice.messaging.event.BookingStatusEvent;
import com.example.revenueservice.messaging.event.PaymentEvent;
import com.example.revenueservice.repository.BookingStatusRecordRepository;
import com.example.revenueservice.repository.PaymentRecordRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * An ORDER_BACKED hotel booking has no Payment row, so revenue only sees its CONFIRMED status event
 * (which carries no amount) and must not turn that into cash. Cash arrives only as a payment.* event.
 */
class OrderBackedRevenueTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final LocalDate in = LocalDate.of(2027, 1, 10);

    @Test void orderBackedConfirmedStatusEventIsProjectedWithoutCreatingCash() {
        var bookings = mock(BookingStatusRecordRepository.class);
        when(bookings.findByBookingId(any())).thenReturn(Optional.empty());
        when(bookings.save(any())).thenAnswer(i -> i.getArgument(0));
        var service = new EventIngestionService(mock(PaymentRecordRepository.class), bookings, jdbc,
                new com.fasterxml.jackson.databind.ObjectMapper().findAndRegisterModules(), new CashTransactionWriter(jdbc));

        service.saveBookingStatusEvent(new BookingStatusEvent(wire("order-booking"), wire("hotel"), wire("room"), in, in.plusDays(3),
                3, 1, "CONFIRMED", LocalDateTime.of(2027, 1, 1, 12, 0), 2L, UUID.randomUUID()));

        verify(bookings).save(any());
        verify(jdbc, never()).update(contains("revenue_cash_transactions"), any(Object[].class));
    }

    @Test void orderBackedPaymentEventIsRecordedOnceWithTheAllocatedAmount() {
        var event = new PaymentEvent(wire("order-booking"), wire("guest"), wire("hotel"), null, wire("room"), null, null, null, null,
                in, in.plusDays(3), 3, 1, 2, new BigDecimal("588000"), "COMPLETED", "ORDER",
                LocalDateTime.of(2027, 1, 1, 12, 0), LocalDateTime.of(2027, 1, 1, 12, 0), 2L, UUID.randomUUID(),
                wire("order-payment"), "order-leg:" + wire("order-booking"), Instant.parse("2027-01-01T05:00:00Z"));
        when(jdbc.queryForList(contains("kind<>?"), any(UUID.class), anyString())).thenReturn(List.of());
        var stored = new HashMap<String, Object>();
        stored.put("booking_id", id("order-booking")); stored.put("customer_id", id("guest")); stored.put("hotel_id", id("hotel"));
        stored.put("room_type_id", id("room")); stored.put("check_in_date", java.sql.Date.valueOf(in));
        stored.put("check_out_date", java.sql.Date.valueOf(in.plusDays(3))); stored.put("nights", 3); stored.put("rooms", 1);
        stored.put("amount", new BigDecimal("588000")); stored.put("payment_method", "ORDER"); stored.put("execution_mode", null);
        stored.put("transaction_id", event.transactionId());
        stored.put("occurred_at", java.sql.Timestamp.from(event.transactionAt()));
        when(jdbc.queryForList(contains("kind=?"), any(UUID.class), anyString())).thenReturn(List.of(stored));
        var writer = new CashTransactionWriter(jdbc);

        assertThat(writer.record(event)).isEqualTo(CashTransactionWriter.Outcome.RECORDED);
        assertThat(writer.record(event)).isEqualTo(CashTransactionWriter.Outcome.RECORDED);

        var args = ArgumentCaptor.forClass(Object.class);
        verify(jdbc, times(2)).update(contains("INSERT INTO revenue_cash_transactions"), args.capture(), args.capture(), args.capture(),
                args.capture(), args.capture(), args.capture(), args.capture(), args.capture(), args.capture(), args.capture(), args.capture(),
                args.capture(), args.capture(), args.capture(), args.capture(), args.capture(), args.capture(), args.capture());
        assertThat(args.getAllValues()).contains(new BigDecimal("588000"));
        // ON CONFLICT DO NOTHING plus the single-row check is what makes redelivery count once.
        verify(jdbc, times(2)).queryForList(contains("kind=?"), any(UUID.class), anyString());
    }
}
