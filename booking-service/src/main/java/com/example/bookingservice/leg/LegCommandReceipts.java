package com.example.bookingservice.leg;

import com.google.protobuf.InvalidProtocolBufferException;
import com.google.protobuf.Message;
import com.google.protobuf.Parser;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.HexFormat;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Exactly-once leg command effects. The advisory lock serializes concurrent duplicates of one command, so the
 * second caller waits and then replays the stored response instead of repeating the side effect. The receipt is
 * written in the caller's transaction, together with the booking change it describes.
 */
@Service
public class LegCommandReceipts {

    public static final class IdempotencyConflict extends RuntimeException {
        public IdempotencyConflict() {
            super("IDEMPOTENCY_CONFLICT");
        }
    }

    private final LegCommandReceiptRepository receipts;
    private final Clock clock;

    public LegCommandReceipts(LegCommandReceiptRepository receipts, Clock clock) {
        this.receipts = receipts;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public <R extends Message> R execute(UUID commandId, String operation, byte[] request, Parser<R> parser, Supplier<R> action) {
        receipts.lockCommand("leg-command:" + commandId);
        String hash = sha256(request);
        var stored = receipts.findById(commandId);
        if (stored.isPresent()) {
            LegCommandReceipt receipt = stored.get();
            if (!receipt.getOperation().equals(operation) || !receipt.getRequestHash().equals(hash)) throw new IdempotencyConflict();
            try {
                return parser.parseFrom(receipt.getResponse());
            } catch (InvalidProtocolBufferException e) {
                throw new IllegalStateException("Stored command response is unreadable", e);
            }
        }
        R response = action.get();
        receipts.save(new LegCommandReceipt(commandId, operation, hash, response.toByteArray(), clock.instant()));
        return response;
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
