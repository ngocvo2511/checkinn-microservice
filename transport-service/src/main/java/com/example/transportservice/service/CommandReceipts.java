package com.example.transportservice.service;

import com.google.protobuf.InvalidProtocolBufferException;
import com.google.protobuf.Message;
import com.google.protobuf.Parser;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Exactly-once command effects. The advisory lock serializes concurrent duplicates of one command, so the
 * second caller waits and then replays the stored response instead of repeating the side effect.
 */
@Service
public class CommandReceipts {

    public static final class IdempotencyConflict extends RuntimeException {
        public IdempotencyConflict() {
            super("IDEMPOTENCY_CONFLICT");
        }
    }

    private final JdbcTemplate jdbc;

    public CommandReceipts(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public <R extends Message> R execute(UUID commandId, String operation, byte[] request, Parser<R> parser, Supplier<R> action) {
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", rs -> { }, "leg-command:" + commandId);
        String hash = sha256(request);
        List<Stored> stored = jdbc.query("SELECT operation, request_hash, response FROM command_receipts WHERE command_id = ?",
                (rs, i) -> new Stored(rs.getString(1), rs.getString(2), rs.getBytes(3)), commandId);
        if (!stored.isEmpty()) {
            Stored receipt = stored.getFirst();
            if (!receipt.operation().equals(operation) || !receipt.hash().equals(hash)) throw new IdempotencyConflict();
            try {
                return parser.parseFrom(receipt.response());
            } catch (InvalidProtocolBufferException e) {
                throw new IllegalStateException("Stored command response is unreadable", e);
            }
        }
        R response = action.get();
        jdbc.update("INSERT INTO command_receipts (command_id, operation, request_hash, response) VALUES (?, ?, ?, ?)",
                commandId, operation, hash, response.toByteArray());
        return response;
    }

    private record Stored(String operation, String hash, byte[] response) {}

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
