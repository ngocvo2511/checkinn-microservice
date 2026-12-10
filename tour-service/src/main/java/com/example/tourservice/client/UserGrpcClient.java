package com.example.tourservice.client;

import com.checkinn.user.grpc.ReviewRewardRequest;
import com.checkinn.user.grpc.ReviewRewardResult;
import com.checkinn.user.grpc.ReviewSubject;
import com.checkinn.user.grpc.UserServiceGrpc;
import com.example.tourservice.security.TourServiceTokenProvider;
import io.grpc.Metadata;
import io.grpc.stub.MetadataUtils;
import net.devh.boot.grpc.client.inject.GrpcClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** Status exceptions propagate unchanged: the reward worker maps each gRPC code to retry or park. */
@Component
public class UserGrpcClient {

    private static final Metadata.Key<String> AUTHORIZATION = Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);

    private final TourServiceTokenProvider tokens;
    private final long deadlineMs;

    @GrpcClient("user-service")
    private UserServiceGrpc.UserServiceBlockingStub userStub;

    public UserGrpcClient(TourServiceTokenProvider tokens, @Value("${clients.user-grpc-deadline-ms:5000}") long deadlineMs) {
        if (deadlineMs <= 0) throw new IllegalStateException("clients.user-grpc-deadline-ms must be positive");
        this.tokens = tokens;
        this.deadlineMs = deadlineMs;
    }

    public ReviewRewardResult grantReviewReward(UUID orderLegId, UUID userId, UUID reviewId) {
        return authorizedStub().grantReviewReward(request(orderLegId, userId, reviewId));
    }

    public ReviewRewardResult revokeReviewReward(UUID orderLegId, UUID userId, UUID reviewId) {
        return authorizedStub().revokeReviewReward(request(orderLegId, userId, reviewId));
    }

    private static ReviewRewardRequest request(UUID orderLegId, UUID userId, UUID reviewId) {
        return ReviewRewardRequest.newBuilder().setBookingId(orderLegId.toString()).setUserId(userId.toString())
                .setReviewId(reviewId.toString()).setSubject(ReviewSubject.ORDER_LEG).build();
    }

    private UserServiceGrpc.UserServiceBlockingStub authorizedStub() {
        Metadata headers = new Metadata();
        headers.put(AUTHORIZATION, tokens.authorization());
        return userStub.withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers))
                .withDeadlineAfter(deadlineMs, TimeUnit.MILLISECONDS);
    }
}
