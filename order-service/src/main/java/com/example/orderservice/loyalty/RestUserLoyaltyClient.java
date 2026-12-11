package com.example.orderservice.loyalty;

import com.example.orderservice.security.OrderServiceTokenProvider;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import org.springframework.cloud.client.loadbalancer.LoadBalancerInterceptor;
import org.springframework.cloud.client.loadbalancer.LoadBalancerRequestFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import com.example.orderservice.resilience.CircuitBreakers;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.io.IOException;
import java.net.http.HttpClient;
import java.util.Set;

/** REST client for /api/loyalty-points/orders through Eureka, authenticated with the ORDER_SERVICE service JWT. */
@Slf4j
@Component
public class RestUserLoyaltyClient implements UserLoyaltyClient {

    static final String AUDIENCE = "user-service";
    private static final String BASE = "/api/loyalty-points/orders";
    /** Auth and throttling answers say nothing about the command, which may still be applied once they clear. */
    private static final Set<Integer> UNKNOWN_4XX = Set.of(401, 403, 408, 429);

    private final RestClient client;
    private final LoyaltyProperties properties;
    private final OrderServiceTokenProvider tokens;
    private final ObjectMapper json;
    private final CircuitBreakers breakers;

    public RestUserLoyaltyClient(LoyaltyProperties properties, LoadBalancerClient loadBalancer, OrderServiceTokenProvider tokens,
                                 ObjectMapper json, CircuitBreakers breakers) {
        HttpClient httpClient = HttpClient.newBuilder().connectTimeout(properties.connectTimeout()).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(properties.readTimeout());
        this.client = RestClient.builder().requestFactory(factory)
                .requestInterceptor(new LoadBalancerInterceptor(loadBalancer, new LoadBalancerRequestFactory(loadBalancer)))
                .build();
        this.properties = properties;
        this.tokens = tokens;
        this.json = json;
        this.breakers = breakers;
    }

    @Override
    public LoyaltyCallResult send(LoyaltyRequest request) {
        String path = path(request);
        try {
            return breakers.call(CircuitBreakers.USER_LOYALTY, () -> post(request, path), result -> false,
                    RestUserLoyaltyClient::outage, () -> new LoyaltyCallResult.Unknown(CIRCUIT_OPEN));
        } catch (RestClientResponseException answered) {
            return new LoyaltyCallResult.Unknown("HTTP_" + answered.getStatusCode().value());
        } catch (RuntimeException unreachable) {
            return new LoyaltyCallResult.Unknown(unreachable.getClass().getSimpleName());
        }
    }

    static final String CIRCUIT_OPEN = "CIRCUIT_OPEN";

    /** Only transport errors and 5xx count against the breaker; 4xx answers come from a working user-service. */
    static boolean outage(RuntimeException error) {
        return !(error instanceof RestClientResponseException answered) || answered.getStatusCode().is5xxServerError();
    }

    private LoyaltyCallResult post(LoyaltyRequest request, String path) {
        try {
            JsonNode body = client.post().uri(properties.userServiceUri() + path)
                    .header(HttpHeaders.AUTHORIZATION, tokens.tokenFor(AUDIENCE))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body(request))
                    .retrieve()
                    .body(JsonNode.class);
            return new LoyaltyCallResult.Ok(body == null ? json.createObjectNode() : body);
        } catch (RestClientResponseException answered) {
            int status = answered.getStatusCode().value();
            if (status >= 500 || !answered.getStatusCode().is4xxClientError() || UNKNOWN_4XX.contains(status)) {
                log.warn("[ORDER_LOYALTY_CALL] user-service answered {} for {}", status, path);
                if (answered.getStatusCode().is5xxServerError()) throw answered;
                return new LoyaltyCallResult.Unknown("HTTP_" + status);
            }
            return new LoyaltyCallResult.Rejected(status, code(answered, status));
        } catch (RuntimeException unreachable) {
            log.warn("[ORDER_LOYALTY_CALL] user-service unreachable for {}: {}", path, unreachable.getClass().getSimpleName());
            throw unreachable;
        }
    }

    private String code(RestClientResponseException answered, int status) {
        try {
            JsonNode body = json.readTree(answered.getResponseBodyAsByteArray());
            JsonNode code = body == null ? null : body.get("code");
            if (code != null && code.isTextual() && !code.asText().isBlank()) return code.asText();
        } catch (IOException | RuntimeException unreadable) {
            // fall through to the status
        }
        return "HTTP_" + status;
    }

    static String path(LoyaltyRequest request) {
        return BASE + switch (request) {
            case LoyaltyRequest.Reserve r -> "/reservations";
            case LoyaltyRequest.Commit r -> "/reservations/" + r.reservationId() + "/commit";
            case LoyaltyRequest.Release r -> "/reservations/" + r.reservationId() + "/release";
            case LoyaltyRequest.Return r -> "/reservations/" + r.reservationId() + "/returns";
            case LoyaltyRequest.Earn r -> "/legs/" + r.legId() + "/earn";
        };
    }

    ObjectNode body(LoyaltyRequest request) {
        ObjectNode body = json.createObjectNode();
        body.put("commandId", request.commandId().toString());
        body.put("userId", request.userId().toString());
        body.put("orderId", request.orderId().toString());
        switch (request) {
            case LoyaltyRequest.Reserve r -> {
                body.put("reservationId", r.reservationId().toString());
                body.put("pointsToUse", r.pointsToUse());
                body.put("orderAmount", r.orderAmount());
                body.put("holdExpiresAt", r.holdExpiresAt().toString());
            }
            case LoyaltyRequest.Commit r -> {
                body.put("points", r.points());
                body.put("discountAmount", r.discountAmount());
            }
            case LoyaltyRequest.Release r -> {
            }
            case LoyaltyRequest.Return r -> {
                body.put("legId", r.legId().toString());
                body.put("refundCommandId", r.refundCommandId().toString());
                body.put("points", r.points());
                body.put("discountAmount", r.discountAmount());
            }
            case LoyaltyRequest.Earn r -> body.put("netAmount", r.netAmount());
        }
        return body;
    }
}
