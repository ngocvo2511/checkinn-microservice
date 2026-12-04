package com.example.bookingservice.grpc.interceptor;

import com.checkinn.leg.v1.LegProviderGrpc;
import com.example.bookingservice.security.OrderServiceTokenVerifier;
import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.Status;
import net.devh.boot.grpc.server.interceptor.GrpcGlobalServerInterceptor;

@GrpcGlobalServerInterceptor
public class OrderServiceAuthInterceptor implements ServerInterceptor {

    private static final Metadata.Key<String> AUTHORIZATION = Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);
    private final OrderServiceTokenVerifier verifier;

    public OrderServiceAuthInterceptor(OrderServiceTokenVerifier verifier) {
        this.verifier = verifier;
    }

    @Override
    public <Q, R> ServerCall.Listener<Q> interceptCall(ServerCall<Q, R> call, Metadata headers, ServerCallHandler<Q, R> next) {
        if (!LegProviderGrpc.SERVICE_NAME.equals(call.getMethodDescriptor().getServiceName())) {
            return next.startCall(call, headers);
        }
        Status denied = switch (verifier.verify(headers.get(AUTHORIZATION))) {
            case ACCEPTED -> null;
            case UNAUTHENTICATED -> Status.UNAUTHENTICATED.withDescription("Valid order-service token required");
            case FORBIDDEN -> Status.PERMISSION_DENIED.withDescription("Only order-service may call leg operations");
        };
        if (denied == null) return next.startCall(call, headers);
        call.close(denied, new Metadata());
        return new ServerCall.Listener<>() {};
    }
}
