package com.example.userservice.controller;

import com.example.userservice.dto.order.*;
import com.example.userservice.security.OrderServiceTokenVerifier;
import com.example.userservice.service.OrderLoyaltyService;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/** Service-to-service only: every call must carry order-service's token scoped to user-service. */
@RestController
@RequestMapping("/api/loyalty-points/orders")
@RequiredArgsConstructor
public class OrderLoyaltyController {
    private final OrderLoyaltyService orders;
    private final OrderServiceTokenVerifier tokens;

    @PostMapping("/reservations")
    public OrderPointsReservationResponse reserve(@RequestBody OrderPointsReserveRequest request,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        tokens.verify(authorization);
        return orders.reserve(request);
    }

    @GetMapping("/reservations/{reservationId}")
    public OrderPointsReservationResponse get(@PathVariable UUID reservationId,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        tokens.verify(authorization);
        return orders.get(reservationId);
    }

    @PostMapping("/reservations/{reservationId}/commit")
    public OrderPointsReservationResponse commit(@PathVariable UUID reservationId, @RequestBody OrderPointsCommitRequest request,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        tokens.verify(authorization);
        return orders.commit(reservationId, request);
    }

    @PostMapping("/reservations/{reservationId}/release")
    public OrderPointsReservationResponse release(@PathVariable UUID reservationId, @RequestBody OrderPointsReleaseRequest request,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        tokens.verify(authorization);
        return orders.release(reservationId, request);
    }

    @PostMapping("/reservations/{reservationId}/returns")
    public OrderPointsReturnResponse returnPoints(@PathVariable UUID reservationId, @RequestBody OrderPointsReturnRequest request,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        tokens.verify(authorization);
        return orders.returnPoints(reservationId, request);
    }

    @PostMapping("/legs/{legId}/earn")
    public OrderPointsEarnResponse earn(@PathVariable UUID legId, @RequestBody OrderPointsEarnRequest request,
            @RequestHeader(value = "Authorization", required = false) String authorization) {
        tokens.verify(authorization);
        return orders.earn(legId, request);
    }
}
