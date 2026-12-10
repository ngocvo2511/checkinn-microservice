package com.example.orderservice.reminder;

import com.example.orderservice.config.OrderSagaProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnExpression("${order.saga.schedulers-enabled:true} and ${order.reminders.enabled:true}")
public class LegReminderScheduler {

    private static final int MAX_BATCHES = 20;

    private final LegReminderService reminders;
    private final OrderSagaProperties properties;

    @Scheduled(fixedDelayString = "${order.reminders.fixed-delay:PT5M}")
    public void remind() {
        int batchSize = properties.batchSize();
        for (int batch = 0; batch < MAX_BATCHES; batch++) {
            List<UUID> due = reminders.dueLegs(batchSize);
            int handled = 0;
            for (UUID legId : due) {
                try {
                    if (reminders.remind(legId) != LegReminderService.Result.NOT_CLAIMED) handled++;
                } catch (RuntimeException failed) {
                    log.error("[ORDER_LEG_REMINDER_FAILED] leg {}: {}", legId, failed.getClass().getSimpleName(), failed);
                }
            }
            // Locked or failing legs stay due, so only a full batch that made progress is worth another query.
            if (due.size() < batchSize || handled == 0) return;
        }
    }
}
