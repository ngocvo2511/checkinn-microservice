package com.example.regulationsservice.service;

import com.example.regulationsservice.dto.CommissionRateDto;
import com.example.regulationsservice.dto.PointsConversionDto;
import com.example.regulationsservice.dto.RegulationDto;
import com.example.regulationsservice.dto.RegulationSnapshotDto;
import com.example.regulationsservice.dto.ReviewRewardDto;
import com.example.regulationsservice.model.Regulation;
import com.example.regulationsservice.model.RegulationSnapshot;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

@Service
@Slf4j
public class RegulationService {

    private static final String COMMISSION_RATE_KEY = "COMMISSION_RATE";
    private static final String POINTS_EARN_CONVERSION_RATE_KEY = "POINTS_EARN_CONVERSION_RATE";
    private static final String POINTS_REDEMPTION_CONVERSION_RATE_KEY = "POINTS_REDEMPTION_CONVERSION_RATE";
    private static final String REVIEW_REWARD_POINTS_KEY = "REVIEW_REWARD_POINTS";
    private static final String HOLD_EXPIRY_MINUTES_KEY = "HOLD_EXPIRY_MINUTES";
    private static final int MIN_HOLD_MINUTES = 5;
    private static final int MAX_HOLD_MINUTES = 60;
    private static final java.util.regex.Pattern WHOLE_NUMBER = java.util.regex.Pattern.compile("^\\d+$");

    private final RegulationProvider regulationProvider;

    public RegulationService(RegulationProvider regulationProvider) {
        this.regulationProvider = regulationProvider;
    }

    public List<RegulationDto> listRegulations() {
        List<RegulationDto> regulations = regulationProvider.getAllRegulations().stream()
                .map(RegulationService::toDto)
                .collect(Collectors.toList());
        log.info("[REGULATION_SERVICE_LIST] Loaded regulations from provider - count: {}", regulations.size());
        return regulations;
    }

    public Optional<RegulationDto> findRegulation(String regulationKey) {
        log.debug("[REGULATION_SERVICE_GET]");
        return regulationProvider.getRegulation(regulationKey)
                .map(RegulationService::toDto)
                .map(dto -> {
                    log.debug("[REGULATION_SERVICE_FOUND]");
                    return dto;
                });
    }

    public RegulationDto upsertRegulation(String regulationKey, RegulationDto request, String changedBy) {
        log.info("[REGULATION_WRITE_REQUESTED]");
        if (REVIEW_REWARD_POINTS_KEY.equals(regulationKey)
                && (request.getValue() == null || !WHOLE_NUMBER.matcher(request.getValue().trim()).matches())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "REVIEW_REWARD_POINTS must be a whole number of points >= 0");
        }
        if (HOLD_EXPIRY_MINUTES_KEY.equals(regulationKey) && !validHoldMinutes(request.getValue())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "HOLD_EXPIRY_MINUTES must be a whole number from " + MIN_HOLD_MINUTES + " to " + MAX_HOLD_MINUTES);
        }
        Regulation regulation = new Regulation(
                regulationKey,
                request.getName(),
                request.getValue(),
                request.getDescription(),
                request.isActive(),
                request.getVersion()
        );

        Regulation saved = regulationProvider.saveRegulation(regulation, changedBy);
        log.info("[REGULATION_WRITE_COMMITTED] version={}", saved.getVersion());
        return toDto(saved);
    }

    @Transactional(readOnly = true)
    public List<RegulationSnapshotDto> listSnapshots() {
            List<RegulationSnapshotDto> snapshots = regulationProvider.getSnapshots().stream()
                    .map(RegulationService::toSnapshotDto)
                    .collect(Collectors.toList());
            log.info("[REGULATION_SERVICE_SNAPSHOTS] Loaded snapshots - count: {}", snapshots.size());
            return snapshots;
    }

    private static boolean validHoldMinutes(String value) {
        String trimmed = value == null ? "" : value.trim();
        if (trimmed.length() > 2 || !WHOLE_NUMBER.matcher(trimmed).matches()) return false;
        int minutes = Integer.parseInt(trimmed);
        return minutes >= MIN_HOLD_MINUTES && minutes <= MAX_HOLD_MINUTES;
    }

    public CommissionRateDto getCommissionRateDto() {
        BigDecimal commissionRate = getRegulationValueAsDecimal(COMMISSION_RATE_KEY);
        log.debug("[REGULATION_SERVICE_TYPED_COMMISSION]");
        return new CommissionRateDto(commissionRate);
    }

    public PointsConversionDto getPointsConversionRatesDto() {
        BigDecimal earnRate = getRegulationValueAsDecimal(POINTS_EARN_CONVERSION_RATE_KEY);
        BigDecimal redemptionRate = getRegulationValueAsDecimal(POINTS_REDEMPTION_CONVERSION_RATE_KEY);
        log.debug("[REGULATION_SERVICE_TYPED_POINTS]");
        return new PointsConversionDto(earnRate, redemptionRate);
    }

    public ReviewRewardDto getReviewRewardDto() {
        long points = regulationProvider.getRegulation(REVIEW_REWARD_POINTS_KEY)
                .filter(Regulation::isActive)
                .map(Regulation::getValue)
                .map(this::parseRewardPoints)
                .orElse(0L);
        log.debug("[REGULATION_SERVICE_TYPED_REVIEW_REWARD]");
        return new ReviewRewardDto(points);
    }

    private long parseRewardPoints(String value) {
        String trimmed = value == null ? "" : value.trim();
        if (!WHOLE_NUMBER.matcher(trimmed).matches()) {
            throw new IllegalStateException("Regulation value is not a valid whole number");
        }
        try {
            return Long.parseLong(trimmed);
        } catch (NumberFormatException ex) {
            throw new IllegalStateException("Regulation value is not a valid whole number");
        }
    }

    public void refreshCache() {
        log.info("[REGULATION_SERVICE_REFRESH] Refreshing regulation cache");
        regulationProvider.refreshCache();
        log.info("[REGULATION_SERVICE_REFRESH] Regulation cache refreshed");
    }

    private BigDecimal getRegulationValueAsDecimal(String regulationKey) {
        log.debug("[REGULATION_SERVICE_PARSE]");
        return regulationProvider.getRegulation(regulationKey)
                .filter(Regulation::isActive)
                .map(Regulation::getValue)
                .map(value -> parseDecimalValue(value, regulationKey))
                .orElseThrow(() -> new IllegalStateException("Active regulation not found for key: " + regulationKey));
    }

    private BigDecimal parseDecimalValue(String value, String regulationKey) {
        try {
            return new BigDecimal(value.trim());
        } catch (NumberFormatException ex) {
            throw new IllegalStateException("Regulation value is not a valid decimal");
        }
    }

    private static RegulationDto toDto(Regulation regulation) {
        RegulationDto dto = new RegulationDto();
        dto.setRegulationKey(regulation.getRegulationKey());
        dto.setName(regulation.getName());
        dto.setValue(regulation.getValue());
        dto.setDescription(regulation.getDescription());
        dto.setActive(regulation.isActive());
        dto.setVersion(regulation.getVersion());
        return dto;
    }

    private static RegulationSnapshotDto toSnapshotDto(RegulationSnapshot snapshot) {
        RegulationSnapshotDto dto = new RegulationSnapshotDto();
        dto.setRegulationKey(snapshot.getRegulationKey());
        dto.setRegulationName(snapshot.getRegulationName());
        dto.setVersion(snapshot.getVersion());
        dto.setSourceUser(snapshot.getSourceUser());
        dto.setAppliedAt(snapshot.getAppliedAt());
        dto.setSnapshotData(snapshot.getSnapshotData());
        return dto;
    }
}
