package com.example.userservice.service;
import static com.example.userservice.contract.TestIds.*;

import com.example.userservice.model.*;
import com.example.userservice.repository.PointsReservationRepository;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.UUID;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PointsReservationRecoveryTest {
    @Test void aFailedLookupDoesNotReleaseFundsOrStarveTheNextCandidate() {
        var repo = mock(PointsReservationRepository.class);
        var client = mock(PointsBookingStateClient.class);
        var service = mock(LoyaltyPointsService.class);
        UUID user = UUID.randomUUID();
        when(repo.findTop20ByStateAndCorrelationTypeAndNextCheckAtLessThanEqualOrderByNextCheckAtAsc(any(), any(), any())).thenReturn(List.of(
                PointsReservation.builder().bookingId(id("first")).userId(user).build(),
                PointsReservation.builder().bookingId(id("second")).userId(user).build()));
        when(client.getState(id("first"), user)).thenThrow(new IllegalStateException("Unavailable"));
        when(client.getState(id("second"), user)).thenReturn("CANCELLED");
        new PointsReservationRecovery(repo, client, service).recover();
        verify(service, never()).reconcileReservation(eq(id("first")), any(), any());
        verify(service).reconcileReservation(id("second"), user, "CANCELLED");
    }

    @Test void onlyBookingReservationsAreRecovered() {
        var repo = mock(PointsReservationRepository.class);
        var client = mock(PointsBookingStateClient.class);
        var service = mock(LoyaltyPointsService.class);
        UUID user = UUID.randomUUID();
        when(repo.findTop20ByStateAndCorrelationTypeAndNextCheckAtLessThanEqualOrderByNextCheckAtAsc(any(), any(), any())).thenReturn(List.of(
                PointsReservation.builder().bookingId(id("order-hold")).userId(user)
                        .correlationType(ReservationCorrelation.ORDER).orderId(id("order")).build()));
        new PointsReservationRecovery(repo, client, service).recover();
        verify(repo).findTop20ByStateAndCorrelationTypeAndNextCheckAtLessThanEqualOrderByNextCheckAtAsc(
                eq(PointsReservationState.HELD), eq(ReservationCorrelation.BOOKING), any());
        verifyNoInteractions(client, service);
    }
}
