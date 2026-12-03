package com.example.userservice.service;

import com.example.userservice.exception.UserBusinessException;
import com.example.userservice.model.Role;
import com.example.userservice.model.User;
import com.example.userservice.repository.UserProfileRepository;
import com.example.userservice.repository.UserRepository;
import com.example.userservice.security.TokenRevocationService;
import org.junit.jupiter.api.Test;
import java.util.Optional;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class OperatorRoleChangeTest {
    private final UserRepository users = mock(UserRepository.class);
    private final TokenRevocationService sessions = mock(TokenRevocationService.class);
    private final UserService service = new UserService(users, mock(UserProfileRepository.class), mock(OtpService.class), sessions);

    private User stored(Role role) {
        var user = User.builder().id(UUID.randomUUID()).username("fixture").email("fixture@example.invalid").password("x").role(role).build();
        when(users.findByIdForUpdate(user.getId())).thenReturn(Optional.of(user));
        return user;
    }

    @Test void grantsOperatorRoleAndRotatesSessions() {
        var user = stored(Role.CUSTOMER);
        service.changeOperatorRole(user.getId(), "TOUR_OPERATOR");
        assertEquals(Role.TOUR_OPERATOR, user.getRole());
        verify(sessions).rotateUserSessions(user.getId());
        verify(users).save(user);
    }

    @Test void rotatesAgainAfterCommit() {
        var user = stored(Role.CUSTOMER);
        org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
        try {
            service.changeOperatorRole(user.getId(), "TRANSPORT_OPERATOR");
            verify(sessions, times(1)).rotateUserSessions(user.getId());
            org.springframework.transaction.support.TransactionSynchronizationManager.getSynchronizations()
                    .forEach(org.springframework.transaction.support.TransactionSynchronization::afterCommit);
            verify(sessions, times(2)).rotateUserSessions(user.getId());
        } finally {
            org.springframework.transaction.support.TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test void revokesOperatorRoleBackToCustomer() {
        var user = stored(Role.TRANSPORT_OPERATOR);
        service.changeOperatorRole(user.getId(), "CUSTOMER");
        assertEquals(Role.CUSTOMER, user.getRole());
        verify(sessions).rotateUserSessions(user.getId());
    }

    @Test void neverPromotesToAdminOrOwner() {
        var user = stored(Role.CUSTOMER);
        assertThrows(UserBusinessException.class, () -> service.changeOperatorRole(user.getId(), "ADMIN"));
        assertThrows(UserBusinessException.class, () -> service.changeOperatorRole(user.getId(), "OWNER"));
        assertThrows(UserBusinessException.class, () -> service.changeOperatorRole(user.getId(), "nonsense"));
        assertEquals(Role.CUSTOMER, user.getRole());
        verifyNoInteractions(sessions);
    }

    @Test void cannotChangeAdminOrHotelOwner() {
        for (Role role : new Role[]{Role.ADMIN, Role.OWNER, Role.STAFF}) {
            var user = stored(role);
            assertThrows(UserBusinessException.class, () -> service.changeOperatorRole(user.getId(), "TOUR_OPERATOR"));
            assertEquals(role, user.getRole());
        }
        verify(users, never()).save(any());
    }

    @Test void sameRoleIsNoOp() {
        var user = stored(Role.TOUR_OPERATOR);
        service.changeOperatorRole(user.getId(), "TOUR_OPERATOR");
        verifyNoInteractions(sessions);
        verify(users, never()).save(any());
    }
}
