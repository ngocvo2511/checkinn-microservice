package com.example.aiagent.tools;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.*;
import java.net.URI;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.Semaphore;
import org.apache.hc.client5.http.classic.methods.*;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.*;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.HttpEntity;
import org.apache.hc.core5.http.io.entity.StringEntity;
import org.apache.hc.core5.util.Timeout;

/**
 * Phase 8 transport for {@link PersonalBookings}: the trusted Gateway origin of the READ tools, the caller's bearer as the
 * only credential, no inherited proxy/cookies/auth cache, no retries, no redirects, bounded deadline and body. A request
 * beyond the concurrency bound is UNAVAILABLE immediately (never queued). Nothing about the exchange is logged.
 */
public final class GatewayPersonalBookings implements PersonalBookings, AutoCloseable {
    static final int MAX_BODY_BYTES = 512 * 1024;
    static final int MAX_ERROR_BYTES = 8 * 1024;
    static final String KEY_RETIRED = "IDEMPOTENCY_KEY_RETIRED";
    private final URI origin;
    private final Duration timeout;
    private final CloseableHttpClient client;
    private final Semaphore permits;

    public GatewayPersonalBookings(URI origin, Duration connectTimeout, Duration timeout, int maxConcurrentCalls) {
        if (origin == null || !Set.of("http", "https").contains(origin.getScheme()) || origin.getHost() == null
                || origin.getRawUserInfo() != null || origin.getRawQuery() != null || origin.getRawFragment() != null
                || !(origin.getRawPath().isEmpty() || origin.getRawPath().equals("/")))
            throw new IllegalArgumentException("Invalid trusted Gateway origin");
        if (connectTimeout == null || connectTimeout.isNegative() || connectTimeout.isZero() || connectTimeout.compareTo(Duration.ofSeconds(3)) > 0
                || timeout == null || timeout.isNegative() || timeout.isZero() || timeout.compareTo(Duration.ofSeconds(10)) > 0)
            throw new IllegalArgumentException("Invalid personal booking deadline");
        if (maxConcurrentCalls < 1 || maxConcurrentCalls > ToolRegistry.MAX_CONCURRENT_CALLS_LIMIT) throw new IllegalArgumentException("Invalid concurrency");
        this.origin = origin; this.timeout = timeout; this.permits = new Semaphore(maxConcurrentCalls);
        var pool = PoolingHttpClientConnectionManagerBuilder.create().setMaxConnTotal(maxConcurrentCalls).setMaxConnPerRoute(maxConcurrentCalls)
                .setDefaultConnectionConfig(ConnectionConfig.custom().setConnectTimeout(Timeout.ofMilliseconds(connectTimeout.toMillis()))
                        .setSocketTimeout(Timeout.ofMilliseconds(timeout.toMillis())).build()).build();
        client = HttpClients.custom().setConnectionManager(pool).disableAutomaticRetries().disableRedirectHandling()
                .disableCookieManagement().disableAuthCaching().disableContentCompression().build();
    }

    @Override public Call<List<Booking>> listMine(UserBearer bearer, String userId) {
        var response = exchange(new HttpGet(uri("/api/bookings/user/" + uuid(userId))), bearer);
        if (response.status() != Status.OK) return Call.of(response.status());
        try {
            if (!response.body().isArray() || response.body().size() > 500) return Call.of(Status.INVALID_RESPONSE);
            var out = new ArrayList<Booking>();
            for (var item : response.body()) out.add(PersonalBookings.booking(item));
            return new Call<>(Status.OK, List.copyOf(out));
        } catch (RuntimeException invalid) { return Call.of(Status.INVALID_RESPONSE); }
    }
    @Override public Call<Booking> get(UserBearer bearer, String bookingId) {
        var response = exchange(new HttpGet(uri("/api/bookings/" + uuid(bookingId))), bearer);
        if (response.status() != Status.OK) return Call.of(response.status());
        try { return new Call<>(Status.OK, PersonalBookings.booking(response.body())); }
        catch (RuntimeException invalid) { return Call.of(Status.INVALID_RESPONSE); }
    }
    @Override public Call<CancellationPreview> preview(UserBearer bearer, String bookingId) {
        var response = exchange(new HttpGet(uri("/api/bookings/" + uuid(bookingId) + "/cancellation-preview")), bearer);
        if (response.status() != Status.OK) return Call.of(response.status());
        try { return new Call<>(Status.OK, PersonalBookings.preview(response.body())); }
        catch (RuntimeException invalid) { return Call.of(Status.INVALID_RESPONSE); }
    }
    @Override public Call<Void> cancel(UserBearer bearer, String bookingId) {
        var response = exchange(new HttpDelete(uri("/api/bookings/" + uuid(bookingId))), bearer);
        return Call.of(response.status());
    }

    @Override public CreateCall create(UserBearer bearer, NewBooking booking, Contact contact) {
        var body = ToolArguments.JSON.createObjectNode().put("idempotencyKey", uuid(booking.idempotencyKey())).put("hotelId", uuid(booking.hotelId()))
                .put("checkInDate", booking.checkIn().toString()).put("checkOutDate", booking.checkOut().toString())
                .put("adults", booking.adults()).put("children", booking.children())
                .put("contactName", contact.name()).put("contactEmail", contact.email()).put("contactPhone", contact.phone())
                .put("acceptedCancellationPolicyVersion", booking.cancellationPolicyVersion());
        body.putArray("items").addObject().put("roomTypeId", uuid(booking.roomTypeId()))
                .put("checkInDate", booking.checkIn().toString()).put("checkOutDate", booking.checkOut().toString())
                .put("quantity", booking.rooms()).put("unitPrice", booking.unitPrice()).put("guestName", contact.name());
        var request = new HttpPost(uri("/api/bookings"));
        request.setEntity(new StringEntity(body.toString(), ContentType.APPLICATION_JSON));
        var response = exchange(request, bearer, true);
        var status = switch (response.http()) {
            case 201 -> CreateStatus.CREATED;
            case 400 -> CreateStatus.REJECTED;
            case 401 -> CreateStatus.UNAUTHENTICATED;
            case 403 -> CreateStatus.FORBIDDEN;
            case 409 -> KEY_RETIRED.equals(response.errorCode()) ? CreateStatus.KEY_RETIRED : CreateStatus.CONFLICT;
            case 429, NOT_SENT -> CreateStatus.BUSY;
            default -> CreateStatus.UNKNOWN;
        };
        if (status != CreateStatus.CREATED) return CreateCall.of(status);
        try { return new CreateCall(status, PersonalBookings.created(response.body())); }
        catch (RuntimeException invalid) { return CreateCall.of(CreateStatus.UNKNOWN); }
    }

    private static final int NOT_SENT = -1, NO_RESPONSE = 0;
    private record Response(Status status, JsonNode body, int http, String errorCode) {
        Response(Status status, JsonNode body, int http) { this(status, body, http, null); }
    }
    private Response exchange(HttpUriRequestBase request, UserBearer bearer) { return exchange(request, bearer, false); }
    private Response exchange(HttpUriRequestBase request, UserBearer bearer, boolean readErrorCode) {
        Objects.requireNonNull(bearer);
        if (!permits.tryAcquire()) return new Response(Status.UNAVAILABLE, null, NOT_SENT);
        try {
            request.setConfig(RequestConfig.custom().setRedirectsEnabled(false).setAuthenticationEnabled(false)
                    .setConnectionRequestTimeout(Timeout.ofMilliseconds(timeout.toMillis()))
                    .setResponseTimeout(Timeout.ofMilliseconds(timeout.toMillis())).build());
            request.setHeader("Accept", "application/json");
            request.setHeader("Accept-Encoding", "identity");
            request.setHeader("Authorization", bearer.header());
            request.setHeader("X-Request-ID", UUID.randomUUID().toString());
            return client.execute(request, response -> {
                int code = response.getCode();
                Status status = code == 401 ? Status.UNAUTHENTICATED : code == 403 ? Status.FORBIDDEN : code == 404 ? Status.NOT_FOUND
                        : code == 400 || code == 409 ? Status.REJECTED : code >= 200 && code < 300 ? Status.OK : Status.UNAVAILABLE;
                var entity = response.getEntity();
                if (status != Status.OK || code == 204) {
                    String error = readErrorCode && code >= 400 && code < 500 ? errorCode(entity) : null;
                    request.cancel(); return new Response(status, null, code, error);
                }
                if (entity == null || entity.getContentType() == null
                        || !entity.getContentType().split(";", 2)[0].trim().equalsIgnoreCase("application/json")
                        || entity.getContentEncoding() != null && !entity.getContentEncoding().equalsIgnoreCase("identity")
                        || entity.getContentLength() > MAX_BODY_BYTES) {
                    request.cancel(); return new Response(Status.INVALID_RESPONSE, null, code);
                }
                try (InputStream body = entity.getContent(); ByteArrayOutputStream buffer = new ByteArrayOutputStream()) {
                    byte[] block = new byte[4096]; int count;
                    while ((count = body.read(block, 0, Math.min(block.length, MAX_BODY_BYTES + 1 - buffer.size()))) != -1) {
                        buffer.write(block, 0, count);
                        if (buffer.size() > MAX_BODY_BYTES) { request.cancel(); return new Response(Status.INVALID_RESPONSE, null, code); }
                    }
                    try { return new Response(Status.OK, ToolArguments.JSON.readTree(buffer.toByteArray()), code); }
                    catch (IOException malformed) { return new Response(Status.INVALID_RESPONSE, null, code); }
                }
            });
        } catch (InterruptedIOException timedOut) {
            return new Response(Status.TIMEOUT, null, NO_RESPONSE);
        } catch (IOException | RuntimeException failure) {
            // Category only; never the URI, ID, header or exception text.
            return new Response(Status.UNAVAILABLE, null, NO_RESPONSE);
        } finally { permits.release(); }
    }
    /** Only the {@code code} of a small JSON error body; null when it is missing or malformed. Its message is never read. */
    private static String errorCode(HttpEntity entity) {
        if (entity == null || entity.getContentLength() > MAX_ERROR_BYTES) return null;
        try (InputStream body = entity.getContent()) {
            byte[] bytes = body.readNBytes(MAX_ERROR_BYTES + 1);
            if (bytes.length > MAX_ERROR_BYTES) return null;
            var code = ToolArguments.JSON.readTree(bytes).path("code");
            return code.isTextual() && code.textValue().matches("[A-Z][A-Z0-9_]{0,63}") ? code.textValue() : null;
        } catch (IOException | RuntimeException unreadable) { return null; }
    }
    private URI uri(String path) { return origin.resolve(path); }
    private static String uuid(String value) {
        if (value == null || !value.matches(PersonalBookings.UUID_PATTERN)) throw new IllegalArgumentException("Invalid identifier");
        return value.toLowerCase(Locale.ROOT);
    }
    @Override public void close() throws IOException { client.close(); }
    @Override public String toString() { return "GatewayPersonalBookings[origin=trusted]"; }
}
