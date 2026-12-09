package com.example.orderservice.order;

import com.example.orderservice.domain.OrderState;
import com.example.orderservice.security.CurrentUser;
import com.example.orderservice.web.ApiException;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/orders")
@RequiredArgsConstructor
public class OrderController {

    public record ReplaceRequest(JsonNode selection) {}

    public record CancelRequest(Long expectedRefundAmount) {}

    public record PointsRequest(Long points) {}

    private final OrderCheckoutService checkout;
    private final OrderCommandService commands;
    private final OrderQueryService queries;
    private final RefundQuoteService refundQuotes;
    private final OrderPointsService points;

    @PostMapping
    public ResponseEntity<OrderViews.OrderDetail> create(@RequestHeader(value = "Idempotency-Key", required = false) String key,
                                                         @RequestBody OrderCheckoutService.CheckoutRequest request) {
        CurrentUser user = CurrentUser.require();
        OrderCheckoutService.validateKey(key);
        OrderCheckoutService.CheckoutResult result;
        try {
            result = checkout.checkout(user, key, request);
        } catch (DataIntegrityViolationException concurrentSameKey) {
            // A parallel request with this key committed first; answer as a replay of it.
            result = checkout.replay(user, key, request).orElseThrow(() -> concurrentSameKey);
        }
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK).body(result.order());
    }

    @GetMapping
    public OrderViews.Page<OrderViews.OrderSummary> list(@RequestParam(required = false) String state,
                                                          @RequestParam(defaultValue = "0") int page,
                                                          @RequestParam(defaultValue = "20") int size) {
        if (page < 0) throw ApiException.invalid("page", "must be 0 or more");
        if (size < 1 || size > 50) throw ApiException.invalid("size", "must be 1..50");
        return queries.list(CurrentUser.require(), states(state), page, size);
    }

    @GetMapping("/{orderId}")
    public OrderViews.OrderDetail get(@PathVariable UUID orderId) {
        return queries.detail(orderId, CurrentUser.require());
    }

    @PostMapping("/{orderId}/legs/{legId}/replace")
    public OrderViews.OrderDetail replace(@PathVariable UUID orderId, @PathVariable UUID legId, @RequestBody ReplaceRequest request) {
        if (request == null || request.selection() == null || !request.selection().isObject()) {
            throw ApiException.invalid("selection", "is required");
        }
        return commands.replace(orderId, legId, request.selection(), CurrentUser.require());
    }

    @PostMapping("/{orderId}/legs/{legId}/drop")
    public OrderViews.OrderDetail drop(@PathVariable UUID orderId, @PathVariable UUID legId) {
        return commands.drop(orderId, legId, CurrentUser.require());
    }

    @PutMapping("/{orderId}/points")
    public OrderViews.OrderDetail applyPoints(@PathVariable UUID orderId, @RequestBody(required = false) PointsRequest request) {
        if (request == null || request.points() == null || request.points() < 1) throw ApiException.invalid("points", "must be 1 or more");
        return points.apply(orderId, request.points(), CurrentUser.require());
    }

    @DeleteMapping("/{orderId}/points")
    public OrderViews.OrderDetail removePoints(@PathVariable UUID orderId) {
        return points.remove(orderId, CurrentUser.require());
    }

    @PostMapping("/{orderId}/cancel")
    public ResponseEntity<OrderViews.OrderDetail> cancel(@PathVariable UUID orderId,
                                                         @RequestBody(required = false) CancelRequest request) {
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(commands.cancel(orderId, expected(request), CurrentUser.require()));
    }

    @GetMapping("/{orderId}/refund-quote")
    public OrderViews.RefundQuote refundQuote(@PathVariable UUID orderId) {
        return refundQuotes.orderQuote(orderId, CurrentUser.require());
    }

    @GetMapping("/{orderId}/legs/{legId}/refund-quote")
    public OrderViews.RefundQuote legRefundQuote(@PathVariable UUID orderId, @PathVariable UUID legId) {
        return refundQuotes.legQuote(orderId, legId, CurrentUser.require());
    }

    @PostMapping("/{orderId}/legs/{legId}/cancel")
    public ResponseEntity<OrderViews.OrderDetail> cancelLeg(@PathVariable UUID orderId, @PathVariable UUID legId,
                                                            @RequestBody(required = false) CancelRequest request) {
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(commands.cancelLeg(orderId, legId, expected(request), CurrentUser.require()));
    }

    private static Long expected(CancelRequest request) {
        Long expected = request == null ? null : request.expectedRefundAmount();
        if (expected != null && expected < 0) throw ApiException.invalid("expectedRefundAmount", "must be 0 or more");
        return expected;
    }

    private static List<OrderState> states(String raw) {
        List<OrderState> states = new ArrayList<>();
        if (raw == null || raw.isBlank()) return states;
        EnumSet<OrderState> seen = EnumSet.noneOf(OrderState.class);
        for (String part : raw.split(",")) {
            try {
                if (seen.add(OrderState.valueOf(part.trim()))) states.add(OrderState.valueOf(part.trim()));
            } catch (IllegalArgumentException unknown) {
                throw ApiException.invalid("state", "unknown order state " + part.trim());
            }
        }
        return states;
    }
}
