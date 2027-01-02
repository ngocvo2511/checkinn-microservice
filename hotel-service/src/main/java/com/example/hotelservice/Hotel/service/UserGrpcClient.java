package com.example.hotelservice.Hotel.service;

import com.checkinn.user.grpc.GetUserRequest;
import com.checkinn.user.grpc.ReviewRewardRequest;
import com.checkinn.user.grpc.ReviewRewardResult;
import com.checkinn.user.grpc.UserResponse;
import com.checkinn.user.grpc.UserServiceGrpc;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import lombok.RequiredArgsConstructor;
import net.devh.boot.grpc.client.inject.GrpcClient;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class UserGrpcClient {
    private final com.example.hotelservice.security.HotelServiceTokenProvider tokens;
    @GrpcClient("user-service")
    private UserServiceGrpc.UserServiceBlockingStub userStub;

    @org.springframework.beans.factory.annotation.Value("${clients.user-grpc-deadline-ms:5000}")
    private long deadlineMs = 5000;

    // A review page shows ten guests, and the same guests on every page load. A changed name appears within the TTL.
    private final Cache<UUID, String> displayNames = Caffeine.newBuilder()
            .maximumSize(10_000).expireAfterWrite(Duration.ofMinutes(1)).build();

    /** Full name, else username, else null. Unnamed users and failed lookups are not remembered. */
    public String findDisplayName(UUID userId) {
        String known = displayNames.getIfPresent(userId);
        if (known != null) return known;
        // Not Cache.get(key, loader): it holds a lock during the call, so requests would queue behind a stalled user-service.
        UserResponse user = GetUserById(userId);
        if (user == null) return null;
        String name = user.getFullName().isBlank() ? user.getUsername() : user.getFullName();
        if (name.isBlank()) return null;
        displayNames.put(userId, name);
        return name;
    }

    public UserResponse GetUserById(UUID ownerId) {

        GetUserRequest request =
                GetUserRequest.newBuilder()
                        .setId(ownerId.toString())
                        .build();

        if (deadlineMs <= 0) throw new IllegalStateException("User RPC deadline must be positive");
        try {
            io.grpc.Metadata headers=new io.grpc.Metadata();
            headers.put(io.grpc.Metadata.Key.of("authorization",io.grpc.Metadata.ASCII_STRING_MARSHALLER),tokens.authorization());
            return userStub.withInterceptors(io.grpc.stub.MetadataUtils.newAttachHeadersInterceptor(headers))
                    .withDeadlineAfter(deadlineMs, java.util.concurrent.TimeUnit.MILLISECONDS).getUserById(request);
        } catch (io.grpc.StatusRuntimeException ex) {
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,
                    "User profile lookup unavailable");
        }
    }

    /** Status exceptions propagate unchanged: the reward worker maps each gRPC code to retry or park. */
    public ReviewRewardResult grantReviewReward(UUID bookingId, UUID userId, UUID reviewId) {
        return authorizedStub().grantReviewReward(rewardRequest(bookingId, userId, reviewId));
    }

    public ReviewRewardResult revokeReviewReward(UUID bookingId, UUID userId, UUID reviewId) {
        return authorizedStub().revokeReviewReward(rewardRequest(bookingId, userId, reviewId));
    }

    private static ReviewRewardRequest rewardRequest(UUID bookingId, UUID userId, UUID reviewId) {
        return ReviewRewardRequest.newBuilder()
                .setBookingId(bookingId.toString())
                .setUserId(userId.toString())
                .setReviewId(reviewId.toString())
                .build();
    }

    private UserServiceGrpc.UserServiceBlockingStub authorizedStub() {
        if (deadlineMs <= 0) throw new IllegalStateException("User RPC deadline must be positive");
        io.grpc.Metadata headers = new io.grpc.Metadata();
        headers.put(io.grpc.Metadata.Key.of("authorization", io.grpc.Metadata.ASCII_STRING_MARSHALLER), tokens.authorization());
        return userStub.withInterceptors(io.grpc.stub.MetadataUtils.newAttachHeadersInterceptor(headers))
                .withDeadlineAfter(deadlineMs, java.util.concurrent.TimeUnit.MILLISECONDS);
    }
}
