package com.example.revenueservice.service;

import com.example.revenueservice.client.HotelGrpcClient;
import com.example.revenueservice.client.InternalHotelReportClient;
import com.example.revenueservice.dto.Coverage;
import com.example.revenueservice.exception.ReportReconciliationRequiredException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@EnabledIfEnvironmentVariable(named = "CHECKINN_RANGE_TEST", matches = "true")
class RevenueCashFlowsPlatformIntegrationTest {
    private static final LocalDate FROM = LocalDate.of(2027, 3, 1);
    private static final LocalDate TO = LocalDate.of(2027, 3, 31);

    private static final String BEFORE_REVIEW = "2027-02-01T00:00:00Z";
    private static final String REVIEWED = "2027-02-02T00:00:00Z";
    private static final String AFTER_REVIEW = "2027-02-03T00:00:00Z";

    private final HotelGrpcClient hotels = mock(HotelGrpcClient.class);
    private JdbcTemplate jdbc;
    private TransactionTemplate tx;
    private RevenueCashFlows flows;

    @BeforeEach void connect() {
        String url = System.getenv("CHECKINN_RANGE_DB_URL");
        assertThat(url).startsWith("jdbc:postgresql://127.0.0.1:").endsWith("/checkinn_revenue");
        var source = new DriverManagerDataSource(url, "checkinn_test", System.getenv("CHECKINN_RANGE_DB_PASSWORD"));
        jdbc = new JdbcTemplate(source);
        tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        flows = new RevenueCashFlows(jdbc, hotels, "Asia/Ho_Chi_Minh");
    }

    @Test void platformReadReportsUnsettledDataFromEverySource() {
        // Coverage is platform-wide, so the counts below only hold on an empty database.
        assertThat(flows.readPlatform(FROM, TO).coverage()).isEqualTo(new Coverage(true, 0, 0));

        UUID hotel = UUID.randomUUID(), other = UUID.randomUUID(), booking = UUID.randomUUID();

        rolledBack(t -> {
            movement(hotel, "2027-03-10T05:00:00Z", "CREDIT", 100);
            movement(hotel, "2027-03-11T05:00:00Z", "DEBIT", 40);
            movement(hotel, "2027-04-10T05:00:00Z", "CREDIT", 999);
            var read = flows.readPlatform(FROM, TO);
            assertThat(read.coverage()).isEqualTo(new Coverage(true, 0, 0));
            assertThat(read.payments()).extracting(p -> p.getPaymentStatus() + " " + p.getAmount().intValue())
                    .containsExactly("COMPLETED 100", "REFUNDED 40");
        });
        rolledBack(t -> {
            gap(UUID.randomUUID(), hotel);
            gap(UUID.randomUUID(), hotel);
            var read = flows.readPlatform(FROM, TO);
            assertThat(read.coverage()).isEqualTo(new Coverage(false, 2, 1));
            assertThat(read.payments()).isEmpty();
        });
        rolledBack(t -> {
            movement(hotel, "2027-03-10T05:00:00Z", "CREDIT", 100);
            legacyPayment(UUID.randomUUID(), hotel);
            legacyPayment(UUID.randomUUID(), other);
            var read = flows.readPlatform(FROM, TO);
            assertThat(read.coverage()).isEqualTo(new Coverage(false, 2, 2));
            assertThat(read.payments()).hasSize(1);
        });
        rolledBack(t -> {
            receipt("PAYMENT", "REVIEW_REQUIRED", UUID.randomUUID().toString(), hotel.toString());
            assertThat(flows.readPlatform(FROM, TO).coverage()).isEqualTo(new Coverage(false, 1, 1));
        });
        rolledBack(t -> {
            gap(booking, hotel);
            legacyPayment(booking, hotel);
            receipt("PAYMENT", "REVIEW_REQUIRED", booking.toString().toUpperCase(), hotel.toString().toUpperCase());
            assertThat(flows.readPlatform(FROM, TO).coverage()).isEqualTo(new Coverage(false, 1, 1));
        });
        rolledBack(t -> {
            receipt("PAYMENT", "REVIEW_REQUIRED", null, null);
            receipt("PAYMENT", "REVIEW_REQUIRED", null, null);
            assertThat(flows.readPlatform(FROM, TO).coverage()).isEqualTo(new Coverage(false, 2, 0));
        });
        rolledBack(t -> {
            receipt("PAYMENT", "REVIEW_REQUIRED", "", "");
            receipt("PAYMENT", "REVIEW_REQUIRED", "", "");
            assertThat(flows.readPlatform(FROM, TO).coverage()).isEqualTo(new Coverage(false, 2, 0));
        });
        rolledBack(t -> {
            gap(booking, hotel);
            receipt("PAYMENT", "REVIEW_REQUIRED", booking.toString(), other.toString());
            assertThat(flows.readPlatform(FROM, TO).coverage()).isEqualTo(new Coverage(false, 1, 2));
        });
        rolledBack(t -> {
            gap(booking, hotel);
            jdbc.update("UPDATE revenue_cashflow_gaps SET resolved_at=now(),resolved_by=?,resolution_evidence='synthetic'", UUID.randomUUID());
            receipt("PAYMENT", "IGNORED", UUID.randomUUID().toString(), hotel.toString());
            receipt("PAYMENT", "APPLIED", UUID.randomUUID().toString(), hotel.toString());
            receipt("BOOKING", "REVIEW_REQUIRED", UUID.randomUUID().toString(), hotel.toString());
            assertThat(flows.readPlatform(FROM, TO).coverage()).isEqualTo(new Coverage(true, 0, 0));
        });
        rolledBack(t -> {
            when(hotels.ownerHotels("owner")).thenReturn(List.of(new InternalHotelReportClient.OwnerHotel(hotel.toString(), "Own", null)));
            movement(hotel, "2027-03-10T05:00:00Z", "CREDIT", 100);
            gap(UUID.randomUUID(), other);
            legacyPayment(UUID.randomUUID(), other);
            receipt("PAYMENT", "REVIEW_REQUIRED", UUID.randomUUID().toString(), other.toString());
            assertThat(flows.readOwner("owner", FROM, TO)).hasSize(1);
            assertThat(flows.read(hotel.toString(), FROM, TO)).hasSize(1);
            assertThatThrownBy(() -> flows.read(other.toString(), FROM, TO)).isInstanceOf(ReportReconciliationRequiredException.class);
            assertThatThrownBy(() -> flows.read(null, FROM, TO)).isInstanceOf(ReportReconciliationRequiredException.class);
        });
    }

    @Test void oldPaymentWithAnOpenGapIsUnsettled() {
        oldPayment((booking, hotel) -> gap(booking, hotel), false);
    }

    @Test void oldPaymentWithoutAGapIsUnsettled() {
        oldPayment((booking, hotel) -> {}, false);
    }

    @Test void resolvedGapSettlesTheOldPayment() {
        oldPayment((booking, hotel) -> resolvedGap(booking, hotel), true);
    }

    @Test void resolvedGapOfAnotherHotelDoesNotSettle() {
        oldPayment((booking, hotel) -> resolvedGap(booking, UUID.randomUUID()), false);
    }

    @Test void paymentAppliedAfterTheReviewReopensTheOldPayment() {
        oldPayment((booking, hotel) -> {
            resolvedGap(booking, hotel);
            receiptAt("APPLIED", booking.toString(), hotel, AFTER_REVIEW);
        }, false);
        oldPayment((booking, hotel) -> {
            resolvedGap(booking, hotel);
            receiptAt("APPLIED", booking.toString().toUpperCase(), hotel, AFTER_REVIEW);
        }, false);
    }

    @Test void paymentAppliedBeforeTheReviewStaysSettled() {
        oldPayment((booking, hotel) -> {
            resolvedGap(booking, hotel);
            receiptAt("APPLIED", booking.toString(), hotel, BEFORE_REVIEW);
        }, true);
    }

    @Test void ignoredReceiptAfterTheReviewStaysSettled() {
        oldPayment((booking, hotel) -> {
            resolvedGap(booking, hotel);
            receiptAt("IGNORED", booking.toString(), hotel, AFTER_REVIEW);
        }, true);
    }

    @Test void bookingReceiptAfterTheReviewStaysSettled() {
        oldPayment((booking, hotel) -> {
            resolvedGap(booking, hotel);
            receipt("BOOKING", "APPLIED", booking.toString(), hotel.toString());
            jdbc.update("UPDATE revenue_event_receipts SET received_at=?::timestamptz WHERE booking_id=?", AFTER_REVIEW, booking.toString());
        }, true);
    }

    private void oldPayment(BiConsumer<UUID, UUID> review, boolean settled) {
        rolledBack(t -> {
            UUID booking = UUID.randomUUID(), hotel = UUID.randomUUID();
            when(hotels.ownerHotels("owner")).thenReturn(List.of(new InternalHotelReportClient.OwnerHotel(hotel.toString(), "Own", null)));
            movement(hotel, "2027-03-10T05:00:00Z", "CREDIT", 100);
            legacyPayment(booking, hotel);
            review.accept(booking, hotel);
            var coverage = flows.readPlatform(FROM, TO).coverage();
            if (settled) {
                assertThat(coverage).isEqualTo(new Coverage(true, 0, 0));
                assertThat(flows.read(hotel.toString(), FROM, TO)).hasSize(1);
                assertThat(flows.readOwner("owner", FROM, TO)).hasSize(1);
            } else {
                assertThat(coverage).isEqualTo(new Coverage(false, 1, 1));
                assertThatThrownBy(() -> flows.read(hotel.toString(), FROM, TO)).isInstanceOf(ReportReconciliationRequiredException.class);
                assertThatThrownBy(() -> flows.readOwner("owner", FROM, TO)).isInstanceOf(ReportReconciliationRequiredException.class);
            }
        });
    }

    private void resolvedGap(UUID booking, UUID hotel) {
        gap(booking, hotel);
        jdbc.update("UPDATE revenue_cashflow_gaps SET resolved_at=?::timestamptz,resolved_by=?,resolution_evidence='synthetic' WHERE booking_id=?",
                REVIEWED, UUID.randomUUID(), booking);
    }

    private void receiptAt(String disposition, String booking, UUID hotel, String receivedAt) {
        receipt("PAYMENT", disposition, booking, hotel.toString());
        jdbc.update("UPDATE revenue_event_receipts SET received_at=?::timestamptz WHERE booking_id=?", receivedAt, booking);
    }

    private void rolledBack(Consumer<Void> scenario) {
        tx.executeWithoutResult(status -> {
            status.setRollbackOnly();
            scenario.accept(null);
        });
    }

    private void movement(UUID hotel, String at, String kind, int amount) {
        jdbc.update("INSERT INTO revenue_cash_transactions(id,source_event_id,source_version,payment_id,kind,transaction_id,occurred_at,"
                        + "booking_id,customer_id,hotel_id,check_in_date,check_out_date,nights,rooms,amount,payment_method) "
                        + "VALUES (?,?,1,?,?,?,?::timestamptz,?,?,?,DATE '2027-03-10',DATE '2027-03-11',1,1,?,'VNPAY')",
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), kind, UUID.randomUUID().toString(), at,
                UUID.randomUUID(), UUID.randomUUID(), hotel, amount);
    }

    private void gap(UUID booking, UUID hotel) {
        jdbc.update("INSERT INTO revenue_cashflow_gaps(booking_id,hotel_id,reason) VALUES (?,?,'LEGACY_HISTORY_NOT_VERIFIED')", booking, hotel);
    }

    private void legacyPayment(UUID booking, UUID hotel) {
        jdbc.update("INSERT INTO payment_records(id,booking_id,customer_id,hotel_id,check_in_date,check_out_date,nights,rooms,amount,"
                        + "payment_status,payment_method,event_at,created_at) "
                        + "VALUES (?,?,?,?,DATE '2027-03-10',DATE '2027-03-11',1,1,10,'COMPLETED','VNPAY',now(),now())",
                UUID.randomUUID(), booking, UUID.randomUUID(), hotel);
    }

    private void receipt(String kind, String disposition, String booking, String hotel) {
        jdbc.update("INSERT INTO revenue_event_receipts(id,kind,booking_id,event_hash,disposition,reason,payload) "
                        + "VALUES (?,?,?,?,?,'SYNTHETIC',jsonb_build_object('hotelId',?::text))",
                UUID.randomUUID(), kind, booking, UUID.randomUUID().toString(), disposition, hotel);
    }
}
