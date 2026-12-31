package com.example.hotelservice.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;

/**
 * The settings an admin edits in regulations-service. They are read at most once a minute, also when the service does
 * not answer, so an outage neither blocks bookings nor slows each of them down.
 */
@Slf4j
@Component
public class BusinessSettings implements HoldTime {
    static final Duration REUSE = Duration.ofMinutes(1);
    /** The same limits as in regulations-service. A payment link needs three minutes of hold. */
    static final int MIN_HOLD_MINUTES = 5;
    static final int MAX_HOLD_MINUTES = 60;

    record Setting(String regulationKey, String value, boolean active) {}

    private final RestClient regulations;
    private final Clock clock;
    private final int defaultHoldMinutes;
    private final ReentrantLock reading = new ReentrantLock();
    private volatile Map<String, BigDecimal> values = Map.of();
    private volatile boolean current;
    private volatile Instant nextRead = Instant.MIN;

    @Autowired
    public BusinessSettings(@Value("${regulations.service.url:http://localhost:8091}") String url,
                            @Value("${hold.expiry.minutes:15}") int defaultHoldMinutes) {
        this(RestClient.builder().baseUrl(url).requestFactory(timeouts()).build(), Clock.systemUTC(), defaultHoldMinutes);
    }

    BusinessSettings(RestClient regulations, Clock clock, int defaultHoldMinutes) {
        this.regulations = regulations;
        this.clock = clock;
        this.defaultHoldMinutes = defaultHoldMinutes;
    }

    /** The last value that was read, or the default when there is none, it is switched off or it is out of range. */
    @Override
    public int minutes() {
        refresh();
        var value = values.get("HOLD_EXPIRY_MINUTES");
        if (value == null || value.stripTrailingZeros().scale() > 0 || value.compareTo(BigDecimal.valueOf(MIN_HOLD_MINUTES)) < 0
                || value.compareTo(BigDecimal.valueOf(MAX_HOLD_MINUTES)) > 0) return defaultHoldMinutes;
        return value.intValue();
    }

    /** Money for one point earned. Other services apply it, so it is empty when the last read failed. */
    public Optional<BigDecimal> amountPerEarnedPoint() {
        return positive("POINTS_EARN_CONVERSION_RATE");
    }

    /** Discount for one point used. */
    public Optional<BigDecimal> discountPerPoint() {
        return positive("POINTS_REDEMPTION_CONVERSION_RATE");
    }

    /** Points for a published review; empty also when the reward is off. */
    public Optional<BigDecimal> reviewPoints() {
        return positive("REVIEW_REWARD_POINTS");
    }

    private Optional<BigDecimal> positive(String key) {
        refresh();
        return current ? Optional.ofNullable(values.get(key)).filter(v -> v.signum() > 0) : Optional.empty();
    }

    private void refresh() {
        // While one caller reads, the others go on with what is known.
        if (clock.instant().isBefore(nextRead) || !reading.tryLock()) return;
        try {
            if (clock.instant().isBefore(nextRead)) return;
            var found = regulations.get().uri("/api/regulations").retrieve().body(new ParameterizedTypeReference<List<Setting>>() {});
            Map<String, BigDecimal> read = new HashMap<>();
            for (var setting : found == null ? List.<Setting>of() : found) {
                if (setting.active() && setting.regulationKey() != null) number(setting.value()).ifPresent(v -> read.put(setting.regulationKey(), v));
            }
            values = Map.copyOf(read);
            current = true;
        } catch (RuntimeException e) {
            current = false;
            log.warn("[BUSINESS_SETTINGS_UNAVAILABLE] type={}", e.getClass().getSimpleName());
        } finally {
            nextRead = clock.instant().plus(REUSE);
            reading.unlock();
        }
    }

    private static Optional<BigDecimal> number(String value) {
        try {
            return Optional.of(new BigDecimal(value.strip()));
        } catch (NumberFormatException | NullPointerException e) {
            return Optional.empty();
        }
    }

    private static SimpleClientHttpRequestFactory timeouts() {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(1));
        factory.setReadTimeout(Duration.ofSeconds(2));
        return factory;
    }
}
