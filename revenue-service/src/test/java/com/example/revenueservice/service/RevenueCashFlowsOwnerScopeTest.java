package com.example.revenueservice.service;
import static com.example.revenueservice.contract.TestIds.*;

import com.example.revenueservice.client.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import java.time.LocalDate;
import java.util.List;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class RevenueCashFlowsOwnerScopeTest {
    @Test void ownerScopeComesFromHotelServiceListAndNeverProbesForeignHotels() {
        var jdbc = mock(JdbcTemplate.class); var hotels = mock(HotelGrpcClient.class);
        when(hotels.ownerHotels("owner")).thenReturn(List.of(new InternalHotelReportClient.OwnerHotel(wire("inactive"), "Inactive", null)));
        new RevenueCashFlows(jdbc, hotels, "Asia/Ho_Chi_Minh").readOwner("owner", LocalDate.of(2027, 3, 1), LocalDate.of(2027, 3, 2));
        verify(hotels).ownerHotels("owner");
        verify(hotels, never()).getHotelInfo(any());
        verify(jdbc).query(contains("revenue_cash_transactions"), any(org.springframework.jdbc.core.RowMapper.class), any(Object[].class));
    }
    @Test void ownerWithoutHotelsReadsNothing() {
        var jdbc = mock(JdbcTemplate.class); var hotels = mock(HotelGrpcClient.class);
        when(hotels.ownerHotels("owner")).thenReturn(List.of());
        assertThat(new RevenueCashFlows(jdbc, hotels, "Asia/Ho_Chi_Minh").readOwner("owner", LocalDate.of(2027, 3, 1), LocalDate.of(2027, 3, 2))).isEmpty();
        verifyNoInteractions(jdbc);
    }
}
