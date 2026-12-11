package com.example.bookingservice.grpc.interceptor;

import com.checkinn.leg.v1.HotelRooms;
import com.checkinn.leg.v1.LegItem;
import com.checkinn.leg.v1.LegProviderGrpc;
import com.checkinn.leg.v1.QuoteOutcome;
import com.checkinn.leg.v1.QuoteRequest;
import com.example.bookingservice.grpc.server.LegProviderGrpcServer;
import com.example.bookingservice.leg.HotelLegService;
import com.example.bookingservice.leg.LegCommandReceiptRepository;
import com.example.bookingservice.leg.LegCommandReceipts;
import com.example.bookingservice.security.OrderServiceTokenVerifier;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.Server;
import io.grpc.ServerInterceptors;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.stub.MetadataUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OrderServiceAuthInterceptorTest {

    private static final String SECRET = "unit-only-booking-signing-key-not-production-0123456789";
    private static final Metadata.Key<String> AUTHORIZATION = Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);

    private HotelLegService legs;
    private Server server;
    private ManagedChannel channel;

    @BeforeEach
    void setUp() throws Exception {
        legs = mock(HotelLegService.class);
        when(legs.quote(any())).thenReturn(Optional.empty());
        var grpc = new LegProviderGrpcServer(legs, new LegCommandReceipts(mock(LegCommandReceiptRepository.class), Clock.systemUTC()),
                new TransactionTemplate(mock(PlatformTransactionManager.class)), com.example.bookingservice.admission.TestAdmission.disabled());
        var verifier = new OrderServiceTokenVerifier(SECRET, "booking-service", Clock.systemUTC());
        String name = InProcessServerBuilder.generateName();
        server = InProcessServerBuilder.forName(name).directExecutor()
                .addService(ServerInterceptors.intercept(grpc, new OrderServiceAuthInterceptor(verifier))).build().start();
        channel = InProcessChannelBuilder.forName(name).directExecutor().build();
    }

    @AfterEach
    void tearDown() {
        channel.shutdownNow();
        server.shutdownNow();
    }

    private static String token(String secret, String subject, String role, List<String> audience, Duration lifetime) {
        Instant now = Instant.now();
        var claims = JwtClaimsSet.builder().subject(subject).claim("role", role).issuedAt(now).expiresAt(now.plus(lifetime));
        if (audience != null) claims.audience(audience);
        var encoder = new NimbusJwtEncoder(new ImmutableSecret<>(secret.getBytes(StandardCharsets.UTF_8)));
        return "Bearer " + encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims.build())).getTokenValue();
    }

    private static String orderToken() {
        return token(SECRET, "order-service", "ORDER_SERVICE", List.of("booking-service"), Duration.ofMinutes(5));
    }

    private Status.Code quoteWith(String authorization) {
        Metadata headers = new Metadata();
        if (authorization != null) headers.put(AUTHORIZATION, authorization);
        var stub = LegProviderGrpc.newBlockingStub(channel).withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers));
        QuoteRequest request = QuoteRequest.newBuilder().setItem(LegItem.newBuilder().setHotel(HotelRooms.newBuilder()
                .setHotelId(UUID.randomUUID().toString()).setRoomTypeId(UUID.randomUUID().toString())
                .setCheckInDate("2027-01-20").setCheckOutDate("2027-01-23").setQuantity(1).setAdults(2))).build();
        try {
            assertThat(stub.quote(request).getOutcome()).isEqualTo(QuoteOutcome.QUOTE_OUTCOME_NOT_SELLABLE);
            return Status.Code.OK;
        } catch (StatusRuntimeException failure) {
            return failure.getStatus().getCode();
        }
    }

    @Test
    void acceptsOnlyAShortLivedOrderServiceTokenForBookingService() {
        assertThat(quoteWith(orderToken())).isEqualTo(Status.Code.OK);
        verify(legs).quote(any());
    }

    @Test
    void missingForgedOrLongLivedTokensAreUnauthenticated() {
        assertThat(quoteWith(null)).isEqualTo(Status.Code.UNAUTHENTICATED);
        assertThat(quoteWith("Bearer not-a-token")).isEqualTo(Status.Code.UNAUTHENTICATED);
        assertThat(quoteWith(token("another-secret-that-is-long-enough-0123456789abcdef", "order-service", "ORDER_SERVICE",
                List.of("booking-service"), Duration.ofMinutes(5)))).isEqualTo(Status.Code.UNAUTHENTICATED);
        assertThat(quoteWith(token(SECRET, "order-service", "ORDER_SERVICE", List.of("booking-service"), Duration.ofMinutes(6))))
                .isEqualTo(Status.Code.UNAUTHENTICATED);
        verify(legs, never()).quote(any());
    }

    @Test
    void otherIdentitiesAndAudiencesArePermissionDenied() {
        assertThat(quoteWith(token(SECRET, "revenue-service", "REVENUE_SERVICE", List.of("booking-service"), Duration.ofMinutes(5))))
                .isEqualTo(Status.Code.PERMISSION_DENIED);
        assertThat(quoteWith(token(SECRET, "booking-service", "ORDER_SERVICE", List.of("booking-service"), Duration.ofMinutes(5))))
                .isEqualTo(Status.Code.PERMISSION_DENIED);
        assertThat(quoteWith(token(SECRET, "order-service", "BOOKING_SERVICE", List.of("booking-service"), Duration.ofMinutes(5))))
                .isEqualTo(Status.Code.PERMISSION_DENIED);
        assertThat(quoteWith(token(SECRET, "order-service", "ORDER_SERVICE", List.of("transport-service"), Duration.ofMinutes(5))))
                .isEqualTo(Status.Code.PERMISSION_DENIED);
        assertThat(quoteWith(token(SECRET, "order-service", "ORDER_SERVICE", null, Duration.ofMinutes(5))))
                .isEqualTo(Status.Code.PERMISSION_DENIED);
        assertThat(quoteWith(token(SECRET, UUID.randomUUID().toString(), "CUSTOMER", List.of("booking-service"), Duration.ofMinutes(5))))
                .isEqualTo(Status.Code.PERMISSION_DENIED);
        verify(legs, never()).quote(any());
    }

    @Test
    void holdFromARevenueServiceIdentityIsPermissionDenied() {
        Metadata headers = new Metadata();
        headers.put(AUTHORIZATION, token(SECRET, "revenue-service", "REVENUE_SERVICE", List.of("booking-service"), Duration.ofMinutes(5)));
        var stub = LegProviderGrpc.newBlockingStub(channel).withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers));
        var failure = catchThrowableOfType(() -> stub.hold(com.checkinn.leg.v1.HoldRequest.newBuilder()
                .setCommandId(UUID.randomUUID().toString()).build()), StatusRuntimeException.class);
        assertThat(failure.getStatus().getCode()).isEqualTo(Status.Code.PERMISSION_DENIED);
        verify(legs, never()).hold(any());
    }
}
