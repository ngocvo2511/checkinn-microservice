package com.example.orderservice.support;

import com.example.orderservice.loyalty.LoyaltyCallResult;
import com.example.orderservice.loyalty.LoyaltyRequest;
import com.example.orderservice.loyalty.UserLoyaltyClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * user-service order loyalty as seen through api-contract 6.2: receipts keyed by command id (a replay returns the
 * reservation as it is now), 1 point = 100 VND, discount capped at half the order amount.
 */
public final class FakeUserLoyalty implements UserLoyaltyClient {

    public static final long RATE = 100;

    public static final class Reservation {
        public UUID orderId;
        public long points;
        public long discount;
        public String state;
        public long returned;
    }

    private final ObjectMapper json = new ObjectMapper();
    public final List<String> calls = new ArrayList<>();
    public final Map<UUID, Reservation> reservations = new HashMap<>();
    public final Map<UUID, Long> earned = new HashMap<>();
    private final Map<UUID, Object> receipts = new HashMap<>();
    public long spendable = 50_000;
    /** The next n calls never reach user-service. */
    public int unavailable;
    /** The next n calls are applied but their answer is lost. */
    public int loseAnswer;
    /** Answer the next call of this request type with this code instead of applying it. */
    public final Map<Class<? extends LoyaltyRequest>, String> rejectNext = new HashMap<>();

    public long count(String kind) {
        return calls.stream().filter(c -> c.startsWith(kind + ":")).count();
    }

    @Override
    public LoyaltyCallResult send(LoyaltyRequest request) {
        calls.add(kind(request) + ":" + request.commandId());
        if (unavailable > 0) {
            unavailable--;
            return new LoyaltyCallResult.Unknown("ConnectException");
        }
        String rejection = rejectNext.remove(request.getClass());
        if (rejection != null) return new LoyaltyCallResult.Rejected(409, rejection);
        LoyaltyCallResult result = apply(request);
        if (loseAnswer > 0) {
            loseAnswer--;
            return new LoyaltyCallResult.Unknown("SocketTimeoutException");
        }
        return result;
    }

    private LoyaltyCallResult apply(LoyaltyRequest request) {
        Object replay = receipts.get(request.commandId());
        switch (request) {
            case LoyaltyRequest.Reserve r -> {
                if (replay != null) return ok(r.reservationId());
                long discount = r.pointsToUse() * RATE;
                if (r.pointsToUse() > spendable) return new LoyaltyCallResult.Rejected(409, "INSUFFICIENT_POINTS");
                if (discount * 2 > r.orderAmount()) return new LoyaltyCallResult.Rejected(400, "INVALID_REQUEST");
                if (reservations.values().stream().anyMatch(x -> x.orderId.equals(r.orderId()) && "HELD".equals(x.state))) {
                    return new LoyaltyCallResult.Rejected(409, "ORDER_HAS_HELD_RESERVATION");
                }
                Reservation held = new Reservation();
                held.orderId = r.orderId();
                held.points = r.pointsToUse();
                held.discount = discount;
                held.state = "HELD";
                reservations.put(r.reservationId(), held);
                spendable -= r.pointsToUse();
                receipts.put(r.commandId(), r);
                return ok(r.reservationId());
            }
            case LoyaltyRequest.Commit c -> {
                Reservation held = reservations.get(c.reservationId());
                if (held == null) return new LoyaltyCallResult.Rejected(404, "RESERVATION_NOT_FOUND");
                if (replay == null) {
                    if (held.points != c.points() || held.discount != c.discountAmount()) {
                        return new LoyaltyCallResult.Rejected(409, "RESERVATION_MISMATCH");
                    }
                    if (!"HELD".equals(held.state)) return new LoyaltyCallResult.Rejected(409, "RESERVATION_RELEASED");
                    held.state = "COMMITTED";
                    receipts.put(c.commandId(), c);
                }
                return ok(c.reservationId());
            }
            case LoyaltyRequest.Release r -> {
                Reservation held = reservations.get(r.reservationId());
                if (held == null) return new LoyaltyCallResult.Rejected(404, "RESERVATION_NOT_FOUND");
                if (replay == null) {
                    if ("COMMITTED".equals(held.state)) return new LoyaltyCallResult.Rejected(409, "RESERVATION_COMMITTED");
                    if ("HELD".equals(held.state)) spendable += held.points;
                    held.state = "CANCELLED";
                    receipts.put(r.commandId(), r);
                }
                return ok(r.reservationId());
            }
            case LoyaltyRequest.Return r -> {
                Reservation held = reservations.get(r.reservationId());
                if (held == null) return new LoyaltyCallResult.Rejected(404, "RESERVATION_NOT_FOUND");
                if (replay == null) {
                    if (!"COMMITTED".equals(held.state)) return new LoyaltyCallResult.Rejected(409, "RESERVATION_NOT_COMMITTED");
                    if (held.returned + r.points() > held.points) return new LoyaltyCallResult.Rejected(409, "RETURN_EXCEEDS_REDEEMED");
                    held.returned += r.points();
                    spendable += r.points();
                    receipts.put(r.commandId(), r);
                }
                ObjectNode body = json.createObjectNode();
                body.put("commandId", r.commandId().toString());
                body.put("returnedPoints", r.points());
                body.put("totalReturnedPoints", held.returned);
                return new LoyaltyCallResult.Ok(body);
            }
            case LoyaltyRequest.Earn e -> {
                if (replay == null) {
                    earned.merge(e.legId(), e.netAmount() / 10_000, Long::sum);
                    receipts.put(e.commandId(), e);
                }
                ObjectNode body = json.createObjectNode();
                body.put("commandId", e.commandId().toString());
                body.put("legId", e.legId().toString());
                body.put("earnedPoints", e.netAmount() / 10_000);
                return new LoyaltyCallResult.Ok(body);
            }
        }
    }

    private LoyaltyCallResult ok(UUID reservationId) {
        Reservation held = reservations.get(reservationId);
        ObjectNode body = json.createObjectNode();
        body.put("reservationId", reservationId.toString());
        body.put("orderId", held.orderId.toString());
        body.put("points", held.points);
        body.put("discountAmount", held.discount);
        body.put("state", held.state);
        body.put("returnedPoints", held.returned);
        return new LoyaltyCallResult.Ok(body);
    }

    private static String kind(LoyaltyRequest request) {
        return switch (request) {
            case LoyaltyRequest.Reserve r -> "RESERVE";
            case LoyaltyRequest.Commit c -> "COMMIT";
            case LoyaltyRequest.Release r -> "RELEASE";
            case LoyaltyRequest.Return r -> "RETURN";
            case LoyaltyRequest.Earn e -> "EARN";
        };
    }
}
