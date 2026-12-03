package com.example.bookingservice.security;

import com.example.bookingservice.booking.repository.BookingRepository;
import com.example.bookingservice.payment.repository.PaymentRepository;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.web.client.RestTemplate;
import java.util.List;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class OperatorRoleAccessTest {
    @Test void operatorRolesGrantNoHotelOrAdminAuthority() {
        var rest = mock(RestTemplate.class);
        var access = new BookingAccess(mock(BookingRepository.class), mock(PaymentRepository.class), rest, mock(JwtService.class));
        for (String role : new String[]{"TRANSPORT_OPERATOR", "TOUR_OPERATOR"}) {
            var actor = new UsernamePasswordAuthenticationToken(UUID.randomUUID().toString(), null,
                    List.of(new SimpleGrantedAuthority("ROLE_" + role)));
            assertFalse(access.isAdmin(actor));
            assertFalse(access.canManageHotel(actor, UUID.randomUUID().toString()));
        }
        verifyNoInteractions(rest);
    }
}
