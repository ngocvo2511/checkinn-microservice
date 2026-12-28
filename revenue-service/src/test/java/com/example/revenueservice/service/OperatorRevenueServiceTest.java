package com.example.revenueservice.service;

import com.example.revenueservice.client.TourSalesReportClient;
import com.example.revenueservice.client.TransportSalesReportClient;
import com.example.revenueservice.dto.*;
import com.example.revenueservice.regulations.RegulationClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class OperatorRevenueServiceTest {
    TransportSalesReportClient transport = mock(TransportSalesReportClient.class);
    TourSalesReportClient tour = mock(TourSalesReportClient.class);
    RegulationClient regulations = mock(RegulationClient.class);
    RevenueReportService hotel = mock(RevenueReportService.class);
    OperatorRevenueService service;

    @BeforeEach void setup() {
        when(regulations.getCommissionRate()).thenReturn(new BigDecimal("0.10"));
        service = new OperatorRevenueService(transport, tour, regulations, hotel);
    }

    static LocalDate d(String s) { return LocalDate.parse(s); }
    static ProviderSales.Row row(String id, String date, long cu, long ca, long gu, long ga, long gr, long pu, long pa) {
        return new ProviderSales.Row(id, "T-" + id, d(date), cu, ca, gu, ga, gr, pu, pa);
    }
    static ProviderSales sales(ProviderSales.Row... rows) { return new ProviderSales("op", null, null, List.of(rows)); }

    @Test void guestCancellationWithFeeContributesFeeOnly() {
        when(transport.sales("op", d("2027-03-01"), d("2027-03-31"))).thenReturn(sales(row("r", "2027-03-05", 0, 0, 1, 400000, 300000, 0, 0)));
        var r = service.revenue(Vertical.BUS, "op", d("2027-03-01"), d("2027-03-31"), GroupBy.MONTH);
        assertThat(r.totalRevenue()).isEqualTo(100000);
        assertThat(r.guestCancellations()).isEqualTo(1);
        assertThat(r.soldUnits()).isZero();
    }

    @Test void providerCancellationContributesZeroAndIsCounted() {
        when(tour.sales("op", d("2027-03-01"), d("2027-03-31"))).thenReturn(sales(row("t", "2027-03-05", 0, 0, 0, 0, 0, 2, 1000000)));
        var r = service.revenue(Vertical.TOUR, "op", d("2027-03-01"), d("2027-03-31"), GroupBy.DAY);
        assertThat(r.totalRevenue()).isZero();
        assertThat(r.providerCancellations()).isEqualTo(2);
    }

    @Test void pointsDiscountDoesNotReduceRevenueBecauseProviderReportsCatalogPrice() {
        when(tour.sales("op", d("2027-03-01"), d("2027-03-31"))).thenReturn(sales(row("t", "2027-03-05", 1, 500000, 0, 0, 0, 0, 0)));
        assertThat(service.revenue(Vertical.TOUR, "op", d("2027-03-01"), d("2027-03-31"), GroupBy.DAY).totalRevenue()).isEqualTo(500000);
    }

    @Test void commissionExample() {
        when(transport.sales("op", d("2027-03-01"), d("2027-03-31"))).thenReturn(sales(row("r", "2027-03-05", 5, 10000000, 0, 0, 0, 0, 0)));
        var r = service.revenue(Vertical.BUS, "op", d("2027-03-01"), d("2027-03-31"), GroupBy.MONTH);
        assertThat(r.totalCommission()).isEqualTo(1000000);
        assertThat(r.totalNetRevenue()).isEqualTo(9000000);
        assertThat(r.commissionRate()).isEqualByComparingTo("0.10");
        assertThat(r.soldUnits()).isEqualTo(5);
    }

    @Test void commissionRoundsHalfUpToWholeVnd() {
        assertThat(OperatorRevenueService.commission(15, new BigDecimal("0.10"))).isEqualTo(2);
        assertThat(OperatorRevenueService.commission(14, new BigDecimal("0.10"))).isEqualTo(1);
    }

    @Test void monthSeriesIsZeroFilledAndRevenueLandsInServiceMonth() {
        when(transport.sales("op", d("2027-01-01"), d("2027-03-31"))).thenReturn(sales(row("r", "2027-03-05", 1, 700, 0, 0, 0, 0, 0)));
        var r = service.revenue(Vertical.BUS, "op", d("2027-01-01"), d("2027-03-31"), GroupBy.MONTH);
        assertThat(r.series()).extracting(RevenuePoint::periodStart).containsExactly(d("2027-01-01"), d("2027-02-01"), d("2027-03-01"));
        assertThat(r.series()).extracting(p -> p.amount().longValue()).containsExactly(0L, 0L, 700L);
    }

    @Test void daySeriesCoversEveryDayAndYearSeriesEveryYear() {
        assertThat(OperatorRevenueService.series(java.util.Map.of(), d("2027-03-01"), d("2027-03-04"), GroupBy.DAY)).hasSize(4);
        assertThat(OperatorRevenueService.series(java.util.Map.of(), d("2026-12-31"), d("2028-01-01"), GroupBy.YEAR))
                .extracting(RevenuePoint::periodStart).containsExactly(d("2026-01-01"), d("2027-01-01"), d("2028-01-01"));
    }

    @Test void listingBreakdownAggregatesPerListingWithTitle() {
        when(transport.sales("op", d("2027-03-01"), d("2027-03-31"))).thenReturn(sales(
                row("a", "2027-03-05", 1, 1000, 0, 0, 0, 0, 0), row("a", "2027-03-06", 2, 2000, 1, 400, 300, 0, 0), row("b", "2027-03-06", 1, 50, 0, 0, 0, 1, 9)));
        var r = service.revenue(Vertical.BUS, "op", d("2027-03-01"), d("2027-03-31"), GroupBy.DAY);
        assertThat(r.listings()).hasSize(2);
        var a = r.listings().get(0);
        assertThat(a.listingId()).isEqualTo("a");
        assertThat(a.title()).isEqualTo("T-a");
        assertThat(a.revenue()).isEqualTo(3100);
        assertThat(a.commission()).isEqualTo(310);
        assertThat(a.soldUnits()).isEqualTo(3);
        assertThat(r.totalRevenue()).isEqualTo(3150);
    }

    @Test void invalidRangesRejected() {
        assertThatThrownBy(() -> service.revenue(Vertical.BUS, "op", d("2027-03-02"), d("2027-03-01"), GroupBy.DAY)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.summary(Vertical.BUS, "op", d("2027-01-01"), d("2028-02-05"))).isInstanceOf(IllegalArgumentException.class);
        OperatorRevenueService.validateRange(d("2027-01-01"), d("2027-12-31"));
        OperatorRevenueService.validateRange(d("2028-01-01"), d("2028-12-31"));
        assertThatThrownBy(() -> OperatorRevenueService.validateRange(d("2028-01-01"), d("2029-01-01"))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void commissionRegulationDownFails503() {
        when(transport.sales(any(), any(), any())).thenReturn(sales());
        when(regulations.getCommissionRate()).thenThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE));
        assertThatThrownBy(() -> service.summary(Vertical.BUS, "op", d("2027-03-01"), d("2027-03-31"))).isInstanceOf(ResponseStatusException.class);
    }

    @Test void verticalSummaryMarksOnlyFailedVerticalUnavailable() {
        var admin = mock(AdminSummaryResponse.class);
        when(admin.totalRevenue()).thenReturn(new BigDecimal("2000000"));
        when(admin.totalCommission()).thenReturn(new BigDecimal("200000"));
        when(admin.coverage()).thenReturn(new Coverage(true, 0, 0));
        when(hotel.adminSummary(any(), any())).thenReturn(admin);
        when(transport.summary(any(), any())).thenThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE));
        when(tour.summary(any(), any())).thenReturn(new ProviderSales.Totals(null, null, 1, 1000, 1, 400, 300, 0, 0));
        var r = service.verticals(d("2027-03-01"), d("2027-03-31"));
        assertThat(r.verticals()).extracting(VerticalSummaryResponse.Line::vertical).containsExactly("HOTEL", "BUS", "TOUR");
        assertThat(r.verticals().get(0).netRevenue()).isEqualTo(1800000);
        assertThat(r.verticals().get(1).unavailable()).isTrue();
        assertThat(r.verticals().get(1).revenue()).isNull();
        assertThat(r.verticals().get(2).revenue()).isEqualTo(1100);
        assertThat(r.verticals().get(2).commission()).isEqualTo(110);
    }

    @Test void unsettledHotelDataMarksOnlyTheHotelLineIncomplete() {
        var admin = mock(AdminSummaryResponse.class);
        when(admin.totalRevenue()).thenReturn(new BigDecimal("2000000"));
        when(admin.totalCommission()).thenReturn(new BigDecimal("200000"));
        when(admin.coverage()).thenReturn(new Coverage(false, 9, 3));
        when(hotel.adminSummary(any(), any())).thenReturn(admin);
        var totals = new ProviderSales.Totals(null, null, 1, 1000, 0, 0, 0, 0, 0);
        when(transport.summary(any(), any())).thenReturn(totals);
        when(tour.summary(any(), any())).thenReturn(totals);
        var r = service.verticals(d("2027-03-01"), d("2027-03-31"));
        assertThat(r.verticals()).extracting(VerticalSummaryResponse.Line::incomplete).containsExactly(true, false, false);
        assertThat(r.verticals().get(0).unavailable()).isFalse();
        assertThat(r.verticals().get(0).revenue()).isEqualTo(2000000);
    }

    @Test void realHotelFailureStillMarksTheHotelLineUnavailable() {
        when(hotel.adminSummary(any(), any())).thenThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE));
        var line = service.verticals(d("2027-03-01"), d("2027-03-31")).verticals().get(0);
        assertThat(line.unavailable()).isTrue();
        assertThat(line.incomplete()).isFalse();
        assertThat(line.revenue()).isNull();
    }
}
