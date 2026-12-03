package com.example.tourservice.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class InventoryJobs {

    private static final int BATCH = 100;
    private final SlotInventoryService inventory;

    @Scheduled(fixedDelayString = "${tour.sweeper-delay-ms}", initialDelayString = "${tour.sweeper-delay-ms}")
    public void sweepExpiredHolds() {
        try {
            int reclaimed = inventory.sweepExpired(BATCH);
            if (reclaimed > 0) log.info("[TOUR_HOLD_SWEEP] reclaimedSlots={}", reclaimed);
        } catch (RuntimeException e) {
            log.warn("[TOUR_HOLD_SWEEP] Sweep failed: {}", e.getClass().getSimpleName());
        }
    }

    @Scheduled(fixedDelayString = "${tour.cutoff-delay-ms}", initialDelayString = "${tour.sweeper-delay-ms}")
    public void finalizeDepartures() {
        try {
            SlotInventoryService.Finalized result;
            do {
                result = inventory.finalizeDue(BATCH);
                if (result.guaranteed() + result.cancelled() > 0)
                    log.info("[TOUR_CUTOFF] guaranteed={} cancelled={}", result.guaranteed(), result.cancelled());
            } while (result.guaranteed() + result.cancelled() == BATCH);
        } catch (RuntimeException e) {
            log.warn("[TOUR_CUTOFF] Finalization failed: {}", e.getClass().getSimpleName());
        }
    }
}
