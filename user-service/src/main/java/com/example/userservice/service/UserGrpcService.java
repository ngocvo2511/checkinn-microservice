package com.example.userservice.service;

import com.checkinn.user.grpc.LoginRequest;
import com.checkinn.user.grpc.ReviewRewardRequest;
import com.checkinn.user.grpc.ReviewRewardResult;
import com.checkinn.user.grpc.ReviewSubject;
import com.example.userservice.model.ReviewRewardSubject;
import com.checkinn.user.grpc.GetUserRequest;
import com.checkinn.user.grpc.UserResponse;
import com.checkinn.user.grpc.UserRole;
import com.checkinn.user.grpc.UserServiceGrpc;
import com.example.userservice.contract.UuidContract;
import com.example.userservice.model.Role;
import com.example.userservice.model.User;
import com.example.userservice.model.UserProfile;
import com.example.userservice.regulations.RegulationUnavailableException;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;
import lombok.RequiredArgsConstructor;
import net.devh.boot.grpc.server.service.GrpcService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;


@GrpcService
@RequiredArgsConstructor
public class UserGrpcService extends UserServiceGrpc.UserServiceImplBase {

    private static final Logger logger = LoggerFactory.getLogger(UserGrpcService.class);

    private final UserService userService;
    private final ReviewRewardService reviewRewardService;
    private final io.micrometer.core.instrument.MeterRegistry meterRegistry;

    @Override
    public void registerUser(com.checkinn.user.grpc.RegisterRequest request,
                             StreamObserver<UserResponse> responseObserver) {

        logger.info("[gRPC_REGISTER] Register request received");

        try {
            User user = userService.registerUser(
                    com.example.userservice.dto.RegisterRequest.builder()
                            .username(request.getUsername())
                            .email(request.getEmail())
                            .password(request.getPassword())
                            .fullName(request.getFullName())
                            .build(),
                    (request.getRole()== UserRole.OWNER) ? Role.OWNER : Role.CUSTOMER
            );

            logger.info("[gRPC_REGISTER] User registered successfully via gRPC - userId: {}", user.getId());

            UserResponse response = UserResponse.newBuilder()
                    .setId(String.valueOf(user.getId()))
                    .setUsername(user.getUsername())
                    .setEmail(user.getEmail())
                    .setFullName(fullName(user))
                    .setRole(user.getRole().name())
                    .build();

            responseObserver.onNext(response);
            responseObserver.onCompleted();

        } catch (com.example.userservice.security.SessionStoreUnavailableException e) {
            responseObserver.onError(Status.UNAVAILABLE.withDescription("Session verification unavailable").asRuntimeException());
        } catch (Exception e) {
            if (dependencyUnavailable(e, responseObserver)) return;
            logger.warn("[gRPC_REGISTER] Registration rejected - errorType: {}", e.getClass().getSimpleName());
            responseObserver.onError(
                Status.INVALID_ARGUMENT
                    .withDescription(com.example.userservice.exception.UserBusinessException.publicMessage(e, "Request rejected"))
                    .asRuntimeException()
            );
        }
    }


    @Override
    public void getUserById(GetUserRequest request,
                            StreamObserver<UserResponse> responseObserver) {

        if (!com.example.userservice.security.UserRpcAccess.canRead(request.getId())) {
            responseObserver.onError(Status.PERMISSION_DENIED.withDescription("User profile access denied").asRuntimeException());
            return;
        }

        try {
            User user = userService.getUserById(UUID.fromString(request.getId()));

            // Refresh must not mint a token for a locked account; other callers keep the existing contract.
            if (com.example.userservice.security.UserRpcAccess.isAuthService() && !Boolean.TRUE.equals(user.getIsActive())) {
                responseObserver.onError(Status.FAILED_PRECONDITION.withDescription("User inactive").asRuntimeException());
                return;
            }

            UserResponse response = UserResponse.newBuilder()
                    .setId(String.valueOf(user.getId()))
                    .setUsername(user.getUsername())
                    .setEmail(user.getEmail())
                    .setFullName(fullName(user))
                    .setRole(user.getRole().name())
                    .build();

            responseObserver.onNext(response);
            responseObserver.onCompleted();

        } catch (com.example.userservice.security.SessionStoreUnavailableException e) {
            responseObserver.onError(Status.UNAVAILABLE.withDescription("Session verification unavailable").asRuntimeException());
        } catch (Exception e) {
            if (dependencyUnavailable(e, responseObserver)) return;
            logger.warn("[gRPC_GET_USER_BY_ID_ERROR] Profile request rejected - errorType: {}", e.getClass().getSimpleName());
            responseObserver.onError(
                Status.NOT_FOUND
                    .withDescription(com.example.userservice.exception.UserBusinessException.publicMessage(e, "Request rejected"))
                    .asRuntimeException()
            );
        }
    }

    @Override
    public void loginUser(LoginRequest request,
                          StreamObserver<UserResponse> responseObserver) {

        logger.info("[gRPC_LOGIN] Login request received");

        try {
            var result = userService.login(
                    request.getUsernameOrEmail(),
                    request.getPassword()
            );

            User user = result.getUser();
            UserProfile profile = result.getProfile();

            logger.info("[gRPC_LOGIN] User authenticated successfully via gRPC - userId: {}, role: {}",
                    user.getId(), user.getRole().name());

            UserResponse.Builder res = UserResponse.newBuilder()
                    .setId(String.valueOf(user.getId()))
                    .setUsername(user.getUsername())
                    .setEmail(user.getEmail())
                    .setRole(user.getRole().name())
                    .setSessionGeneration(result.getSessionGeneration());

            if (profile != null && profile.getFullName() != null) {
                res.setFullName(profile.getFullName());
            } else {
                res.setFullName("");
            }

            responseObserver.onNext(res.build());
            responseObserver.onCompleted();

        } catch (com.example.userservice.security.SessionStoreUnavailableException e) {
            responseObserver.onError(Status.UNAVAILABLE.withDescription("Session verification unavailable").asRuntimeException());
        } catch (Exception e) {
            if (dependencyUnavailable(e, responseObserver)) return;
            logger.warn("[gRPC_LOGIN] Login rejected - errorType: {}", e.getClass().getSimpleName());
            responseObserver.onError(
                Status.UNAUTHENTICATED
                    .withDescription(com.example.userservice.exception.UserBusinessException.publicMessage(e, "Request rejected"))
                    .asRuntimeException()
            );
        }
    }

    @Override
    public void resetPassword(com.checkinn.user.grpc.ResetPasswordRequest request,
                             StreamObserver<com.google.protobuf.Empty> responseObserver) {

        try {
            userService.resetPassword(request.getEmail(), request.getNewPassword());

            responseObserver.onNext(com.google.protobuf.Empty.getDefaultInstance());
            responseObserver.onCompleted();

        } catch (com.example.userservice.security.SessionStoreUnavailableException e) {
            responseObserver.onError(Status.UNAVAILABLE.withDescription("Session verification unavailable").asRuntimeException());
        } catch (Exception e) {
            if (dependencyUnavailable(e, responseObserver)) return;
            logger.warn("[gRPC_RESET_PASSWORD_ERROR] Reset rejected - errorType: {}",e.getClass().getSimpleName());
            responseObserver.onError(Status.INVALID_ARGUMENT.withDescription("Password reset could not be completed").asRuntimeException());
        }
    }

    @Override
    public void grantReviewReward(ReviewRewardRequest request, StreamObserver<ReviewRewardResult> responseObserver) {
        reviewReward("GRANT", request, responseObserver, reviewRewardService::grantReviewReward);
    }

    @Override
    public void revokeReviewReward(ReviewRewardRequest request, StreamObserver<ReviewRewardResult> responseObserver) {
        reviewReward("REVOKE", request, responseObserver, reviewRewardService::revokeReviewReward);
    }

    private void reviewReward(String action, ReviewRewardRequest request, StreamObserver<ReviewRewardResult> responseObserver,
                              ReviewRewardCommand command) {
        ReviewRewardSubject owned = com.example.userservice.security.UserRpcAccess.reviewSubjectOwnedByCaller();
        if (owned == null) {
            responseObserver.onError(Status.PERMISSION_DENIED.withDescription("RPC not permitted for this identity").asRuntimeException());
            return;
        }
        String subjectTag = subjectTag(request.getSubject());
        if (!owned.name().equals(subjectTag)) {
            reviewRewardFailed(action, subjectTag, Status.INVALID_ARGUMENT.withDescription("Review subject does not match the calling service"), responseObserver);
            return;
        }
        UUID userId;
        UUID bookingId;
        try {
            bookingId = UuidContract.required(request.getBookingId());
            userId = UuidContract.required(request.getUserId());
            UuidContract.required(request.getReviewId());
        } catch (IllegalArgumentException e) {
            reviewRewardFailed(action, subjectTag, Status.INVALID_ARGUMENT.withDescription("Canonical booking, user and review UUIDs required"), responseObserver);
            return;
        }
        try {
            ReviewRewardOutcome outcome = command.apply(userId, bookingId, owned);
            countReviewReward(outcome.kind().name(), subjectTag);
            // Outcome only: a log line must never pair the booking with the guest.
            logger.info("[gRPC_REVIEW_REWARD] {} completed - outcome: {}", action, outcome.kind());
            responseObserver.onNext(ReviewRewardResult.newBuilder().setOutcome(outcome.kind().name()).setPoints(outcome.points()).build());
            responseObserver.onCompleted();
        } catch (RegulationUnavailableException e) {
            reviewRewardFailed(action, subjectTag, Status.UNAVAILABLE.withDescription("Review reward amount unavailable"), responseObserver);
        } catch (ResponseStatusException e) {
            Status status = e.getStatusCode().value() == 409
                    ? Status.FAILED_PRECONDITION.withDescription("Loyalty ledger requires reconciliation")
                    : e.getStatusCode().is5xxServerError() ? Status.UNAVAILABLE.withDescription("Loyalty ledger temporarily unavailable")
                    : Status.INVALID_ARGUMENT.withDescription("Request rejected");
            reviewRewardFailed(action, subjectTag, status, responseObserver);
        } catch (ArithmeticException e) {
            reviewRewardFailed(action, subjectTag, Status.FAILED_PRECONDITION.withDescription("Loyalty ledger requires reconciliation"), responseObserver);
        } catch (IllegalArgumentException e) {
            reviewRewardFailed(action, subjectTag, Status.INVALID_ARGUMENT.withDescription("Request rejected"), responseObserver);
        } catch (Exception e) {
            if (dependencyUnavailable(e, responseObserver)) {
                countReviewReward(Status.Code.UNAVAILABLE.name(), subjectTag);
                return;
            }
            logger.error("[gRPC_REVIEW_REWARD] {} failed - errorType: {}", action, e.getClass().getSimpleName());
            reviewRewardFailed(action, subjectTag, Status.INTERNAL.withDescription("Review reward could not be processed"), responseObserver);
        }
    }

    @FunctionalInterface
    public interface ReviewRewardCommand {
        ReviewRewardOutcome apply(UUID userId, UUID bookingId, ReviewRewardSubject subject);
    }

    /** UNSPECIFIED is what hotel-service builds without the field send, so it means a hotel booking. */
    private static String subjectTag(ReviewSubject subject) {
        return switch (subject) {
            case REVIEW_SUBJECT_UNSPECIFIED -> ReviewRewardSubject.HOTEL_BOOKING.name();
            case ORDER_LEG -> ReviewRewardSubject.ORDER_LEG.name();
            default -> "UNRECOGNIZED";
        };
    }

    private void reviewRewardFailed(String action, String subjectTag, Status status, StreamObserver<?> responseObserver) {
        countReviewReward(status.getCode().name(), subjectTag);
        logger.warn("[gRPC_REVIEW_REWARD] {} rejected - status: {}", action, status.getCode());
        responseObserver.onError(status.asRuntimeException());
    }

    private void countReviewReward(String outcome, String subjectTag) {
        meterRegistry.counter("loyalty.review_rewards", "outcome", outcome, "subject", subjectTag).increment();
    }

    private static String fullName(User user) {
        UserProfile profile = user.getProfile();
        return profile == null || profile.getFullName() == null ? "" : profile.getFullName();
    }

    private static boolean dependencyUnavailable(Exception failure, StreamObserver<?> observer) {
        // Delivery failures can be wrapped by the service; inspect causes without exposing payloads.
        Throwable cause = failure;
        for (int depth = 0; cause != null && depth < 16; depth++, cause = cause.getCause()) {
            if (cause instanceof org.springframework.dao.DataAccessException
                    || cause instanceof org.springframework.transaction.TransactionException
                    || cause instanceof org.springframework.amqp.AmqpException
                    || cause instanceof java.sql.SQLException
                    || cause instanceof com.example.userservice.security.SessionStoreUnavailableException) {
                logger.error("[gRPC_DEPENDENCY_UNAVAILABLE] Account operation failed - errorType: {}",
                        cause.getClass().getSimpleName());
                observer.onError(Status.UNAVAILABLE.withDescription("Account service temporarily unavailable").asRuntimeException());
                return true;
            }
        }
        return false;
    }
}
