package com.example.userservice.service;

import com.example.userservice.exception.OtpRateLimitedException;
import com.example.userservice.model.Otp;
import com.example.userservice.model.OtpFailureLog;
import com.example.userservice.model.OtpIssueLog;
import com.example.userservice.repository.OtpFailureLogRepository;
import com.example.userservice.repository.OtpIssueLogRepository;
import com.example.userservice.repository.OtpRepository;
import com.example.userservice.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class OtpServiceTest {
    private static final String EMAIL = "Synthetic@Example.invalid";

    private final OtpRepository otps = mock(OtpRepository.class);
    private final OtpIssueLogRepository issues = mock(OtpIssueLogRepository.class);
    private final OtpFailureLogRepository failures = mock(OtpFailureLogRepository.class);
    private final List<OtpIssueLog> issueRows = new ArrayList<>();
    private final List<OtpFailureLog> failureRows = new ArrayList<>();
    private final MutableClock clock = new MutableClock();
    private final RabbitTemplate rabbit = mock(RabbitTemplate.class);
    private final UserRepository users = mock(UserRepository.class);
    private final OtpService service = new OtpService(otps, rabbit, issues, failures, users, clock);

    OtpServiceTest() {
        when(users.existsByEmail(anyString())).thenReturn(true);
        when(issues.save(any())).thenAnswer(call -> {
            issueRows.add(call.getArgument(0));
            return call.getArgument(0);
        });
        when(issues.findByEmailHashAndIssuedAtAfterOrderByIssuedAtAsc(anyString(), any())).thenAnswer(call ->
                issueRows.stream().filter(r -> r.getEmailHash().equals(call.getArgument(0)) && r.getIssuedAt().isAfter(call.getArgument(1))).toList());
        when(failures.save(any())).thenAnswer(call -> {
            failureRows.add(call.getArgument(0));
            return call.getArgument(0);
        });
        when(failures.findByEmailHashAndFailedAtAfterOrderByFailedAtAsc(anyString(), any())).thenAnswer(call ->
                failureRows.stream().filter(r -> r.getEmailHash().equals(call.getArgument(0)) && r.getFailedAt().isAfter(call.getArgument(1))).toList());
    }

    @Test void anEmailWithoutAnAccountGetsNoCodeButTheSameLimits() {
        when(users.existsByEmail(EMAIL)).thenReturn(false);
        service.generateAndSendOtp(EMAIL);
        verifyNoInteractions(otps, rabbit);
        assertThrows(OtpRateLimitedException.class, () -> service.generateAndSendOtp(EMAIL));
        assertFalse(service.verifyOtp(EMAIL, "123456"));
    }

    @Test void secondCodeWithinCooldownIsRefusedWithRetryAfter() {
        service.generateAndSendOtp(EMAIL);
        clock.advance(Duration.ofSeconds(20));
        var limited = assertThrows(OtpRateLimitedException.class, () -> service.generateAndSendOtp(EMAIL));
        assertTrue(limited.getRetryAfterSeconds() >= 40 && limited.getRetryAfterSeconds() <= 41);
        assertEquals(1, issueRows.size());
        clock.advance(Duration.ofSeconds(41));
        assertDoesNotThrow(() -> service.generateAndSendOtp(EMAIL));
    }

    @Test void sixthCodeInAnHourIsRefusedUntilTheOldestLeavesTheWindow() {
        for (int i = 0; i < 5; i++) {
            service.generateAndSendOtp(EMAIL);
            clock.advance(Duration.ofMinutes(2));
        }
        var limited = assertThrows(OtpRateLimitedException.class, () -> service.generateAndSendOtp(EMAIL));
        assertTrue(limited.getRetryAfterSeconds() > 40 * 60 && limited.getRetryAfterSeconds() <= 51 * 60);
        clock.advance(Duration.ofMinutes(51));
        assertDoesNotThrow(() -> service.generateAndSendOtp(EMAIL));
    }

    @Test void limitsAreKeyedOnNormalizedEmailAndStoreOnlyAHash() {
        service.generateAndSendOtp(EMAIL);
        assertThrows(OtpRateLimitedException.class, () -> service.generateAndSendOtp("  synthetic@example.invalid "));
        assertEquals(64, issueRows.getFirst().getEmailHash().length());
        assertFalse(issueRows.getFirst().getEmailHash().contains("synthetic"));
        assertDoesNotThrow(() -> service.generateAndSendOtp("other@example.invalid"));
    }

    @Test void tenFailuresInAnHourRefuseEvenTheCorrectCodeAndResendDoesNotResetThem() {
        when(otps.findAllForUpdate(EMAIL)).thenAnswer(call -> List.of(otp("123456", 0)));
        for (int i = 0; i < 10; i++) {
            assertFalse(service.verifyOtp(EMAIL, "000000"));
            if (i % 5 == 4) {
                clock.advance(Duration.ofSeconds(61));
                service.generateAndSendOtp(EMAIL);
            }
        }
        assertEquals(10, failureRows.size());
        assertThrows(OtpRateLimitedException.class, () -> service.verifyOtp(EMAIL, "123456"));
        clock.advance(Duration.ofMinutes(61));
        assertTrue(service.verifyOtp(EMAIL, "123456"));
    }

    @Test void successfulVerificationRecordsNoFailure() {
        when(otps.findAllForUpdate(EMAIL)).thenAnswer(call -> List.of(otp("123456", 0)));
        assertTrue(service.verifyOtp(EMAIL, "123456"));
        assertTrue(failureRows.isEmpty());
    }

    @Test void pruneDeletesRowsOlderThanTheWindow() {
        service.pruneLimitLogs();
        verify(issues).deleteOlderThan(LocalDateTime.now(clock).minus(OtpService.WINDOW));
        verify(failures).deleteOlderThan(LocalDateTime.now(clock).minus(OtpService.WINDOW));
    }

    @Test void issueAndVerifyTakeThePerEmailLockBeforeReadingTheLogs() {
        when(otps.findAllForUpdate(EMAIL)).thenReturn(List.of());
        var order = inOrder(issues, failures);
        service.generateAndSendOtp(EMAIL);
        service.verifyOtp(EMAIL, "000000");
        order.verify(issues).lockEmail(anyString());
        order.verify(issues).findByEmailHashAndIssuedAtAfterOrderByIssuedAtAsc(anyString(), any());
        order.verify(issues).lockEmail(anyString());
        order.verify(failures).findByEmailHashAndFailedAtAfterOrderByFailedAtAsc(anyString(), any());
    }

    private Otp otp(String code, int attempts) {
        return Otp.builder().otpCode(code).isVerified(false).attemptCount(attempts)
                .expiryTime(LocalDateTime.now(clock).plusMinutes(5)).build();
    }

    static class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-01-01T00:00:00Z");
        void advance(Duration by) { now = now.plus(by); }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }
}
