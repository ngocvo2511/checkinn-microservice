package com.example.userservice.security;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.checkinn.user.grpc.*;
import com.example.userservice.model.ReviewRewardSubject;
import com.example.userservice.regulations.RegulationUnavailableException;
import com.example.userservice.service.*;
import io.grpc.*;
import io.grpc.stub.MetadataUtils;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.*;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import static org.assertj.core.api.Assertions.*;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ReviewRewardRpcTest {
    private final String secret = "unit-only-review-reward-rpc-signing-key-not-production-0123456789";
    private final ReviewRewardService loyalty = mock(ReviewRewardService.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final UUID guest = UUID.randomUUID(), booking = UUID.randomUUID(), review = UUID.randomUUID();
    private final Logger logger = (Logger) LoggerFactory.getLogger(UserGrpcService.class);
    private final ListAppender<ILoggingEvent> captured = new ListAppender<>();
    private Server server;
    private ManagedChannel channel;
    private UserServiceGrpc.UserServiceBlockingStub stub;

    @BeforeEach void start() throws Exception {
        logger.setLevel(Level.DEBUG);
        captured.start();
        logger.addAppender(captured);
        var rpc = new UserGrpcService(mock(UserService.class), loyalty, meters);
        server = ServerBuilder.forPort(0).addService(ServerInterceptors.intercept(rpc,
                new UserRpcAccess(new JwtService(mock(TokenRevocationService.class), secret)))).build().start();
        channel = ManagedChannelBuilder.forAddress("127.0.0.1", server.getPort()).usePlaintext().build();
        stub = UserServiceGrpc.newBlockingStub(channel).withDeadlineAfter(5, TimeUnit.SECONDS);
    }

    @AfterEach void stop() throws Exception {
        logger.detachAppender(captured);
        logger.setLevel(null);
        channel.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
        server.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
    }

    private UserServiceGrpc.UserServiceBlockingStub as(String subject, String role) {
        String token = Jwts.builder().setSubject(subject).claim("role", role).setIssuedAt(new Date())
                .setExpiration(new Date(System.currentTimeMillis() + 300000))
                .signWith(Keys.hmacShaKeyFor(secret.getBytes(java.nio.charset.StandardCharsets.UTF_8)), SignatureAlgorithm.HS256).compact();
        Metadata headers = new Metadata();
        headers.put(Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER), "Bearer " + token);
        return stub.withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers));
    }

    private ReviewRewardRequest request() {
        return ReviewRewardRequest.newBuilder().setBookingId(booking.toString()).setUserId(guest.toString()).setReviewId(review.toString()).build();
    }

    private Status.Code grantCode(UserServiceGrpc.UserServiceBlockingStub caller, ReviewRewardRequest request) {
        return assertThrows(StatusRuntimeException.class, () -> caller.grantReviewReward(request)).getStatus().getCode();
    }

    private Status.Code revokeCode(UserServiceGrpc.UserServiceBlockingStub caller) {
        return assertThrows(StatusRuntimeException.class, () -> caller.revokeReviewReward(request())).getStatus().getCode();
    }

    private ReviewRewardRequest legRequest() {
        return request().toBuilder().setSubject(ReviewSubject.ORDER_LEG).build();
    }

    private double counted(String outcome, String subject) {
        var counter = meters.find("loyalty.review_rewards").tag("outcome", outcome).tag("subject", subject).counter();
        return counter == null ? 0 : counter.count();
    }

    private double counted(String outcome) {
        var counter = meters.find("loyalty.review_rewards").tag("outcome", outcome).counter();
        return counter == null ? 0 : counter.count();
    }

    @Test void onlyTheExactHotelServiceIdentityCanGrantOrRevoke() {
        assertThat(grantCode(stub, request())).isEqualTo(Status.Code.UNAUTHENTICATED);
        assertThat(revokeCode(stub)).isEqualTo(Status.Code.UNAUTHENTICATED);
        Map<String, String> denied = new LinkedHashMap<>();
        denied.put(guest.toString(), "CUSTOMER");
        denied.put(UUID.randomUUID().toString(), "OWNER");
        denied.put(UUID.randomUUID().toString(), "ADMIN");
        denied.put("booking-service", "BOOKING_SERVICE");
        denied.put("travel-social-service", "TRAVEL_SOCIAL_SERVICE");
        denied.put("auth-service", "AUTH_SERVICE");
        denied.put("hotel-service", "ADMIN");
        denied.put("revenue-service", "HOTEL_SERVICE");
        denied.forEach((subject, role) -> {
            var caller = as(subject, role);
            assertThat(grantCode(caller, request())).as(subject + "/" + role).isEqualTo(Status.Code.PERMISSION_DENIED);
            assertThat(revokeCode(caller)).as(subject + "/" + role).isEqualTo(Status.Code.PERMISSION_DENIED);
        });
        verifyNoInteractions(loyalty);

        when(loyalty.grantReviewReward(guest, booking, ReviewRewardSubject.HOTEL_BOOKING)).thenReturn(new ReviewRewardOutcome(ReviewRewardOutcome.Kind.GRANTED, 20));
        when(loyalty.revokeReviewReward(guest, booking, ReviewRewardSubject.HOTEL_BOOKING)).thenReturn(new ReviewRewardOutcome(ReviewRewardOutcome.Kind.REVOKED, 20));
        var hotel = as("hotel-service", "HOTEL_SERVICE");
        var granted = hotel.grantReviewReward(request());
        assertThat(granted.getOutcome()).isEqualTo("GRANTED");
        assertThat(granted.getPoints()).isEqualTo(20L);
        assertThat(hotel.revokeReviewReward(request()).getOutcome()).isEqualTo("REVOKED");
        assertThat(counted("GRANTED")).isEqualTo(1);
        assertThat(counted("REVOKED")).isEqualTo(1);
    }

    @Test void requestUserIdIsDataAndNeverTheCallerIdentity() {
        var guestToken = as(guest.toString(), "CUSTOMER");
        assertThat(grantCode(guestToken, request())).isEqualTo(Status.Code.PERMISSION_DENIED);
        Metadata forged = new Metadata();
        forged.put(Metadata.Key.of("x-user-id", Metadata.ASCII_STRING_MARSHALLER), "hotel-service");
        assertThat(grantCode(stub.withInterceptors(MetadataUtils.newAttachHeadersInterceptor(forged)), request()))
                .isEqualTo(Status.Code.UNAUTHENTICATED);
        verifyNoInteractions(loyalty);
    }

    @Test void malformedIdentifiersAreRejectedBeforeTheLedger() {
        var hotel = as("hotel-service", "HOTEL_SERVICE");
        for (var bad : List.of(request().toBuilder().setBookingId("not-a-uuid").build(), request().toBuilder().setUserId("").build(),
                request().toBuilder().setReviewId("1-1-1-1-1").build())) {
            assertThat(grantCode(hotel, bad)).isEqualTo(Status.Code.INVALID_ARGUMENT);
        }
        verifyNoInteractions(loyalty);
        assertThat(counted("INVALID_ARGUMENT")).isEqualTo(3);
    }

    @Test void dependencyOutagesAreRetryableAndLedgerConflictsAreParked() {
        var hotel = as("hotel-service", "HOTEL_SERVICE");
        when(loyalty.grantReviewReward(guest, booking, ReviewRewardSubject.HOTEL_BOOKING))
                .thenThrow(new RegulationUnavailableException("synthetic"))
                .thenThrow(new org.springframework.dao.DataAccessResourceFailureException("synthetic"))
                .thenThrow(new org.springframework.dao.CannotAcquireLockException("synthetic"))
                .thenThrow(new ResponseStatusException(HttpStatus.CONFLICT, "Review reward key belongs to another user"))
                .thenThrow(new ResponseStatusException(HttpStatus.CONFLICT, "Multiple loyalty accounts; reconciliation required"));
        assertThat(grantCode(hotel, request())).isEqualTo(Status.Code.UNAVAILABLE);
        assertThat(grantCode(hotel, request())).isEqualTo(Status.Code.UNAVAILABLE);
        assertThat(grantCode(hotel, request())).isEqualTo(Status.Code.UNAVAILABLE);
        assertThat(grantCode(hotel, request())).isEqualTo(Status.Code.FAILED_PRECONDITION);
        assertThat(grantCode(hotel, request())).isEqualTo(Status.Code.FAILED_PRECONDITION);
        when(loyalty.revokeReviewReward(any(), any(), any())).thenThrow(new ResponseStatusException(HttpStatus.CONFLICT, "synthetic"));
        assertThat(revokeCode(hotel)).isEqualTo(Status.Code.FAILED_PRECONDITION);
        assertThat(counted("UNAVAILABLE")).isEqualTo(3);
        assertThat(counted("FAILED_PRECONDITION")).isEqualTo(3);
    }

    @Test void noLogLineNamesTheBookingOrTheGuest() {
        var hotel = as("hotel-service", "HOTEL_SERVICE");
        when(loyalty.grantReviewReward(guest, booking, ReviewRewardSubject.HOTEL_BOOKING)).thenReturn(new ReviewRewardOutcome(ReviewRewardOutcome.Kind.GRANTED, 20))
                .thenThrow(new ResponseStatusException(HttpStatus.CONFLICT, "synthetic"))
                .thenThrow(new IllegalStateException("synthetic " + booking + " " + guest));
        hotel.grantReviewReward(request());
        grantCode(hotel, request());
        assertThat(grantCode(hotel, request())).isEqualTo(Status.Code.INTERNAL);
        String logs = captured.list.stream().map(ILoggingEvent::getFormattedMessage).collect(Collectors.joining("\n"));
        assertThat(logs).contains("GRANTED").doesNotContain(booking.toString(), guest.toString(), review.toString());
    }

    @Test void transportAndTourServicesCanSettleLegRewardsWithTheirExactIdentity() {
        when(loyalty.grantReviewReward(guest, booking, ReviewRewardSubject.ORDER_LEG)).thenReturn(new ReviewRewardOutcome(ReviewRewardOutcome.Kind.GRANTED, 20));
        when(loyalty.revokeReviewReward(guest, booking, ReviewRewardSubject.ORDER_LEG)).thenReturn(new ReviewRewardOutcome(ReviewRewardOutcome.Kind.REVOKED, 20));
        for (var caller : List.of(as("transport-service", "TRANSPORT_SERVICE"), as("tour-service", "TOUR_SERVICE"))) {
            assertThat(caller.grantReviewReward(legRequest()).getOutcome()).isEqualTo("GRANTED");
            assertThat(caller.revokeReviewReward(legRequest()).getOutcome()).isEqualTo("REVOKED");
        }
        verify(loyalty, times(2)).grantReviewReward(guest, booking, ReviewRewardSubject.ORDER_LEG);
        verify(loyalty, times(2)).revokeReviewReward(guest, booking, ReviewRewardSubject.ORDER_LEG);
        assertThat(counted("GRANTED", "ORDER_LEG")).isEqualTo(2);
        assertThat(counted("REVOKED", "ORDER_LEG")).isEqualTo(2);
        assertThat(counted("GRANTED", "HOTEL_BOOKING")).isZero();
    }

    @Test void mismatchedProviderIdentitiesAndOtherCallersAreDeniedLegRewards() {
        var denied = List.of(Map.entry("tour-service", "TRANSPORT_SERVICE"), Map.entry("transport-service", "TOUR_SERVICE"),
                Map.entry("transport-service", "HOTEL_SERVICE"), Map.entry("hotel-service", "TOUR_SERVICE"),
                Map.entry("order-service", "TRANSPORT_SERVICE"), Map.entry("booking-service", "BOOKING_SERVICE"),
                Map.entry(guest.toString(), "CUSTOMER"), Map.entry(UUID.randomUUID().toString(), "OPERATOR"),
                Map.entry(UUID.randomUUID().toString(), "TRANSPORT_OPERATOR"), Map.entry(UUID.randomUUID().toString(), "TOUR_OPERATOR"),
                Map.entry(UUID.randomUUID().toString(), "ADMIN"));
        denied.forEach(entry -> {
            String subject = entry.getKey(), role = entry.getValue();
            var caller = as(subject, role);
            assertThat(grantCode(caller, legRequest())).as(subject + "/" + role).isEqualTo(Status.Code.PERMISSION_DENIED);
            assertThat(assertThrows(StatusRuntimeException.class, () -> caller.revokeReviewReward(legRequest())).getStatus().getCode())
                    .as(subject + "/" + role).isEqualTo(Status.Code.PERMISSION_DENIED);
        });
        verifyNoInteractions(loyalty);
    }

    @Test void eachCallerMustSendTheSubjectItOwns() {
        var hotel = as("hotel-service", "HOTEL_SERVICE");
        assertThat(grantCode(hotel, legRequest())).isEqualTo(Status.Code.INVALID_ARGUMENT);
        assertThat(assertThrows(StatusRuntimeException.class, () -> hotel.revokeReviewReward(legRequest())).getStatus().getCode())
                .isEqualTo(Status.Code.INVALID_ARGUMENT);
        for (var provider : List.of(as("transport-service", "TRANSPORT_SERVICE"), as("tour-service", "TOUR_SERVICE"))) {
            assertThat(grantCode(provider, request())).isEqualTo(Status.Code.INVALID_ARGUMENT);
            assertThat(revokeCode(provider)).isEqualTo(Status.Code.INVALID_ARGUMENT);
            assertThat(grantCode(provider, request().toBuilder().setSubjectValue(7).build())).isEqualTo(Status.Code.INVALID_ARGUMENT);
        }
        verifyNoInteractions(loyalty);
        assertThat(counted("INVALID_ARGUMENT", "ORDER_LEG")).isEqualTo(2);
        assertThat(counted("INVALID_ARGUMENT", "HOTEL_BOOKING")).isEqualTo(4);
        assertThat(counted("INVALID_ARGUMENT", "UNRECOGNIZED")).isEqualTo(2);
    }
}
