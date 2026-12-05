package com.example.userservice.controller;

import com.example.userservice.dto.order.*;
import com.example.userservice.service.OrderLoyaltyService;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/** Service-to-service only; {@link com.example.userservice.config.OrderLoyaltyAuthConfig} checks the caller first. */
@RestController
@RequestMapping("/api/loyalty-points/orders")
@RequiredArgsConstructor
public class OrderLoyaltyController {
    private final OrderLoyaltyService orders;

    @PostMapping("/reservations")
    public OrderPointsReservationResponse reserve(@RequestBody OrderPointsReserveRequest request) {
        return orders.reserve(request);
    }

    @GetMapping("/reservations/{reservationId}")
    public OrderPointsReservationResponse get(@PathVariable UUID reservationId) {
        return orders.get(reservationId);
    }

    @PostMapping("/reservations/{reservationId}/commit")
    public OrderPointsReservationResponse commit(@PathVariable UUID reservationId, @RequestBody OrderPointsCommitRequest request) {
        return orders.commit(reservationId, request);
    }

    @PostMapping("/reservations/{reservationId}/release")
    public OrderPointsReservationResponse release(@PathVariable UUID reservationId, @RequestBody OrderPointsReleaseRequest request) {
        return orders.release(reservationId, request);
    }

    @PostMapping("/reservations/{reservationId}/returns")
    public OrderPointsReturnResponse returnPoints(@PathVariable UUID reservationId, @RequestBody OrderPointsReturnRequest request) {
        return orders.returnPoints(reservationId, request);
    }

    @PostMapping("/legs/{legId}/earn")
    public OrderPointsEarnResponse earn(@PathVariable UUID legId, @RequestBody OrderPointsEarnRequest request) {
        return orders.earn(legId, request);
    }
}
