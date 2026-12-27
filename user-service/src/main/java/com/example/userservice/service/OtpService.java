package com.example.userservice.service;

import com.example.userservice.config.RabbitMQConfig;
import com.example.userservice.model.Otp;
import com.example.userservice.model.OtpEmailEvent;
import com.example.userservice.exception.OtpRateLimitedException;
import com.example.userservice.model.OtpFailureLog;
import com.example.userservice.model.OtpIssueLog;
import com.example.userservice.repository.OtpFailureLogRepository;
import com.example.userservice.repository.OtpIssueLogRepository;
import com.example.userservice.repository.OtpRepository;
import com.example.userservice.repository.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.Optional;
import java.security.SecureRandom;

@Service
@Slf4j
public class OtpService {

    private final OtpRepository otpRepository;
    private final RabbitTemplate rabbitTemplate;
    private final OtpIssueLogRepository issueLog;
    private final OtpFailureLogRepository failureLog;
    private final UserRepository users;
    private final Clock clock;

    private static final int OTP_EXPIRY_MINUTES = 10;
    private static final int MAX_ATTEMPTS = 5;
    static final Duration ISSUE_COOLDOWN = Duration.ofSeconds(60);
    static final Duration WINDOW = Duration.ofHours(1);
    static final int MAX_ISSUES_PER_WINDOW = 5;
    static final int MAX_FAILURES_PER_WINDOW = 10;

    @Autowired
    public OtpService(OtpRepository otpRepository, RabbitTemplate rabbitTemplate,
                      OtpIssueLogRepository issueLog, OtpFailureLogRepository failureLog, UserRepository users) {
        this(otpRepository, rabbitTemplate, issueLog, failureLog, users, Clock.systemDefaultZone());
    }

    OtpService(OtpRepository otpRepository, RabbitTemplate rabbitTemplate,
               OtpIssueLogRepository issueLog, OtpFailureLogRepository failureLog, UserRepository users, Clock clock) {
        this.otpRepository = otpRepository;
        this.rabbitTemplate = rabbitTemplate;
        this.issueLog = issueLog;
        this.failureLog = failureLog;
        this.users = users;
        this.clock = clock;
    }

    /** Without an account nothing is sent, but the caller gets the same answer and limits, so it cannot tell which emails exist. */
    @Transactional
    public void generateAndSendOtp(String email) {
        var now = LocalDateTime.now(clock);
        var emailHash = hash(email);
        issueLog.lockEmail(emailHash);
        enforceIssueLimits(emailHash, now);
        issueLog.save(new OtpIssueLog(emailHash, now));
        if (!users.existsByEmail(email)) {
            log.info("[OTP_GENERATE_AND_SEND] No account for this email; nothing sent");
            return;
        }
        String otpCode = generateOtp();

        // Delete old OTP for this email if exists
        otpRepository.deleteByEmail(email);

        // Create new OTP record
        Otp otp = Otp.builder()
                .email(email)
                .otpCode(otpCode)
                .createdAt(now)
                .expiryTime(now.plusMinutes(OTP_EXPIRY_MINUTES))
                .isVerified(false)
                .attemptCount(0)
                .build();

        otpRepository.save(otp);

        // Send via RabbitMQ to notification service
        sendOtpViaRabbitMQ(email, otpCode);

        log.info("[OTP_GENERATE_AND_SEND] OTP generated and sent to notification service");
    }

    // Each cap is measured from the oldest event still in the window, so the caller learns when a slot frees up.
    private void enforceIssueLimits(String emailHash, LocalDateTime now) {
        var recent = issueLog.findByEmailHashAndIssuedAtAfterOrderByIssuedAtAsc(emailHash, now.minus(WINDOW));
        if (recent == null || recent.isEmpty()) return;
        var last = recent.get(recent.size() - 1).getIssuedAt();
        if (last.plus(ISSUE_COOLDOWN).isAfter(now)) {
            throw new OtpRateLimitedException(Duration.between(now, last.plus(ISSUE_COOLDOWN)).toSeconds() + 1);
        }
        if (recent.size() >= MAX_ISSUES_PER_WINDOW) {
            var freesAt = recent.get(recent.size() - MAX_ISSUES_PER_WINDOW).getIssuedAt().plus(WINDOW);
            throw new OtpRateLimitedException(Duration.between(now, freesAt).toSeconds() + 1);
        }
    }

    // Refuses even a correct code: otherwise an attacker could keep guessing across resends and only lose a try.
    private void enforceFailureLimit(String emailHash, LocalDateTime now) {
        var recent = failureLog.findByEmailHashAndFailedAtAfterOrderByFailedAtAsc(emailHash, now.minus(WINDOW));
        if (recent != null && recent.size() >= MAX_FAILURES_PER_WINDOW) {
            var freesAt = recent.get(recent.size() - MAX_FAILURES_PER_WINDOW).getFailedAt().plus(WINDOW);
            throw new OtpRateLimitedException(Duration.between(now, freesAt).toSeconds() + 1);
        }
    }

    @Scheduled(cron = "${otp.limits.prune-cron:0 15 3 * * *}")
    @Transactional
    public void pruneLimitLogs() {
        var cutoff = LocalDateTime.now(clock).minus(WINDOW);
        int issues = issueLog.deleteOlderThan(cutoff);
        int failures = failureLog.deleteOlderThan(cutoff);
        log.info("[OTP_LIMIT_PRUNE] Removed {} issue and {} failure rows", issues, failures);
    }

    static String hash(String email) {
        try {
            var normalized = email == null ? "" : email.trim().toLowerCase(java.util.Locale.ROOT);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(normalized.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private String generateOtp() {
        SecureRandom random = new SecureRandom();
        int otp = 100000 + random.nextInt(900000);
        return String.valueOf(otp);
    }

    private void sendOtpViaRabbitMQ(String email, String otpCode) {
        try {
            OtpEmailEvent event = OtpEmailEvent.builder()
                    .email(email)
                    .otpCode(otpCode)
                    .eventType("otp_verification")
                    .timestamp(System.currentTimeMillis())
                    .build();

            rabbitTemplate.convertAndSend(
                    RabbitMQConfig.OTP_EXCHANGE,
                    RabbitMQConfig.OTP_ROUTING_KEY,
                    event
            );

            log.info("[OTP_RABBITMQ_PUBLISH] OTP email event published to RabbitMQ");
        } catch (Exception e) {
            log.error("[OTP_RABBITMQ_PUBLISH_ERROR] OTP delivery failed - errorType: {}", e.getClass().getSimpleName());
            throw new RuntimeException("Failed to send OTP notification", e);
        }
    }

    @Transactional
    public boolean verifyOtp(String email, String otpCode) {
        var now=LocalDateTime.now(clock);
        var emailHash=hash(email);
        issueLog.lockEmail(emailHash);
        enforceFailureLimit(emailHash, now);
        boolean valid=checkOtp(email,otpCode);
        if(!valid) failureLog.save(new OtpFailureLog(emailHash, now));
        return valid;
    }

    private boolean checkOtp(String email, String otpCode) {
        var rows=otpRepository.findAllForUpdate(email);
        if(rows.size()!=1) return false; // Preserve ambiguous data; request a fresh challenge.
        Otp otp=rows.getFirst();
        if(otp.getExpiryTime()==null || !otp.getExpiryTime().isAfter(LocalDateTime.now(clock)) || otp.getAttemptCount()>=MAX_ATTEMPTS) {
            otpRepository.delete(otp);
            return false;
        }
        if(!otp.getOtpCode().equals(otpCode)) {
            otp.setAttemptCount(otp.getAttemptCount()+1);
            otpRepository.save(otp);
            return false;
        }
        // A successful intermediate verification remains usable for the final reset.
        // Incorrect guesses still consume the same budget after verification.
        if(!otp.isVerified()) {
            otp.setVerified(true);
            otpRepository.save(otp);
        }
        return true;
    }

    /** Preserve verify-then-reset UI; consume the verified proof in the password transaction. */
    @Transactional
    public void consumeVerifiedForReset(String email) {
        var rows=otpRepository.findAllForUpdate(email);
        var now=LocalDateTime.now(clock);
        long valid=rows.stream().filter(o->o.isVerified() && o.getAttemptCount()<MAX_ATTEMPTS && o.getExpiryTime()!=null && o.getExpiryTime().isAfter(now)).count();
        if(rows.size()!=1 || valid!=1) throw new IllegalArgumentException("Verified OTP required for password reset");
        otpRepository.deleteAll(rows);
        otpRepository.flush();
    }

    public boolean isOtpVerified(String email) {
        Optional<Otp> otpOptional = otpRepository.findByEmail(email);
        return otpOptional.map(Otp::isVerified).orElse(false);
    }
}
