package com.example.userservice.service;

import com.example.userservice.exception.UserBusinessException;
import com.example.userservice.model.Role;
import com.example.userservice.model.User;
import com.example.userservice.repository.UserProfileRepository;
import com.example.userservice.repository.UserRepository;
import com.example.userservice.security.TokenRevocationService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class UserServiceTest {
    private static final String PASSWORD = "synthetic-long-password";
    private static final String NEW_PASSWORD = "another-synthetic-password-1";
    private static final String GENERIC = "Tài khoản hoặc mật khẩu không đúng";

    private final UserRepository users = mock(UserRepository.class);
    private final Map<String, String> generations = new HashMap<>();
    private final TokenRevocationService sessions = revocation();
    private final UserService service = new UserService(users, mock(UserProfileRepository.class), mock(OtpService.class), sessions);
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    @SuppressWarnings("unchecked")
    private TokenRevocationService revocation() {
        var redis = mock(StringRedisTemplate.class);
        var values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        when(values.get(anyString())).thenAnswer(call -> generations.get((String) call.getArgument(0)));
        var spy = spy(new TokenRevocationService(redis));
        doAnswer(call -> {
            String next = UUID.randomUUID().toString();
            generations.put("auth:session-generation:" + call.getArgument(0), next);
            return next;
        }).when(spy).rotateUserSessions(any());
        return spy;
    }

    private String token(UUID user, String generation) throws Exception {
        var claims = new LinkedHashMap<String, Object>();
        claims.put("sub", user.toString());
        claims.put("role", "CUSTOMER");
        if (generation != null) claims.put("sessionGeneration", generation);
        var b64 = Base64.getUrlEncoder().withoutPadding();
        String data = b64.encodeToString("{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes()) + "." + b64.encodeToString(new ObjectMapper().writeValueAsBytes(claims));
        var mac = javax.crypto.Mac.getInstance("HmacSHA256");
        mac.init(new javax.crypto.spec.SecretKeySpec("unit-only-generation-key-not-production-01234567890123456789".getBytes(), "HmacSHA256"));
        return data + "." + b64.encodeToString(mac.doFinal(data.getBytes()));
    }

    private User user(boolean verified, boolean active) {
        var user = User.builder().id(UUID.randomUUID()).username("fixture").email("fixture@example.invalid")
                .password(encoder.encode(PASSWORD)).role(Role.CUSTOMER).isEmailVerified(verified).isActive(active).build();
        when(users.findByIdForUpdate(user.getId())).thenReturn(Optional.of(user));
        when(users.findIdentityForUpdate("fixture@example.invalid")).thenReturn(Optional.of(user));
        return user;
    }

    @Test void changePasswordRotatesGenerationAndRejectsEarlierTokens() throws Exception {
        var user = user(true, true);
        String before = sessions.currentUserGeneration(user.getId());
        String oldToken = token(user.getId(), before);
        assertFalse(sessions.isRevoked(oldToken));
        service.changePassword(user.getId(), PASSWORD, NEW_PASSWORD);
        assertNotEquals(before, sessions.currentUserGeneration(user.getId()));
        assertTrue(sessions.isRevoked(oldToken));
    }

    @Test void changePasswordWithWrongCurrentPasswordKeepsSessions() {
        var user = user(true, true);
        assertThrows(UserBusinessException.class, () -> service.changePassword(user.getId(), "wrong", NEW_PASSWORD));
        verify(sessions, never()).rotateUserSessions(any());
    }

    @Test void lockAccountRotatesGenerationAndRejectsEarlierTokens() throws Exception {
        var user = user(true, true);
        String oldToken = token(user.getId(), sessions.currentUserGeneration(user.getId()));
        service.lockAccount(user.getId());
        assertFalse(user.getIsActive());
        assertTrue(sessions.isRevoked(oldToken));
    }

    @Test void wrongPasswordOnLockedOrUnverifiedAccountGivesGenericError() {
        for (boolean[] state : new boolean[][]{{true, false}, {false, true}, {false, false}}) {
            user(state[0], state[1]);
            var failure = assertThrows(UserBusinessException.class, () -> service.login("fixture@example.invalid", "wrong"));
            assertEquals(GENERIC, failure.getMessage());
        }
    }

    @Test void correctPasswordOnLockedOrUnverifiedAccountGivesStateError() {
        user(false, true);
        assertTrue(assertThrows(UserBusinessException.class, () -> service.login("fixture@example.invalid", PASSWORD)).getMessage().contains("xác thực"));
        user(true, false);
        assertTrue(assertThrows(UserBusinessException.class, () -> service.login("fixture@example.invalid", PASSWORD)).getMessage().contains("locked"));
    }

    @Test void unknownIdentityGivesGenericError() {
        when(users.findIdentityForUpdate("missing@example.invalid")).thenReturn(Optional.empty());
        assertEquals(GENERIC, assertThrows(UserBusinessException.class, () -> service.login("missing@example.invalid", PASSWORD)).getMessage());
    }

    @Test void verifyReturnsTheIdOnlyForTheCallThatMovedTheFlag() {
        var id = UUID.randomUUID();
        var fresh = User.builder().id(id).email("fixture@example.invalid").build();
        when(users.markEmailVerified("fixture@example.invalid")).thenReturn(1, 0);
        when(users.findByEmail("fixture@example.invalid")).thenReturn(Optional.of(fresh));
        when(users.existsByEmail("fixture@example.invalid")).thenReturn(true);
        assertEquals(id, service.verifyUserEmail("fixture@example.invalid"));
        assertNull(service.verifyUserEmail("fixture@example.invalid"));
    }

    @Test void verifyOfUnknownEmailStillFails() {
        when(users.markEmailVerified("missing@example.invalid")).thenReturn(0);
        assertThrows(UserBusinessException.class, () -> service.verifyUserEmail("missing@example.invalid"));
    }

    @Test void registrationCompletesWhenTheFirstCodeIsRateLimited() {
        var otp = mock(OtpService.class);
        when(otp.generateAndSendOtp(any())).thenThrow(new com.example.userservice.exception.OtpRateLimitedException(30));
        var svc = new UserService(users, mock(UserProfileRepository.class), otp, sessions);
        when(users.save(any())).thenAnswer(call -> {
            User saved = call.getArgument(0);
            saved.setId(UUID.randomUUID());
            return saved;
        });
        var created = svc.registerUser(com.example.userservice.dto.RegisterRequest.builder().username("fixture").email("fixture@example.invalid")
                .password(PASSWORD).fullName("Synthetic").build(), Role.CUSTOMER);
        assertNotNull(created.getId());
    }
}
