package com.example.revenueservice.service;

import com.example.revenueservice.client.InternalSalesReportClient;
import com.example.revenueservice.client.TourSalesReportClient;
import com.example.revenueservice.client.TransportSalesReportClient;
import com.example.revenueservice.dto.*;
import com.example.revenueservice.regulations.RegulationClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

@Service
public class OperatorRevenueService {
    static final long MAX_RANGE_DAYS = 366;
    private static final Logger log = LoggerFactory.getLogger(OperatorRevenueService.class);

    private final TransportSalesReportClient transport;
    private final TourSalesReportClient tour;
    private final RegulationClient regulations;
    private final RevenueReportService hotelReports;

    public OperatorRevenueService(TransportSalesReportClient transport, TourSalesReportClient tour,
                                  RegulationClient regulations, RevenueReportService hotelReports) {
        this.transport = transport;
        this.tour = tour;
        this.regulations = regulations;
        this.hotelReports = hotelReports;
    }

    public static void validateRange(LocalDate from, LocalDate to) {
        if (from == null || to == null || to.isBefore(from) || ChronoUnit.DAYS.between(from, to) + 1 > MAX_RANGE_DAYS) {
            throw new IllegalArgumentException("Invalid date range");
        }
    }

    public OperatorRevenueResponse revenue(Vertical vertical, String operatorId, LocalDate from, LocalDate to, GroupBy groupBy) {
        validateRange(from, to);
        ProviderSales sales = client(vertical).sales(operatorId, from, to);
        BigDecimal rate = regulations.getCommissionRate();
        Report r = aggregate(sales, from, to, rate);
        return new OperatorRevenueResponse(vertical.name(), operatorId, from, to, groupBy,
                r.revenue, r.commission, r.revenue - r.commission, rate, r.sold, r.guestCancels, r.providerCancels,
                series(r.byDate, from, to, groupBy), r.listings);
    }

    public OperatorSummaryResponse summary(Vertical vertical, String operatorId, LocalDate from, LocalDate to) {
        validateRange(from, to);
        ProviderSales sales = client(vertical).sales(operatorId, from, to);
        BigDecimal rate = regulations.getCommissionRate();
        Report r = aggregate(sales, from, to, rate);
        return new OperatorSummaryResponse(vertical.name(), operatorId, from, to,
                r.revenue, r.commission, r.revenue - r.commission, rate, r.sold, r.guestCancels, r.providerCancels, r.listings);
    }

    public VerticalSummaryResponse verticals(LocalDate from, LocalDate to) {
        validateRange(from, to);
        BigDecimal rate = regulations.getCommissionRate();
        List<VerticalSummaryResponse.Line> lines = new ArrayList<>();
        lines.add(line(Vertical.HOTEL, () -> {
            var admin = hotelReports.adminSummary(from, to);
            long revenue = whole(admin.totalRevenue());
            return new Amounts(revenue, whole(admin.totalCommission()), !admin.coverage().complete());
        }));
        lines.add(line(Vertical.BUS, () -> providerTotals(transport.summary(from, to), rate)));
        lines.add(line(Vertical.TOUR, () -> providerTotals(tour.summary(from, to), rate)));
        return new VerticalSummaryResponse(from, to, rate, lines);
    }

    private record Amounts(long revenue, long commission, boolean incomplete) {}

    private Amounts providerTotals(ProviderSales.Totals t, BigDecimal rate) {
        long revenue = revenueOf(t.confirmedAmount(), t.guestCancelledAmount(), t.guestRefundedAmount());
        return new Amounts(revenue, commission(revenue, rate), false);
    }

    private VerticalSummaryResponse.Line line(Vertical vertical, java.util.function.Supplier<Amounts> source) {
        try {
            Amounts a = source.get();
            return new VerticalSummaryResponse.Line(vertical.name(), false, a.revenue(), a.commission(),
                    a.revenue() - a.commission(), a.incomplete());
        } catch (RuntimeException ex) {
            log.warn("[REVENUE_VERTICAL_UNAVAILABLE] vertical={}", vertical);
            return new VerticalSummaryResponse.Line(vertical.name(), true, null, null, null, false);
        }
    }

    private InternalSalesReportClient client(Vertical vertical) {
        return switch (vertical) {
            case BUS -> transport;
            case TOUR -> tour;
            default -> throw new IllegalArgumentException("Invalid vertical");
        };
    }

    static long revenueOf(long confirmed, long guestCancelled, long guestRefunded) {
        return confirmed + (guestCancelled - guestRefunded);
    }

    static long commission(long revenue, BigDecimal rate) {
        return BigDecimal.valueOf(revenue).multiply(rate).setScale(0, RoundingMode.HALF_UP).longValueExact();
    }

    private static long whole(BigDecimal v) {
        return v == null ? 0 : v.setScale(0, RoundingMode.HALF_UP).longValueExact();
    }

    private static final class Report {
        long revenue, commission, sold, guestCancels, providerCancels;
        final Map<LocalDate, Long> byDate = new TreeMap<>();
        List<OperatorListingRevenue> listings = List.of();
    }

    private static final class ListingAcc {
        String title;
        long revenue, sold, guestCancels, providerCancels;
    }

    private Report aggregate(ProviderSales sales, LocalDate from, LocalDate to, BigDecimal rate) {
        Report r = new Report();
        Map<String, ListingAcc> perListing = new LinkedHashMap<>();
        List<ProviderSales.Row> rows = sales == null || sales.rows() == null ? List.of() : sales.rows();
        for (ProviderSales.Row row : rows) {
            LocalDate d = row.serviceDate();
            if (d == null || d.isBefore(from) || d.isAfter(to)) continue;
            long revenue = revenueOf(row.confirmedAmount(), row.guestCancelledAmount(), row.guestRefundedAmount());
            r.revenue += revenue;
            r.sold += row.confirmedUnits();
            r.guestCancels += row.guestCancelledUnits();
            r.providerCancels += row.providerCancelledUnits();
            r.byDate.merge(d, revenue, Long::sum);
            ListingAcc acc = perListing.computeIfAbsent(String.valueOf(row.listingId()), k -> new ListingAcc());
            if (acc.title == null) acc.title = row.listingTitle();
            acc.revenue += revenue;
            acc.sold += row.confirmedUnits();
            acc.guestCancels += row.guestCancelledUnits();
            acc.providerCancels += row.providerCancelledUnits();
        }
        r.commission = commission(r.revenue, rate);
        r.listings = perListing.entrySet().stream().map(e -> {
            ListingAcc a = e.getValue();
            long c = commission(a.revenue, rate);
            return new OperatorListingRevenue(e.getKey(), a.title, a.revenue, c, a.revenue - c, a.sold, a.guestCancels, a.providerCancels);
        }).toList();
        return r;
    }

    static LocalDate bucketStart(LocalDate d, GroupBy g) {
        return switch (g) {
            case DAY -> d;
            case MONTH -> d.withDayOfMonth(1);
            case YEAR -> d.withDayOfYear(1);
        };
    }

    static List<RevenuePoint> series(Map<LocalDate, Long> byDate, LocalDate from, LocalDate to, GroupBy g) {
        Map<LocalDate, Long> buckets = new TreeMap<>();
        for (LocalDate b = bucketStart(from, g); !b.isAfter(to); b = next(b, g)) buckets.put(b, 0L);
        byDate.forEach((d, v) -> buckets.merge(bucketStart(d, g), v, Long::sum));
        return buckets.entrySet().stream().map(e -> new RevenuePoint(e.getKey(), BigDecimal.valueOf(e.getValue()))).toList();
    }

    private static LocalDate next(LocalDate d, GroupBy g) {
        return switch (g) {
            case DAY -> d.plusDays(1);
            case MONTH -> d.plusMonths(1);
            case YEAR -> d.plusYears(1);
        };
    }
}
