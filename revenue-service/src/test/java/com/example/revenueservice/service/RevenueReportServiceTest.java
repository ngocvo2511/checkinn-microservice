package com.example.revenueservice.service;
import static com.example.revenueservice.contract.TestIds.*;

import com.example.revenueservice.client.*;
import com.example.revenueservice.entity.BookingStatusRecord;
import com.example.revenueservice.entity.PaymentRecord;
import com.example.revenueservice.regulations.RegulationClient;
import com.example.revenueservice.repository.BookingStatusRecordRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class RevenueReportServiceTest {
    RevenueCashFlows flows; BookingStatusRecordRepository bookings; HotelGrpcClient hotels; RegulationClient regulation; RevenueReportService service;

    @BeforeEach void setup() {
        flows = mock(RevenueCashFlows.class); bookings = mock(BookingStatusRecordRepository.class);
        hotels = mock(HotelGrpcClient.class); regulation = mock(RegulationClient.class);
        when(regulation.getCommissionRate()).thenReturn(new BigDecimal("0.10"));
        when(flows.read(any(), any(), any())).thenReturn(List.of());
        when(flows.readPlatform(any(), any())).thenReturn(platform(List.of()));
        when(hotels.getHotelById(anyString())).thenReturn(com.example.revenueservice.grpc.GetHotelByIdResponse.newBuilder()
                .addRoomTypes(com.example.revenueservice.grpc.RoomTypeBasic.newBuilder().setTotal(5)).build());
        service = new RevenueReportService(flows, bookings, mock(HotelCapacityClient.class), hotels, regulation, "Asia/Ho_Chi_Minh");
    }

    RevenueCashFlows.PlatformRead platform(List<PaymentRecord> rows) {
        return new RevenueCashFlows.PlatformRead(rows, new com.example.revenueservice.dto.Coverage(true, 0, 0));
    }

    PaymentRecord payment(String hotel, String booking, String amount, String status) {
        var row = new PaymentRecord(); row.setHotelId(id(hotel)); row.setBookingId(id(booking)); row.setCustomerId(id("guest"));
        row.setAmount(new BigDecimal(amount)); row.setPaymentStatus(status); row.setPaidAt(LocalDateTime.of(2027, 3, 5, 12, 0)); return row;
    }

    BookingStatusRecord status(String booking, String state, LocalDateTime at) {
        var row = new BookingStatusRecord(); row.setBookingId(id(booking)); row.setHotelId(id("hotel")); row.setBookingStatus(state); row.setEventAt(at); return row;
    }

    BookingStatusRecord stay(LocalDate in, LocalDate out, int rooms) {
        var row = new BookingStatusRecord(); row.setBookingId(id("stay")); row.setHotelId(id("hotel")); row.setCheckInDate(in); row.setCheckOutDate(out);
        row.setRooms(rooms); row.setBookingStatus("CHECKED_IN"); return row;
    }

    void capacity(int rooms) {
        when(hotels.getHotelById(wire("hotel"))).thenReturn(com.example.revenueservice.grpc.GetHotelByIdResponse.newBuilder()
                .addRoomTypes(com.example.revenueservice.grpc.RoomTypeBasic.newBuilder().setTotal(rooms)).build());
    }

    @Test void occupancyQueriesIncludeStaysCheckingInOnTheLastReportDay() throws Exception {
        for (String name : List.of("findActiveBookings", "findActiveBookingsByHotel")) {
            var method = Arrays.stream(BookingStatusRecordRepository.class.getDeclaredMethods()).filter(m -> m.getName().equals(name)).findFirst().orElseThrow();
            var query = method.getAnnotation(org.springframework.data.jpa.repository.Query.class).value();
            assertThat(query).contains("b.checkInDate <= :to").contains("b.checkOutDate > :from");
        }
    }

    @Test void occupancyCountsStayStartingOnToSpanningBothEndsAndIgnoresStayEndingOnFrom() {
        capacity(10);
        var from = LocalDate.of(2027, 3, 1); var to = LocalDate.of(2027, 3, 10);
        when(bookings.findActiveBookingsByHotel(id("hotel"), from, to)).thenReturn(List.of(
                stay(to, to.plusDays(2), 1),
                stay(from.minusDays(5), to.plusDays(5), 1),
                stay(from.minusDays(2), from, 1)));
        // 1 night on the last day + 10 nights across the window + 0 nights for the stay that checks out on `from`
        assertThat(service.occupancy(wire("hotel"), from, to).roomNights()).isEqualTo(11);
    }

    @Test void summaryWithoutHotelSkipsOccupancy() {
        var result = service.summary(null, LocalDate.of(2027, 3, 1), LocalDate.of(2027, 3, 2));
        assertThat(result.occupancyRate()).isNull();
        verifyNoInteractions(hotels);
        verify(bookings, never()).findActiveBookings(any(), any());
    }

    @Test void summaryWithHotelStillReportsOccupancy() {
        capacity(10);
        when(bookings.findActiveBookingsByHotel(any(), any(), any())).thenReturn(List.of());
        assertThat(service.summary(wire("hotel"), LocalDate.of(2027, 3, 1), LocalDate.of(2027, 3, 2)).occupancyRate()).isEqualTo(0.0);
    }

    @Test void unknownHotelInAdminListsIsLabelledInsteadOfFailing() {
        var known = payment("known", "b1", "200", "COMPLETED"); var gone = payment("gone", "b2", "100", "COMPLETED");
        when(flows.readPlatform(any(), any())).thenReturn(platform(List.of(known, gone)));
        when(hotels.getHotelInfo(wire("known"))).thenReturn(new HotelGrpcClient.HotelOwnerInfo("Known", "owner", "City"));
        when(hotels.getHotelInfo(wire("gone"))).thenThrow(new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND));
        when(hotels.getHotelById(wire("known"))).thenReturn(com.example.revenueservice.grpc.GetHotelByIdResponse.newBuilder()
                .addRoomTypes(com.example.revenueservice.grpc.RoomTypeBasic.newBuilder().setTotal(5)).build());
        when(hotels.getHotelById(wire("gone"))).thenThrow(new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND));
        var summary = service.adminSummary(LocalDate.of(2027, 3, 1), LocalDate.of(2027, 3, 31));
        assertThat(summary.topHotels()).extracting(com.example.revenueservice.dto.TopHotelItem::hotelName).containsExactly("Known", "Khách sạn không xác định");
        var revenue = service.adminRevenue(LocalDate.of(2027, 3, 1), LocalDate.of(2027, 3, 31), com.example.revenueservice.dto.GroupBy.DAY);
        assertThat(revenue.hotelBreakdown()).extracting(com.example.revenueservice.dto.HotelRevenueSeries::hotelName).contains("Khách sạn không xác định");
    }

    @Test void unknownHotelIsLookedUpOnceAcrossRowsAndSections() {
        when(flows.readPlatform(any(), any())).thenReturn(platform(List.of(payment("gone", "b1", "10", "COMPLETED"), payment("gone", "b2", "10", "COMPLETED"))));
        var notFound = new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND);
        when(hotels.getHotelInfo(wire("gone"))).thenThrow(notFound);
        when(hotels.getHotelById(wire("gone"))).thenThrow(notFound);
        service.adminSummary(LocalDate.of(2027, 3, 1), LocalDate.of(2027, 3, 31));
        verify(hotels, times(1)).getHotelInfo(wire("gone"));
        verify(hotels, times(1)).getHotelById(wire("gone"));
    }

    @Test void adminSummaryLooksUpEachDistinctHotelOnce() {
        when(flows.readPlatform(any(), any())).thenReturn(platform(List.of(payment("a", "b1", "10", "COMPLETED"), payment("a", "b2", "10", "COMPLETED"), payment("b", "b3", "10", "COMPLETED"))));
        when(hotels.getHotelInfo(anyString())).thenReturn(new HotelGrpcClient.HotelOwnerInfo("H", "owner", "City"));
        when(hotels.getHotelById(anyString())).thenReturn(com.example.revenueservice.grpc.GetHotelByIdResponse.newBuilder()
                .addRoomTypes(com.example.revenueservice.grpc.RoomTypeBasic.newBuilder().setTotal(5)).build());
        service.adminSummary(LocalDate.of(2027, 3, 1), LocalDate.of(2027, 3, 31));
        verify(hotels, times(1)).getHotelInfo(wire("a"));
        verify(hotels, times(1)).getHotelInfo(wire("b"));
        verify(hotels, times(1)).getHotelById(wire("a"));
    }

    @Test void ownerSummaryIgnoresForeignStatusRecordsWithoutLookingThemUp() {
        var own = payment("hotel", "b1", "100", "COMPLETED");
        when(flows.readOwner(eq("owner"), any(), any())).thenReturn(List.of(own));
        when(hotels.getHotelInfo(wire("hotel"))).thenReturn(new HotelGrpcClient.HotelOwnerInfo("Own inactive", "owner", "City"));
        capacity(4);
        var foreign = status("x", "CANCELLED", LocalDateTime.of(2027, 3, 5, 10, 0)); foreign.setHotelId(id("foreign-unknown"));
        when(bookings.findByEventAtBetween(any(), any())).thenReturn(List.of(foreign));
        when(bookings.findActiveBookingsByHotel(any(), any(), any())).thenReturn(List.of());
        var result = service.ownerSummary("owner", LocalDate.of(2027, 3, 1), LocalDate.of(2027, 3, 31));
        assertThat(result.hotels()).hasSize(1);
        verify(hotels, never()).getHotelInfo(wire("foreign-unknown"));
    }

    @Test void tenDayRangeIsComparedWithTheTenDaysBeforeIt() {
        when(flows.readPlatform(any(), any())).thenAnswer(call -> {
            LocalDate f = call.getArgument(0); LocalDate t = call.getArgument(1);
            if (f.equals(LocalDate.of(2027, 3, 11)) && t.equals(LocalDate.of(2027, 3, 20))) return platform(List.of(payment("hotel", "cur", "150", "COMPLETED")));
            if (f.equals(LocalDate.of(2027, 3, 1)) && t.equals(LocalDate.of(2027, 3, 10))) return platform(List.of(payment("hotel", "prev", "100", "COMPLETED")));
            return platform(List.of());
        });
        when(hotels.getHotelInfo(anyString())).thenReturn(new HotelGrpcClient.HotelOwnerInfo("H", "o", "C"));
        var result = service.adminSummary(LocalDate.of(2027, 3, 11), LocalDate.of(2027, 3, 20));
        assertThat(result.monthlyGrowth().previousPeriod()).isEqualByComparingTo("100");
        assertThat(result.monthlyGrowth().currentPeriod()).isEqualByComparingTo("150");
        assertThat(result.monthlyGrowth().growthRate()).isEqualTo(50.0);
        assertThat(result.monthlyGrowth().growthAmount()).isEqualByComparingTo("50");
    }

    @Test void monthRangeUsesPreviousPeriodOfEqualLengthAndYearlyUsesSameDatesLastYear() {
        var seen = new ArrayList<String>();
        when(flows.readPlatform(any(), any())).thenAnswer(call -> { seen.add(call.getArgument(0) + ".." + call.getArgument(1)); return platform(List.of()); });
        service.adminSummary(LocalDate.of(2027, 3, 1), LocalDate.of(2027, 3, 31));
        assertThat(seen).contains("2027-01-29..2027-02-28", "2026-03-01..2026-03-31");
    }

    @Test void zeroBaseGivesNullRate() {
        when(flows.readPlatform(any(), any())).thenAnswer(call ->
                platform(LocalDate.of(2027, 3, 1).equals(call.getArgument(0)) ? List.of(payment("hotel", "cur", "80", "COMPLETED")) : List.of()));
        when(hotels.getHotelInfo(anyString())).thenReturn(new HotelGrpcClient.HotelOwnerInfo("H", "o", "C"));
        var result = service.adminSummary(LocalDate.of(2027, 3, 1), LocalDate.of(2027, 3, 31));
        assertThat(result.monthlyGrowth().growthRate()).isNull();
        assertThat(result.yearlyGrowth().growthRate()).isNull();
        assertThat(result.monthlyGrowth().growthAmount()).isEqualByComparingTo("80");
    }

    @Test void cancellationRateUsesLocalDayWindowAtBothSidesOfMidnight() {
        var from = LocalDate.of(2027, 3, 1); var to = LocalDate.of(2027, 3, 1);
        var before = status("before", "CANCELLED", LocalDateTime.of(2027, 2, 28, 23, 30));
        var inside = status("inside", "CANCELLED", LocalDateTime.of(2027, 3, 1, 0, 30));
        var kept = status("kept", "CONFIRMED", LocalDateTime.of(2027, 3, 1, 23, 30));
        var after = status("after", "CANCELLED", LocalDateTime.of(2027, 3, 2, 0, 0));
        when(bookings.findByEventAtBetween(LocalDateTime.of(2027, 3, 1, 0, 0), LocalDateTime.of(2027, 3, 2, 0, 0)))
                .thenReturn(new ArrayList<>(List.of(before, inside, kept, after)));
        when(flows.read(isNull(), any(), any())).thenReturn(List.of());
        assertThat(service.summary(null, from, to).cancellationRate()).isEqualTo(0.5);
    }
}
