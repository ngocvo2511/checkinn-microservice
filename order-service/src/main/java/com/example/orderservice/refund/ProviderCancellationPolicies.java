package com.example.orderservice.refund;

import com.example.orderservice.domain.OrderLeg;
import com.example.orderservice.saga.LegSchedule;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;

/**
 * What a provider would refund on a guest Cancel under the policy captured at hold time. The providers expose no
 * quote RPC, so these rules mirror their code-defined policies (booking-service {@code CancellationPolicy},
 * transport-service and tour-service {@code CancellationPolicy}) and must change in step with them. A policy not
 * listed here is treated as not cancellable rather than guessed.
 */
public final class ProviderCancellationPolicies {

    public enum Refusal { SERVICE_STARTED, NOT_CANCELLABLE }

    public record Estimate(Refusal refusal, long refundable) {
        static Estimate refused(Refusal refusal) {
            return new Estimate(refusal, 0);
        }

        static Estimate refund(long amount) {
            return new Estimate(null, Math.max(0, amount));
        }

        public boolean cancellable() {
            return refusal == null;
        }
    }

    private static final LocalTime HOTEL_CHECK_IN = LocalTime.of(14, 0);

    private ProviderCancellationPolicies() {
    }

    /** {@code paidAmount} is the leg's net allocation, which booking-service stores as the paid amount of the booking. */
    public static Estimate guestCancel(OrderLeg leg, long paidAmount, Instant now) {
        Instant start = leg.getServiceStartsAt();
        if (start == null || leg.getPolicyCode() == null || leg.getPolicyVersion() == null) {
            return Estimate.refused(Refusal.NOT_CANCELLABLE);
        }
        if (!now.isBefore(start)) return Estimate.refused(Refusal.SERVICE_STARTED);
        String policy = leg.getPolicyCode() + ":" + leg.getPolicyVersion();
        return switch (leg.getLegType()) {
            case HOTEL -> "STANDARD_24H_V1:1".equals(policy) ? hotelStandard24h(start, paidAmount, now)
                    : Estimate.refused(Refusal.NOT_CANCELLABLE);
            case BUS -> "BUS_STANDARD:1".equals(policy) && leg.getTotalPrice() != null
                    ? busStandard(start, leg.getTotalPrice(), now) : Estimate.refused(Refusal.NOT_CANCELLABLE);
            case TOUR -> leg.getTotalPrice() == null ? Estimate.refused(Refusal.NOT_CANCELLABLE)
                    : tour(policy, start, leg.getTotalPrice(), now);
        };
    }

    /** Full refund until 24 h before the 14:00 check-in; after that booking-service refuses a guest cancel. */
    private static Estimate hotelStandard24h(Instant startOfCheckInDay, long paid, Instant now) {
        LocalDate checkIn = LocalDate.ofInstant(startOfCheckInDay, LegSchedule.SERVICE_ZONE);
        Instant freeUntil = checkIn.atTime(HOTEL_CHECK_IN).atZone(LegSchedule.SERVICE_ZONE).toInstant().minus(Duration.ofHours(24));
        return now.isAfter(freeUntil) ? Estimate.refused(Refusal.NOT_CANCELLABLE) : Estimate.refund(paid);
    }

    private static Estimate busStandard(Instant departureAt, long paid, Instant now) {
        Duration left = Duration.between(now, departureAt);
        if (left.compareTo(Duration.ofHours(24)) >= 0) return Estimate.refund(paid);
        if (left.compareTo(Duration.ofHours(4)) >= 0) return Estimate.refund(paid / 2);
        return Estimate.refund(0);
    }

    private static Estimate tour(String policy, Instant startOfDay, long paid, Instant now) {
        long daysLeft = ChronoUnit.DAYS.between(LocalDate.ofInstant(now, LegSchedule.SERVICE_ZONE),
                LocalDate.ofInstant(startOfDay, LegSchedule.SERVICE_ZONE));
        return switch (policy) {
            case "TOUR_FLEX:1" -> Estimate.refund(daysLeft >= 7 ? paid : daysLeft >= 2 ? paid / 2 : 0);
            case "TOUR_STRICT:1" -> Estimate.refund(daysLeft >= 14 ? paid : 0);
            default -> Estimate.refused(Refusal.NOT_CANCELLABLE);
        };
    }
}
