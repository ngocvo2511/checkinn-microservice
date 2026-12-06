package com.example.orderservice.admin;

import com.example.orderservice.domain.ManualRefundState;
import com.example.orderservice.domain.SagaOutboxEntry;
import com.example.orderservice.order.OrderViews;
import com.example.orderservice.saga.OrderSagaService;
import com.example.orderservice.security.CurrentUser;
import com.example.orderservice.web.ApiException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** Admin attention actions on orders; SecurityConfig admits only the ADMIN role under /api/admin/orders. */
@Slf4j
@RestController
@RequestMapping("/api/admin/orders")
@RequiredArgsConstructor
public class OrderAdminController {

    public record RedrivenCommand(UUID commandId, UUID legId, String step, int attempts, String lastError) {}

    public record RedriveResult(UUID orderId, List<RedrivenCommand> commands) {}

    private final OrderSagaService saga;
    private final OrderAdminQueryService queries;
    private final AdminRefundService refunds;
    private final AdminPaymentService payments;
    private final AdminLoyaltyService loyalty;
    private final AdminAttentionService attentionAcks;

    @GetMapping("/refunds")
    public OrderViews.Page<AdminViews.AdminRefundItem> refundQueue(@RequestParam(defaultValue = "PENDING") String state,
                                                                   @RequestParam(defaultValue = "0") int page,
                                                                   @RequestParam(defaultValue = "20") int size) {
        requireAdmin();
        ManualRefundState parsed;
        try {
            parsed = ManualRefundState.valueOf(state.trim());
        } catch (IllegalArgumentException unknown) {
            throw ApiException.invalid("state", "unknown manual refund state " + state.trim());
        }
        checkPage(page, size);
        return queries.refundQueue(parsed, page, size);
    }

    @PostMapping("/refunds/{requestId}/succeed")
    public AdminViews.AdminRefundItem succeed(@PathVariable UUID requestId, @RequestBody AdminViews.SucceedRequest body) {
        CurrentUser admin = requireAdmin();
        AdminViews.AdminRefundItem item = refunds.succeed(requestId, body == null ? null : body.externalRef(), admin);
        log.info("[MANUAL_REFUND_SUCCEEDED] request {} refund {} by admin {}", requestId, item.refundId(), admin.id());
        return item;
    }

    @PostMapping("/refunds/{requestId}/fail")
    public AdminViews.AdminRefundItem fail(@PathVariable UUID requestId, @RequestBody AdminViews.FailRequest body) {
        CurrentUser admin = requireAdmin();
        AdminViews.AdminRefundItem item = refunds.fail(requestId, body == null ? null : body.reason(), admin);
        log.info("[MANUAL_REFUND_FAILED] request {} refund {} by admin {}", requestId, item.refundId(), admin.id());
        return item;
    }

    @GetMapping("/attention")
    public OrderViews.Page<AdminViews.AdminAttentionOrder> attention(@RequestParam(defaultValue = "0") int page,
                                                                    @RequestParam(defaultValue = "20") int size) {
        requireAdmin();
        checkPage(page, size);
        return queries.attention(page, size);
    }

    @PostMapping("/{orderId}/saga/redrive")
    public RedriveResult redrive(@PathVariable UUID orderId) {
        CurrentUser admin = requireAdmin();
        List<SagaOutboxEntry> redriven = saga.redrive(orderId);
        log.info("[SAGA_REDRIVE] order {} commands {} by admin {}", orderId, redriven.size(), admin.id());
        return new RedriveResult(orderId, redriven.stream().map(e -> new RedrivenCommand(e.getCommandId(), e.getLegId(),
                e.getStep().name(), e.getAttempts(), e.getLastError())).toList());
    }

    @PostMapping("/{orderId}/payments/{paymentId}/resolve")
    public AdminViews.AdminPaymentResolution resolvePayment(@PathVariable UUID orderId, @PathVariable UUID paymentId,
                                                            @RequestBody(required = false) AdminViews.ResolvePaymentRequest body) {
        CurrentUser admin = requireAdmin();
        return payments.resolve(orderId, paymentId, body == null ? null : body.resolution(), body == null ? null : body.note(), admin);
    }

    @PostMapping("/{orderId}/refunds/{refundId}/re-execute")
    public AdminViews.AdminRefundExecution reexecuteRefund(@PathVariable UUID orderId, @PathVariable UUID refundId,
                                                           @RequestBody(required = false) AdminViews.ReexecuteRefundRequest body) {
        CurrentUser admin = requireAdmin();
        return refunds.reexecute(orderId, refundId, body == null ? null : body.executionNo(), admin);
    }

    @PostMapping("/{orderId}/loyalty/redrive")
    public AdminViews.AdminLoyaltyRedrive redriveLoyalty(@PathVariable UUID orderId) {
        return loyalty.redrive(orderId, requireAdmin());
    }

    @PostMapping("/{orderId}/attention/acknowledge")
    public AdminViews.AdminAttentionAck acknowledge(@PathVariable UUID orderId,
                                                    @RequestBody(required = false) AdminViews.AcknowledgeRequest body) {
        CurrentUser admin = requireAdmin();
        return attentionAcks.acknowledge(orderId, body == null ? null : body.note(), admin);
    }

    private static CurrentUser requireAdmin() {
        CurrentUser admin = CurrentUser.require();
        if (!admin.admin()) throw ApiException.forbidden();
        return admin;
    }

    private static void checkPage(int page, int size) {
        if (page < 0) throw ApiException.invalid("page", "must be 0 or more");
        if (size < 1 || size > 50) throw ApiException.invalid("size", "must be 1..50");
    }
}
