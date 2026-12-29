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
    @Test void anotherOwnersUnsettledDataDoesNotBlockTheOwner() {
        var jdbc = mock(JdbcTemplate.class); var hotels = mock(HotelGrpcClient.class);
        when(hotels.ownerHotels("owner")).thenReturn(List.of(new InternalHotelReportClient.OwnerHotel(wire("own"), "Own", null)));
        // Only the foreign hotel is unsettled: a probe answers true unless it is restricted to other hotels than that one.
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), any(Object[].class))).thenAnswer(call -> {
            String sql = call.getArgument(0);
            var scope = java.util.Arrays.stream(call.getRawArguments()[2] instanceof Object[] args ? args : new Object[0])
                    .map(String::valueOf).toList();
            // The hotel filter itself, not a join column that merely mentions the hotel id.
            return !(sql.contains("hotel_id IN (") || sql.contains("'hotelId') IN (")) || scope.contains(wire("foreign"));
        });
        var flows = new RevenueCashFlows(jdbc, hotels, "Asia/Ho_Chi_Minh");
        assertThat(flows.readOwner("owner", LocalDate.of(2027, 3, 1), LocalDate.of(2027, 3, 2))).isEmpty();
        verify(jdbc, times(3)).queryForObject(anyString(), eq(Boolean.class), any(Object[].class));
    }
    @Test void ownUnsettledDataRefusesTheOwnerAndTheHotelReport() {
        var jdbc = mock(JdbcTemplate.class); var hotels = mock(HotelGrpcClient.class);
        when(hotels.ownerHotels("owner")).thenReturn(List.of(new InternalHotelReportClient.OwnerHotel(wire("own"), "Own", null)));
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), any(Object[].class))).thenReturn(true);
        var flows = new RevenueCashFlows(jdbc, hotels, "Asia/Ho_Chi_Minh");
        var from = LocalDate.of(2027, 3, 1);
        assertThatThrownBy(() -> flows.readOwner("owner", from, from))
                .isInstanceOf(com.example.revenueservice.exception.ReportReconciliationRequiredException.class);
        assertThatThrownBy(() -> flows.read(wire("own"), from, from))
                .isInstanceOf(com.example.revenueservice.exception.ReportReconciliationRequiredException.class);
    }
}
