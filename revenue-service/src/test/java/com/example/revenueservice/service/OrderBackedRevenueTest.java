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

    /** Stands in for revenue_cash_transactions: unique (payment_id, kind) and ON CONFLICT DO NOTHING. */
    private final List<Map<String, Object>> cashRows = new ArrayList<>();

    private CashTransactionWriter storingWriter() {
        when(jdbc.update(contains("INSERT INTO revenue_cash_transactions"), any(Object[].class))).thenAnswer(call -> {
            Object[] v = (Object[]) call.getRawArguments()[1];
            boolean exists = cashRows.stream().anyMatch(r -> r.get("payment_id").equals(v[3]) && r.get("kind").equals(v[4]));
            if (exists) return 0;
            var row = new HashMap<String, Object>();
            row.put("payment_id", v[3]); row.put("kind", v[4]); row.put("transaction_id", v[5]);
            row.put("occurred_at", java.sql.Timestamp.from(((OffsetDateTime) v[6]).toInstant()));
            row.put("booking_id", v[7]); row.put("customer_id", v[8]); row.put("hotel_id", v[9]); row.put("room_type_id", v[10]);
            row.put("check_in_date", java.sql.Date.valueOf((LocalDate) v[11])); row.put("check_out_date", java.sql.Date.valueOf((LocalDate) v[12]));
            row.put("nights", v[13]); row.put("rooms", v[14]); row.put("amount", v[15]); row.put("payment_method", v[16]); row.put("execution_mode", v[17]);
            cashRows.add(row);
            return 1;
        });
        when(jdbc.queryForList(contains("kind=?"), any(UUID.class), anyString())).thenAnswer(call -> cashRows.stream()
                .filter(r -> r.get("payment_id").equals(call.getArgument(1)) && r.get("kind").equals(call.getArgument(2))).toList());
        when(jdbc.queryForList(contains("kind<>?"), any(UUID.class), anyString())).thenAnswer(call -> cashRows.stream()
                .filter(r -> r.get("payment_id").equals(call.getArgument(1)) && !r.get("kind").equals(call.getArgument(2))).toList());
        return new CashTransactionWriter(jdbc);
    }

    private PaymentEvent orderLegCash(String status, String transactionId, Instant at, long version) {
        return new PaymentEvent(wire("order-booking"), wire("guest"), wire("hotel"), null, wire("room"), null, wire("guest"), null, null,
                in, in.plusDays(3), 3, 1, 2, new BigDecimal("588000"), status, "ORDER",
                null, LocalDateTime.ofInstant(at, ZoneOffset.UTC), version, UUID.nameUUIDFromBytes((status + version).getBytes()),
                wire("order-leg-payment"), transactionId, at);
    }

    private BigDecimal net() {
        return cashRows.stream().map(r -> "CREDIT".equals(r.get("kind")) ? (BigDecimal) r.get("amount") : ((BigDecimal) r.get("amount")).negate())
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    @Test void orderLegCreditIsCountedOnceAndItsRefundDebitCancelsIt() {
        var writer = storingWriter();
        var credit = orderLegCash("COMPLETED", "order-leg:" + wire("order-booking"), Instant.parse("2027-01-01T05:00:00Z"), 3L);
        var debit = orderLegCash("REFUNDED", "order-leg-refund:" + wire("order-booking"), Instant.parse("2027-01-05T05:00:00Z"), 5L);

        assertThat(writer.record(credit)).isEqualTo(CashTransactionWriter.Outcome.RECORDED);
        assertThat(writer.record(credit)).isEqualTo(CashTransactionWriter.Outcome.RECORDED);
        assertThat(cashRows).hasSize(1);
        assertThat(net()).isEqualByComparingTo("588000");
        assertThat(cashRows.getFirst()).containsEntry("payment_method", "ORDER").containsEntry("kind", "CREDIT");

        assertThat(writer.record(debit)).isEqualTo(CashTransactionWriter.Outcome.RECORDED);
        assertThat(writer.record(debit)).isEqualTo(CashTransactionWriter.Outcome.RECORDED);
        assertThat(cashRows).hasSize(2);
        assertThat(net()).isEqualByComparingTo("0");
    }

    @Test void orderLegCashArrivingUnderAnotherIdentityIsHeldForReview() {
        var writer = storingWriter();
        writer.record(orderLegCash("COMPLETED", "order-leg:" + wire("order-booking"), Instant.parse("2027-01-01T05:00:00Z"), 3L));
        var moved = orderLegCash("COMPLETED", "order-leg:" + wire("order-booking"), Instant.parse("2027-01-02T05:00:00Z"), 4L);
        assertThat(writer.record(moved)).isEqualTo(CashTransactionWriter.Outcome.TRANSACTION_CONFLICT);
        assertThat(cashRows).hasSize(1);
    }

    @Test void orderLegRoutingKeysReachTheRevenueQueueButNotThePaymentEmailQueue() {
        var exchange = new org.springframework.amqp.core.TopicExchange("hotel.events");
        var revenueKey = new com.example.revenueservice.config.RabbitConfig()
                .paymentBinding(new org.springframework.amqp.core.Queue("revenue.payment.queue"), exchange).getRoutingKey();
        for (String key : List.of("payment.order_leg_completed", "payment.order_leg_refunded")) {
            assertThat(topicMatches(revenueKey, key)).as(key).isTrue();
            assertThat(topicMatches("payment.completed", key)).as(key).isFalse();
        }
    }

    private static boolean topicMatches(String binding, String key) {
        String[] b = binding.split("\\."), k = key.split("\\.");
        if (binding.contains("#")) throw new IllegalArgumentException("only * bindings are modelled");
        if (b.length != k.length) return false;
        for (int i = 0; i < b.length; i++) if (!b[i].equals("*") && !b[i].equals(k[i])) return false;
        return true;
    }
}
