package com.example.orderservice.refund;

import com.example.orderservice.domain.ManualRefundRequest;
import com.example.orderservice.domain.ManualRefundState;
import com.example.orderservice.repository.ManualRefundRequestRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;

/**
 * Default provider: every execution becomes a row in the admin refund queue (A1-A3), and the admin's decision is the
 * provider's answer. A request waiting for an admin is a known state, not an unknown outcome. A rejected manual
 * refund is final, so its FAILURE is not retryable.
 */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "order.refund.provider", havingValue = "manual", matchIfMissing = true)
public class ManualRefundProvider implements RefundProvider {

    private final ManualRefundRequestRepository requests;

    @Override
    public Result execute(Command command) {
        ManualRefundRequest request = requests.findByCommandId(command.providerCommandId())
                .orElseGet(() -> insert(command));
        return answer(request);
    }

    @Override
    public Result query(Command command) {
        return requests.findByCommandId(command.providerCommandId()).map(ManualRefundProvider::answer)
                .orElseGet(() -> Result.unknown("MANUAL_REQUEST_MISSING"));
    }

    private ManualRefundRequest insert(Command command) {
        ManualRefundRequest request = new ManualRefundRequest();
        request.setCommandId(command.providerCommandId());
        request.setRefundId(command.refundId());
        request.setExecutionNo(command.executionNo());
        request.setOrderId(command.orderId());
        request.setAmount(command.amount());
        request.setState(ManualRefundState.PENDING);
        try {
            return requests.save(request);
        } catch (DataIntegrityViolationException concurrentInsert) {
            return requests.findByCommandId(command.providerCommandId()).orElseThrow(() -> concurrentInsert);
        }
    }

    private static Result answer(ManualRefundRequest request) {
        return switch (request.getState()) {
            case PENDING -> Result.pending();
            case SUCCEEDED -> Result.success(request.getExternalRef());
            case FAILED -> Result.failure(request.getFailureReason(), false);
        };
    }
}
