package com.example.regulationsservice.service;

import com.example.regulationsservice.dto.CommissionRateDto;
import com.example.regulationsservice.dto.PointsConversionDto;
import com.example.regulationsservice.dto.RegulationDto;
import com.example.regulationsservice.model.Regulation;
import org.springframework.web.server.ResponseStatusException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import java.math.BigDecimal;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RegulationServiceTest {

    @Test
    void valueAcceptedWithWhitespaceRemainsReadableThroughTheTypedApi() {
        var source=org.mockito.Mockito.mock(RegulationProvider.class);
        when(source.getRegulation("COMMISSION_RATE")).thenReturn(Optional.of(
                new Regulation("COMMISSION_RATE","Synthetic commission"," 0.10 ",null,true,1)));
        assertEquals(new BigDecimal("0.10"),new RegulationService(source).getCommissionRateDto().getCommissionRate());
    }

    @Mock
    private RegulationProvider regulationProvider;

    private RegulationService regulationService;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        regulationService = new RegulationService(regulationProvider);
    }

    @Test
    void shouldReturnCommissionRateFromRegulation() {
        when(regulationProvider.getRegulation("COMMISSION_RATE"))
                .thenReturn(Optional.of(new Regulation("COMMISSION_RATE", "Commission Rate", "0.10", "Default commission rate.", true, 1)));

        CommissionRateDto result = regulationService.getCommissionRateDto();

        assertEquals(new BigDecimal("0.10"), result.getCommissionRate());
    }

    @Test
    void shouldReturnPointsConversionRatesFromRegulations() {
        when(regulationProvider.getRegulation("POINTS_EARN_CONVERSION_RATE"))
                .thenReturn(Optional.of(new Regulation("POINTS_EARN_CONVERSION_RATE", "Points Earn Conversion Rate", "10000", "Default earn rate.", true, 1)));
        when(regulationProvider.getRegulation("POINTS_REDEMPTION_CONVERSION_RATE"))
                .thenReturn(Optional.of(new Regulation("POINTS_REDEMPTION_CONVERSION_RATE", "Points Redemption Conversion Rate", "500", "Default redemption rate.", true, 1)));

        PointsConversionDto result = regulationService.getPointsConversionRatesDto();

        assertEquals(new BigDecimal("10000"), result.getEarnConversionRate());
        assertEquals(new BigDecimal("500"), result.getRedemptionConversionRate());
    }

    @Test
    void shouldThrowWhenCommissionRateIsInvalid() {
        when(regulationProvider.getRegulation("COMMISSION_RATE"))
                .thenReturn(Optional.of(new Regulation("COMMISSION_RATE", "Commission Rate", "invalid", "Bad value.", true, 1)));

        assertThrows(IllegalStateException.class, () -> regulationService.getCommissionRateDto());
    }

    private void stubReward(String value, boolean active) {
        when(regulationProvider.getRegulation("REVIEW_REWARD_POINTS"))
                .thenReturn(Optional.of(new Regulation("REVIEW_REWARD_POINTS", "Review Reward Points", value, null, active, 1)));
    }

    private static RegulationDto rewardRequest(String key, String value) {
        RegulationDto dto = new RegulationDto();
        dto.setRegulationKey(key);
        dto.setName("Synthetic");
        dto.setValue(value);
        dto.setActive(true);
        dto.setVersion(1);
        return dto;
    }

    @Test
    void reviewRewardIsZeroWhenKeyMissing() {
        when(regulationProvider.getRegulation("REVIEW_REWARD_POINTS")).thenReturn(Optional.empty());
        assertEquals(0L, regulationService.getReviewRewardDto().getPoints());
    }

    @Test
    void reviewRewardIsZeroWhenInactive() {
        stubReward("20", false);
        assertEquals(0L, regulationService.getReviewRewardDto().getPoints());
    }

    @Test
    void reviewRewardReadsActiveValues() {
        stubReward("0", true);
        assertEquals(0L, regulationService.getReviewRewardDto().getPoints());
        stubReward("20", true);
        assertEquals(20L, regulationService.getReviewRewardDto().getPoints());
    }

    @Test
    void reviewRewardRejectsInvalidStoredValues() {
        for (String bad : new String[] {"-5", "1.5", "abc", ""}) {
            stubReward(bad, true);
            assertThrows(IllegalStateException.class, () -> regulationService.getReviewRewardDto());
        }
    }

    @Test
    void upsertRejectsNonWholeReviewRewardValues() {
        for (String bad : new String[] {"-1", "1.5", "20.0", "abc", ""}) {
            ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                    () -> regulationService.upsertRegulation("REVIEW_REWARD_POINTS", rewardRequest("REVIEW_REWARD_POINTS", bad), "admin"));
            assertEquals(400, ex.getStatusCode().value());
        }
        verify(regulationProvider, never()).saveRegulation(any(), any());
    }

    @Test
    void holdTimeMustBeAWholeNumberOfMinutesWithinTheLimits() {
        for (String bad : new String[]{null, "", "4", "61", "15.5", "-15", "abc", "100"}) {
            assertThrows(org.springframework.web.server.ResponseStatusException.class,
                    () -> regulationService.upsertRegulation("HOLD_EXPIRY_MINUTES", rewardRequest("HOLD_EXPIRY_MINUTES", bad), "admin"), bad);
        }
        when(regulationProvider.saveRegulation(any(), any())).thenAnswer(call -> call.getArgument(0));
        for (String good : new String[]{"5", " 20 ", "60"})
            regulationService.upsertRegulation("HOLD_EXPIRY_MINUTES", rewardRequest("HOLD_EXPIRY_MINUTES", good), "admin");
    }

    @Test
    void upsertAcceptsWholeReviewRewardValue() {
        when(regulationProvider.saveRegulation(any(), any())).thenAnswer(i -> i.getArgument(0));
        regulationService.upsertRegulation("REVIEW_REWARD_POINTS", rewardRequest("REVIEW_REWARD_POINTS", "20"), "admin");
        verify(regulationProvider).saveRegulation(any(), any());
    }

    @Test
    void upsertOfOtherKeysKeepsDecimalValues() {
        when(regulationProvider.saveRegulation(any(), any())).thenAnswer(i -> i.getArgument(0));
        regulationService.upsertRegulation("COMMISSION_RATE", rewardRequest("COMMISSION_RATE", "1.5"), "admin");
        verify(regulationProvider).saveRegulation(any(), any());
    }
}
