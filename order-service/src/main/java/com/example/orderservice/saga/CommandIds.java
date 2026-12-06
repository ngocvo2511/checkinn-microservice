package com.example.orderservice.saga;

import com.example.orderservice.domain.LoyaltyCommandKind;
import com.example.orderservice.domain.RefundReason;
import com.example.orderservice.domain.SagaStep;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.UUID;

/**
 * Name-based (RFC 4122 version 5) ids. Providers, user-service and RabbitMQ consumers deduplicate on them, so the
 * namespace and the name formats must never change once orders exist.
 */
public final class CommandIds {

    static final UUID NAMESPACE = UUID.fromString("0b7a6c1e-3f52-5d2a-9c4e-8a1f6e2d4b90");

    private CommandIds() {
    }

    public static UUID legCommand(UUID legId, SagaStep step, int generation) {
        return v5(NAMESPACE, "leg:" + legId + ":" + step.name() + ":" + generation);
    }

    /**
     * Cancels are not one-per-leg: a guest cancel the provider refused must not use up the id that a later guest
     * cancel or compensation needs, so each cancel attempt of a leg generation gets the next sequence number.
     */
    public static UUID legCancel(UUID legId, int generation, int sequence) {
        return v5(NAMESPACE, "leg:" + legId + ":CANCEL:" + generation + ":" + sequence);
    }

    /** One refund per allocation and reason; a LATE_PAYMENT refund is keyed by the payment instead. */
    public static UUID refund(UUID allocationOrPaymentId, RefundReason reason) {
        return v5(NAMESPACE, "refund:" + allocationOrPaymentId + ":" + reason.name());
    }

    /** The id a RefundProvider sees for one execution of a refund; it changes only on a deliberate re-execution. */
    public static UUID refundExecution(UUID refundCommandId, int executionNo) {
        return v5(NAMESPACE, "refund-execution:" + refundCommandId + ":" + executionNo);
    }

    /** A new reservation per points generation, so re-applying points after a release is never a replay. */
    public static UUID pointsReservation(UUID orderId, int generation) {
        return v5(NAMESPACE, "points-reservation:" + orderId + ":" + generation);
    }

    /**
     * user-service command id. The correlation is the reservation for RESERVE/COMMIT/RELEASE, the refund command id
     * for RETURN and the leg for EARN, so each operation on a correlation has exactly one id.
     */
    public static UUID loyalty(LoyaltyCommandKind kind, UUID correlation) {
        return v5(NAMESPACE, "loyalty:" + kind.name() + ":" + correlation);
    }

    public static UUID event(UUID orderId, String routingKey) {
        return v5(NAMESPACE, "event:" + routingKey + ":" + orderId);
    }

    public static UUID v5(UUID namespace, String name) {
        try {
            MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
            sha1.update(ByteBuffer.allocate(16).putLong(namespace.getMostSignificantBits())
                    .putLong(namespace.getLeastSignificantBits()).array());
            byte[] hash = sha1.digest(name.getBytes(StandardCharsets.UTF_8));
            hash[6] = (byte) ((hash[6] & 0x0f) | 0x50);
            hash[8] = (byte) ((hash[8] & 0x3f) | 0x80);
            ByteBuffer buffer = ByteBuffer.wrap(hash, 0, 16);
            return new UUID(buffer.getLong(), buffer.getLong());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-1 is not available", e);
        }
    }
}
