package com.example.orderservice.admin;

import com.example.orderservice.domain.SagaOutboxEntry;
import com.example.orderservice.saga.OrderSagaService;
import com.example.orderservice.security.CurrentUser;
import com.example.orderservice.web.ApiException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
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

    @PostMapping("/{orderId}/saga/redrive")
    public RedriveResult redrive(@PathVariable UUID orderId) {
        CurrentUser admin = CurrentUser.require();
        if (!admin.admin()) throw ApiException.forbidden();
        List<SagaOutboxEntry> redriven = saga.redrive(orderId);
        log.info("[SAGA_REDRIVE] order {} commands {} by admin {}", orderId, redriven.size(), admin.id());
        return new RedriveResult(orderId, redriven.stream().map(e -> new RedrivenCommand(e.getCommandId(), e.getLegId(),
                e.getStep().name(), e.getAttempts(), e.getLastError())).toList());
    }
}
