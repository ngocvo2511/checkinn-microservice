package com.example.transportservice.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class HoldSweeper {

    private static final int BATCH = 500;
    private final SeatInventoryService inventory;

    @Scheduled(fixedDelayString = "${transport.sweeper-delay-ms}", initialDelayString = "${transport.sweeper-delay-ms}")
    public void sweep() {
        try {
            int expired;
            do {
                expired = inventory.sweepExpired(BATCH);
                if (expired > 0) log.info("[SEAT_HOLD_SWEEP] expired={}", expired);
            } while (expired == BATCH);
        } catch (RuntimeException e) {
            log.warn("[SEAT_HOLD_SWEEP] Sweep failed: {}", e.getClass().getSimpleName());
        }
    }
}
