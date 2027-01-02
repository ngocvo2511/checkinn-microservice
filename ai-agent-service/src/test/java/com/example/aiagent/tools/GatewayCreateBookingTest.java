package com.example.aiagent.tools;

import com.example.aiagent.tools.PersonalBookings.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.math.BigDecimal;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static org.assertj.core.api.Assertions.*;

/** {@code POST /api/bookings} against a loopback server: the exact body, one attempt, and the meaning of each answer. */
class GatewayCreateBookingTest {
    static final ObjectMapper JSON = new ObjectMapper();
    static final String KEY = "7d7d7d7d-0000-4000-8000-000000000001", HOTEL = "11111111-1111-4111-8111-111111111111",
            ROOM = "33333333-3333-4333-8333-333333333333", ID = "0d0d0d0d-0000-4000-8000-000000000001";
    static final NewBooking BOOKING = new NewBooking(KEY, HOTEL, ROOM, LocalDate.of(2026, 12, 20), LocalDate.of(2026, 12, 22), 2, 1, 2,
            new BigDecimal("800000.50"), "STANDARD_24H_V1");
    static final String CREATED = "{\"id\":\"" + ID + "\",\"userId\":\"aaaaaaaa-0000-4000-8000-00000000000a\",\"hotelId\":\"" + HOTEL + "\",\"hotelName\":\"K\","
            + "\"checkInDate\":\"2026-12-20\",\"checkOutDate\":\"2026-12-22\",\"adults\":2,\"children\":1,\"status\":\"PENDING\",\"totalAmount\":3200002.00,"
            + "\"contactName\":\"X\",\"holdExpiresAt\":\"2026-12-15T04:15:00Z\",\"items\":[{\"roomTypeId\":\"" + ROOM + "\",\"roomTypeName\":\"P\",\"quantity\":2,"
            + "\"unitPrice\":800000.50,\"nights\":2,\"subtotal\":3200002.00}]}";
    record Seen(String method, String path, String authorization, JsonNode body) {}
    final List<Seen> seen = new CopyOnWriteArrayList<>();
    HttpServer server; GatewayPersonalBookings client;
    int status = 201; String answer = CREATED; long delay;

    @BeforeEach void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try {
                seen.add(new Seen(exchange.getRequestMethod(), exchange.getRequestURI().toString(), exchange.getRequestHeaders().getFirst("Authorization"),
                        JSON.readTree(exchange.getRequestBody().readAllBytes())));
                if (delay > 0) Thread.sleep(delay);
                if (status == 0) return; // closes without an answer
                byte[] bytes = answer.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(status, bytes.length); exchange.getResponseBody().write(bytes);
            } catch (InterruptedException | java.io.IOException closed) { /* the client gave up */ }
            finally { exchange.close(); }
        });
        server.start();
        client = new GatewayPersonalBookings(URI.create("http://127.0.0.1:" + server.getAddress().getPort()), Duration.ofSeconds(1), Duration.ofMillis(1500), 1);
    }
    @AfterEach void stop() throws Exception { client.close(); server.stop(0); }
    CreateCall create() {
        return client.create(UserBearer.of("synthetic.bearer.value"), BOOKING, new Contact("Đặng Thị \"A\"", "a@example.test", "+84912345678"));
    }

    @Test void sendsTheStoredBookingAndReadsOnlyTheFieldsItNeeds() {
        var call = create();
        assertThat(call.status()).isEqualTo(CreateStatus.CREATED);
        assertThat(call.value().booking().bookingId()).isEqualTo(ID);
        assertThat(call.value().roomTypeId()).isEqualTo(ROOM);
        assertThat(call.value().booking().totalAmount()).isEqualByComparingTo("3200002");
        assertThat(call.value().holdExpiresAt()).isEqualTo(Instant.parse("2026-12-15T04:15:00Z"));
        assertThat(seen).hasSize(1);
        var request = seen.getFirst();
        assertThat(request.method() + " " + request.path()).isEqualTo("POST /api/bookings");
        assertThat(request.authorization()).isEqualTo("Bearer synthetic.bearer.value");
        var b = request.body();
        assertThat(b.fieldNames()).toIterable().containsExactlyInAnyOrder("idempotencyKey", "hotelId", "checkInDate", "checkOutDate", "adults", "children",
                "contactName", "contactEmail", "contactPhone", "acceptedCancellationPolicyVersion", "items");
        assertThat(b.path("idempotencyKey").asText()).isEqualTo(KEY);
        assertThat(b.path("contactName").asText()).isEqualTo("Đặng Thị \"A\"");
        var item = b.path("items").get(0);
        assertThat(b.path("items").size()).isEqualTo(1);
        assertThat(item.path("unitPrice").decimalValue()).isEqualByComparingTo("800000.50");
        assertThat(item.path("quantity").asInt()).isEqualTo(2);
        assertThat(item.path("guestName").asText()).isEqualTo("Đặng Thị \"A\"");
    }

    @ParameterizedTest @CsvSource(delimiter = '|', value = {
            "400|{\"code\":\"VALIDATION_ERROR\"}|REJECTED", "401|{}|UNAUTHENTICATED", "403|{}|FORBIDDEN",
            "409|{\"code\":\"IDEMPOTENCY_KEY_RETIRED\",\"message\":\"x\"}|KEY_RETIRED", "409|{\"code\":\"CONFLICT\"}|CONFLICT",
            "409|{\"code\":\"idempotency_key_retired\"}|CONFLICT", "409|{\"message\":\"IDEMPOTENCY_KEY_RETIRED\"}|CONFLICT", "409|not json|CONFLICT",
            "429|{\"code\":\"INVENTORY_BUSY\"}|BUSY", "500|{}|UNKNOWN", "503|{\"code\":\"DEPENDENCY_UNAVAILABLE\"}|UNKNOWN", "504|{}|UNKNOWN",
            "404|{}|UNKNOWN", "302|{}|UNKNOWN", "201|{}|UNKNOWN", "201|not json|UNKNOWN", "0|-|UNKNOWN"})
    void everyAnswerHasOneMeaningAndOneAttempt(int code, String body, CreateStatus expected) {
        status = code; answer = body;
        var call = create();
        assertThat(call.status()).isEqualTo(expected);
        assertThat(call.value()).isNull();
        assertThat(seen).hasSize(1);
    }

    @Test void a200WithAValidBodyIsNotACreatedBooking() {
        status = 200;
        assertThat(create().status()).isEqualTo(CreateStatus.UNKNOWN);
    }
    @Test void aLongErrorBodyIsNotRead() {
        status = 409; answer = "{\"code\":\"IDEMPOTENCY_KEY_RETIRED\",\"pad\":\"" + "x".repeat(GatewayPersonalBookings.MAX_ERROR_BYTES) + "\"}";
        assertThat(create().status()).isEqualTo(CreateStatus.CONFLICT);
    }
    @Test void aTimeoutIsUnknownAndNotSentAgain() {
        delay = 2500;
        assertThat(create().status()).isEqualTo(CreateStatus.UNKNOWN);
        assertThat(seen).hasSize(1);
    }
    @Test void aCallBeyondTheLimitIsBusyBecauseItWasNeverSent() throws Exception {
        delay = 800;
        var first = Thread.ofPlatform().start(this::create);
        while (seen.isEmpty()) Thread.sleep(5);
        assertThat(create().status()).isEqualTo(CreateStatus.BUSY);
        first.join();
        assertThat(seen).hasSize(1);
    }
}
