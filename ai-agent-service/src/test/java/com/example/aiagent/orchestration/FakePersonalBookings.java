package com.example.aiagent.orchestration;

import com.example.aiagent.tools.BearerProbe;
import com.example.aiagent.tools.PersonalBookings;
import com.example.aiagent.tools.UserBearer;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Phase 8 synthetic booking-service: per-booking owner, status and cancellation preview. It authorizes like
 * booking-service (the bearer's {@code sub} must own the booking) and records every call, including the exact
 * Authorization header it received, so tests prove which bearer was used and that DELETE is sent at most once.
 */
final class FakePersonalBookings implements PersonalBookings {
    record Row(String owner, Booking booking, CancellationPreview preview) {}
    final Map<String, Row> rows = new ConcurrentHashMap<>();
    final List<String> calls = new CopyOnWriteArrayList<>();
    final List<String> headers = new CopyOnWriteArrayList<>();
    volatile Status listStatus = Status.OK, getStatus = Status.OK, previewStatus = Status.OK, deleteStatus = Status.OK;
    /** When true, a DELETE that ends in TIMEOUT/UNAVAILABLE still cancelled the booking (lost response). */
    volatile boolean deleteAppliesDespiteFailure;

    void reset() {
        rows.clear(); calls.clear(); headers.clear(); deleteAppliesDespiteFailure = false;
        listStatus = getStatus = previewStatus = deleteStatus = Status.OK;
    }

    static Booking booking(String id, String hotel, String status, BigDecimal paid, boolean orderBacked, LocalDate checkIn) {
        return new Booking(id, "11111111-1111-4111-8111-111111111111", hotel, "Phòng tổng hợp", checkIn, checkIn.plusDays(2), 2, 0, 1,
                status, new BigDecimal("1600000"), paid, paid.signum() > 0 ? "VNPAY" : "HOTEL", orderBacked);
    }
    static CancellationPreview preview(String outcome, BigDecimal refund) {
        return new CancellationPreview(outcome, null, refund, refund == null ? null : "VND", Instant.parse("2026-12-24T07:00:00Z"),
                Instant.parse("2026-12-25T07:00:00Z"), "STANDARD_24H_V1", false);
    }
    void put(String owner, Booking booking, CancellationPreview preview) { rows.put(booking.bookingId(), new Row(owner, booking, preview)); }
    long count(String kind) { return calls.stream().filter(c -> c.startsWith(kind + ":")).count(); }

    private String sub(UserBearer bearer) {
        String header = BearerProbe.header(bearer);
        headers.add(header);
        try { return com.nimbusds.jwt.SignedJWT.parse(header.substring("Bearer ".length())).getJWTClaimsSet().getSubject(); }
        catch (java.text.ParseException invalid) { return null; }
    }
    private Row owned(UserBearer bearer, String id) {
        var row = rows.get(id);
        return row != null && row.owner().equals(sub(bearer)) ? row : null;
    }

    @Override public Call<List<Booking>> listMine(UserBearer bearer, String userId) {
        calls.add("LIST:" + userId);
        if (!Objects.equals(sub(bearer), userId)) return Call.of(Status.FORBIDDEN);
        if (listStatus != Status.OK) return Call.of(listStatus);
        return new Call<>(Status.OK, rows.values().stream().filter(r -> r.owner().equals(userId)).map(Row::booking).toList());
    }
    @Override public Call<Booking> get(UserBearer bearer, String id) {
        calls.add("GET:" + id);
        var row = owned(bearer, id);
        if (row == null) return Call.of(rows.containsKey(id) ? Status.FORBIDDEN : Status.NOT_FOUND);
        return getStatus == Status.OK ? new Call<>(Status.OK, row.booking()) : Call.of(getStatus);
    }
    @Override public Call<CancellationPreview> preview(UserBearer bearer, String id) {
        calls.add("PREVIEW:" + id);
        var row = owned(bearer, id);
        if (row == null) return Call.of(rows.containsKey(id) ? Status.FORBIDDEN : Status.NOT_FOUND);
        return previewStatus == Status.OK ? new Call<>(Status.OK, row.preview()) : Call.of(previewStatus);
    }
    @Override public Call<Void> cancel(UserBearer bearer, String id) {
        calls.add("DELETE:" + id);
        var row = owned(bearer, id);
        if (row == null) return Call.of(rows.containsKey(id) ? Status.FORBIDDEN : Status.NOT_FOUND);
        boolean applies = deleteStatus == Status.OK || deleteAppliesDespiteFailure && (deleteStatus == Status.TIMEOUT || deleteStatus == Status.UNAVAILABLE);
        if (applies) {
            var b = row.booking();
            rows.put(id, new Row(row.owner(), new Booking(b.bookingId(), b.hotelId(), b.hotelName(), b.roomName(), b.checkIn(), b.checkOut(),
                    b.adults(), b.children(), b.rooms(), "CANCELLED", b.totalAmount(), b.paidAmount(), b.paymentMethod(), b.orderBacked()),
                    preview("ALREADY_CANCELLED", null)));
        }
        return Call.of(deleteStatus);
    }
}
