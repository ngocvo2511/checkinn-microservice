package com.example.transportservice.client;

import com.checkinn.user.grpc.ReviewRewardRequest;
import com.checkinn.user.grpc.ReviewRewardResult;
import com.checkinn.user.grpc.ReviewSubject;
import com.checkinn.user.grpc.UserServiceGrpc;
import com.example.transportservice.security.ServiceTokenProvider;
import io.grpc.Metadata;
import io.grpc.stub.MetadataUtils;
import lombok.RequiredArgsConstructor;
import net.devh.boot.grpc.client.inject.GrpcClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** Status exceptions propagate unchanged: the reward worker maps each gRPC code to retry or park. */
@Component
@RequiredArgsConstructor
public class UserGrpcClient {
    private static final Metadata.Key<String> AUTHORIZATION = Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);

    private final ServiceTokenProvider tokens;
    @GrpcClient("user-service")
    private UserServiceGrpc.UserServiceBlockingStub userStub;
    @Value("${clients.user-grpc-deadline-ms:5000}")
    private long deadlineMs = 5000;

    public ReviewRewardResult grantReviewReward(UUID orderLegId, UUID userId, UUID reviewId) {
        return stub().grantReviewReward(request(orderLegId, userId, reviewId));
    }

    public ReviewRewardResult revokeReviewReward(UUID orderLegId, UUID userId, UUID reviewId) {
        return stub().revokeReviewReward(request(orderLegId, userId, reviewId));
    }

    private static ReviewRewardRequest request(UUID orderLegId, UUID userId, UUID reviewId) {
        return ReviewRewardRequest.newBuilder().setBookingId(orderLegId.toString()).setUserId(userId.toString())
                .setReviewId(reviewId.toString()).setSubject(ReviewSubject.ORDER_LEG).build();
    }

    private UserServiceGrpc.UserServiceBlockingStub stub() {
        if (deadlineMs <= 0) throw new IllegalStateException("User RPC deadline must be positive");
        Metadata headers = new Metadata();
        headers.put(AUTHORIZATION, tokens.authorization());
        return userStub.withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers))
                .withDeadlineAfter(deadlineMs, TimeUnit.MILLISECONDS);
    }
}
