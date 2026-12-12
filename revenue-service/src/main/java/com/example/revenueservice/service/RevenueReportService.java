package com.example.revenueservice.service;

import static com.example.revenueservice.contract.UuidContract.*;
import com.example.revenueservice.client.HotelCapacityClient;
import com.example.revenueservice.client.HotelGrpcClient;
import com.example.revenueservice.dto.AdminRevenueResponse;
import com.example.revenueservice.dto.AdminSummaryResponse;
import com.example.revenueservice.dto.BookingStatusBreakdown;
import com.example.revenueservice.dto.CustomerAnalytics;
import com.example.revenueservice.dto.GrowthMetrics;
import com.example.revenueservice.dto.GroupBy;
import com.example.revenueservice.dto.HotelRevenueSeries;
import com.example.revenueservice.dto.HotelSummaryItem;
import com.example.revenueservice.dto.OccupancyResponse;
import com.example.revenueservice.dto.OwnerRevenueResponse;
import com.example.revenueservice.dto.OwnerSummaryResponse;
import com.example.revenueservice.dto.RegionalRevenue;
import com.example.revenueservice.dto.RevenuePoint;
import com.example.revenueservice.dto.RevenueResponse;
import com.example.revenueservice.dto.RoomTypeRevenue;
import com.example.revenueservice.dto.SummaryResponse;
import com.example.revenueservice.dto.TopHotelItem;
import com.example.revenueservice.entity.BookingStatusRecord;
import com.example.revenueservice.entity.PaymentRecord;
import com.example.revenueservice.grpc.GetHotelByIdResponse;
import com.example.revenueservice.grpc.RoomTypeBasic;
import com.example.revenueservice.repository.BookingStatusRecordRepository;
import com.example.revenueservice.repository.PaymentRecordRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.*;

@Service
public class RevenueReportService {

    private final RevenueCashFlows cashFlows;
    private final BookingStatusRecordRepository bookingStatusRecordRepository;
    private final HotelCapacityClient hotelCapacityClient;
    private final HotelGrpcClient hotelGrpcClient;
    private final com.example.revenueservice.regulations.RegulationClient regulationClient;
    private static final Set<String> VALID_OCCUPANCY_STATUS =
            Set.of(
                    "CONFIRMED",
                    "CHECKED_IN",
                    "CHECKED_OUT"
            );

            private static final Logger logger = LoggerFactory.getLogger(RevenueReportService.class);

    private static final String UNKNOWN_HOTEL = "Khách sạn không xác định";
    private final ZoneId zone;

    public RevenueReportService(RevenueCashFlows cashFlows,
                                BookingStatusRecordRepository bookingStatusRecordRepository,
                                HotelCapacityClient hotelCapacityClient,
                                HotelGrpcClient hotelGrpcClient,
                                com.example.revenueservice.regulations.RegulationClient regulationClient) {
        this(cashFlows, bookingStatusRecordRepository, hotelCapacityClient, hotelGrpcClient, regulationClient, "Asia/Ho_Chi_Minh");
    }

    @org.springframework.beans.factory.annotation.Autowired
    public RevenueReportService(RevenueCashFlows cashFlows,
                                BookingStatusRecordRepository bookingStatusRecordRepository,
                                HotelCapacityClient hotelCapacityClient,
                                HotelGrpcClient hotelGrpcClient,
                                com.example.revenueservice.regulations.RegulationClient regulationClient,
                                @org.springframework.beans.factory.annotation.Value("${reporting.zone:Asia/Ho_Chi_Minh}") String zone) {
        this.zone = ZoneId.of(zone);
        this.cashFlows = cashFlows;
        this.bookingStatusRecordRepository = bookingStatusRecordRepository;
        this.hotelCapacityClient = hotelCapacityClient;
        this.hotelGrpcClient = hotelGrpcClient;
        this.regulationClient = regulationClient;
    }

    private final class HotelLookup {
        private final Map<String, HotelGrpcClient.HotelOwnerInfo> infos = new HashMap<>();
        private final Map<String, Double> occupancies = new HashMap<>();
        private final LocalDate from;
        private final LocalDate to;
        HotelLookup(LocalDate from, LocalDate to) { this.from = from; this.to = to; }

        HotelGrpcClient.HotelOwnerInfo info(String hotelId) {
            return infos.computeIfAbsent(hotelId, id -> hotelGrpcClient.getHotelInfo(id));
        }

        HotelGrpcClient.HotelOwnerInfo infoOrUnknown(String hotelId) {
            try {
                return info(hotelId);
            } catch (org.springframework.web.server.ResponseStatusException ex) {
                if (ex.getStatusCode() != org.springframework.http.HttpStatus.NOT_FOUND) throw ex;
                return new HotelGrpcClient.HotelOwnerInfo(UNKNOWN_HOTEL, null, null);
            }
        }

        double occupancyRate(String hotelId) {
            Double cached = occupancies.get(hotelId);
            if (cached == null) {
                cached = occupancy(hotelId, from, to).occupancyRate();
                occupancies.put(hotelId, cached);
            }
            return cached;
        }

        double occupancyRateOrZero(String hotelId) {
            try {
                return occupancyRate(hotelId);
            } catch (org.springframework.web.server.ResponseStatusException ex) {
                if (ex.getStatusCode() != org.springframework.http.HttpStatus.NOT_FOUND) throw ex;
                return 0.0;
            }
        }
    }

    // The repository BETWEEN is inclusive on both ends; the window is half-open so 00:00 of the next day belongs to the next period.
    private List<BookingStatusRecord> withinWindow(List<BookingStatusRecord> records, LocalDateTime start, LocalDateTime end) {
        return new ArrayList<>(records.stream()
                .filter(r -> r.getEventAt() != null && !r.getEventAt().isBefore(start) && r.getEventAt().isBefore(end)).toList());
    }

    private LocalDateTime windowStart(LocalDate from) {
        return from.atStartOfDay(zone).toLocalDateTime();
    }

    private LocalDateTime windowEnd(LocalDate to) {
        return to.plusDays(1).atStartOfDay(zone).toLocalDateTime();
    }

    @Transactional(readOnly = true)
    public RevenueResponse revenue(String hotelId, LocalDate from, LocalDate to, GroupBy groupBy) {
        logger.info("Calculating revenue hotelId={} from={} to={} groupBy={}", hotelId, from, to, groupBy);
        LocalDateTime start = windowStart(from);
        LocalDateTime end = windowEnd(to);
        List<PaymentRecord> payments = hotelId == null
                ? cashFlows.read(null, from, to)
                : cashFlows.read(hotelId, from, to);

        Map<LocalDate, BigDecimal> buckets = new TreeMap<>();
        for (PaymentRecord record : payments) {
            BigDecimal signedAmount = record.getPaymentStatus() != null && record.getPaymentStatus().equalsIgnoreCase("REFUNDED")
                    ? record.getAmount().negate()
                    : record.getAmount();
            LocalDate keyDate = resolvePeriod(record, groupBy);
            buckets.merge(keyDate, signedAmount, BigDecimal::add);
        }

        List<RevenuePoint> points = new ArrayList<>();
        for (Map.Entry<LocalDate, BigDecimal> entry : buckets.entrySet()) {
            points.add(new RevenuePoint(entry.getKey(), entry.getValue()));
        }
        return new RevenueResponse(points);
    }

    @Transactional(readOnly = true)
    public SummaryResponse summary(String hotelId, LocalDate from, LocalDate to) {
        logger.info("Calculating summary hotelId={} from={} to={}", hotelId, from, to);
        LocalDateTime start = windowStart(from);
        LocalDateTime end = windowEnd(to);

        List<PaymentRecord> payments = hotelId == null
            ? cashFlows.read(null, from, to)
            : cashFlows.read(hotelId, from, to);
        BigDecimal totalRevenue = BigDecimal.ZERO;
        int completedCount = 0;
        Set<String> completedBookings=new HashSet<>();
        for (PaymentRecord record : payments) {
            BigDecimal signed = record.getPaymentStatus() != null && record.getPaymentStatus().equalsIgnoreCase("REFUNDED")
                    ? record.getAmount().negate()
                    : record.getAmount();
            totalRevenue = totalRevenue.add(signed);
            if (record.getPaymentStatus() != null && record.getPaymentStatus().equalsIgnoreCase("COMPLETED")) {
                if(completedBookings.add(text(record.getBookingId())))completedCount++;
            }
        }

        BigDecimal averageRevenue = completedCount > 0
                ? totalRevenue.divide(BigDecimal.valueOf(completedCount), 2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;

        double cancellationRate = calculateCancellationRate(hotelId, start, end);
        Double occupancyRate = hotelId == null ? null : occupancy(hotelId, from, to).occupancyRate();

        return new SummaryResponse(totalRevenue, averageRevenue, occupancyRate, cancellationRate);
    }

    @Transactional(readOnly = true)
    public OccupancyResponse occupancy(String hotelId, LocalDate from, LocalDate to) {
        logger.info("Calculating occupancy hotelId={} from={} to={}", hotelId, from, to);

        List<BookingStatusRecord> records =
                hotelId == null
                        ? bookingStatusRecordRepository.findActiveBookings(from, to)
                        : bookingStatusRecordRepository.findActiveBookingsByHotel(required(hotelId), from, to);

        long roomNights = 0;

        for (BookingStatusRecord r : records) {
            if (!VALID_OCCUPANCY_STATUS.contains(r.getBookingStatus())) {
                continue;
            }

            LocalDate stayFrom = r.getCheckInDate().isAfter(from)
                    ? r.getCheckInDate()
                    : from;

            LocalDate stayTo = r.getCheckOutDate().isBefore(to.plusDays(1))
                    ? r.getCheckOutDate()
                    : to.plusDays(1);

            long nights = ChronoUnit.DAYS.between(stayFrom, stayTo);
            if (nights > 0) {
                roomNights += nights * r.getRooms();
            }
        }
        GetHotelByIdResponse info = hotelGrpcClient.getHotelById(hotelId);
        long totalRooms = 0;
        for(RoomTypeBasic roomType : info.getRoomTypesList()){
            totalRooms += roomType.getTotal();
        }
        long days = ChronoUnit.DAYS.between(from, to) + 1;
        long capacityNights = totalRooms * days;
        logger.debug("capacityNights={} roomNights={}", capacityNights, roomNights);

        double occupancyRate =
                capacityNights > 0 ? (double) roomNights / capacityNights : 0;

        return new OccupancyResponse(occupancyRate, roomNights, capacityNights);
    }


    private double calculateCancellationRate(String hotelId, LocalDateTime start, LocalDateTime end) {
        List<BookingStatusRecord> records = withinWindow(hotelId == null
                ? bookingStatusRecordRepository.findByEventAtBetween(start, end)
                : bookingStatusRecordRepository.findByHotelIdAndEventAtBetween(required(hotelId), start, end), start, end);
        Map<String, BookingStatusRecord> latestByBooking = new HashMap<>();
        records.sort(Comparator.comparing(BookingStatusRecord::getEventAt));
        for (BookingStatusRecord record : records) {
            latestByBooking.put(text(record.getBookingId()), record);
        }

        if (latestByBooking.isEmpty()) {
            return 0.0;
        }

        long cancelled = latestByBooking.values().stream()
                .filter(r -> {
                    String status = r.getBookingStatus();
                    return status != null && (status.equalsIgnoreCase("CANCELLED") || status.equalsIgnoreCase("NO_SHOW"));
                })
                .count();

        return (double) cancelled / latestByBooking.size();
    }

    private LocalDate resolvePeriod(PaymentRecord record, GroupBy groupBy) {
        LocalDate baseDate = record.getPaidAt() != null ? record.getPaidAt().toLocalDate() : record.getEventAt().toLocalDate();
        return switch (groupBy) {
            case MONTH -> baseDate.withDayOfMonth(1);
            case YEAR -> baseDate.withDayOfYear(1);
            default -> baseDate;
        };
    }

    @Transactional(readOnly = true)
    public OwnerRevenueResponse ownerRevenue(String ownerId, LocalDate from, LocalDate to, GroupBy groupBy) {
        LocalDateTime start = windowStart(from);
        LocalDateTime end = windowEnd(to);
        List<PaymentRecord> payments = cashFlows.readOwner(ownerId, from, to);
        HotelLookup lookup = new HotelLookup(from, to);

        Map<String, List<PaymentRecord>> byHotel = new HashMap<>();
        for (PaymentRecord record : payments) {
            HotelGrpcClient.HotelOwnerInfo info = lookup.info(text(record.getHotelId()));
            // include when owner matches (case-insensitive) and owner id is present
            if (info.ownerId() != null && ownerId != null && info.ownerId().equalsIgnoreCase(ownerId)) {
                byHotel.computeIfAbsent(text(record.getHotelId()), k -> new ArrayList<>()).add(record);
            }
        }

        List<HotelRevenueSeries> series = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        for (Map.Entry<String, List<PaymentRecord>> entry : byHotel.entrySet()) {
            String hid = entry.getKey();
            HotelGrpcClient.HotelOwnerInfo info = lookup.info(hid);
            RevenueResponse revenue = buildRevenueFromRecords(entry.getValue(), groupBy);
            BigDecimal hotelSum = revenue.data().stream()
                    .map(RevenuePoint::amount)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            total = total.add(hotelSum);
            series.add(new HotelRevenueSeries(hid, info.hotelName(), revenue));
        }
        series.sort(Comparator.comparing(HotelRevenueSeries::hotelName, Comparator.nullsLast(String::compareToIgnoreCase)));
        return new OwnerRevenueResponse(total, series);
    }

    @Transactional(readOnly = true)
    public OwnerSummaryResponse ownerSummary(String ownerId, LocalDate from, LocalDate to) {
        BigDecimal reportCommissionRate=regulationClient.getCommissionRate();
        LocalDateTime start = windowStart(from);
        LocalDateTime end = windowEnd(to);
        List<PaymentRecord> payments = cashFlows.readOwner(ownerId, from, to);
        HotelLookup lookup = new HotelLookup(from, to);

        Map<String, List<PaymentRecord>> paymentsByHotel = new HashMap<>();
        Map<String, List<BookingStatusRecord>> statusByHotel = new HashMap<>();

        for (PaymentRecord record : payments) {
            HotelGrpcClient.HotelOwnerInfo info = lookup.info(text(record.getHotelId()));
            logger.debug("OwnerId: {} , Hotel OwnerId: {}", ownerId, info.ownerId());
            if (info.ownerId() != null && info.ownerId().equalsIgnoreCase(ownerId)) {
                paymentsByHotel.computeIfAbsent(text(record.getHotelId()), k -> new ArrayList<>()).add(record);
            }
        }

        List<BookingStatusRecord> statuses = withinWindow(bookingStatusRecordRepository.findByEventAtBetween(start, end), start, end);
        for (BookingStatusRecord record : statuses) {
            String statusHotelId = text(record.getHotelId());
            if (paymentsByHotel.containsKey(statusHotelId)) {
                statusByHotel.computeIfAbsent(statusHotelId, k -> new ArrayList<>()).add(record);
            }
        }

        List<HotelSummaryItem> items = new ArrayList<>();
        BigDecimal totalRevenue = BigDecimal.ZERO;

        for (Map.Entry<String, List<PaymentRecord>> entry : paymentsByHotel.entrySet()) {
            String hid = entry.getKey();
            HotelGrpcClient.HotelOwnerInfo info = lookup.info(hid);

            BigDecimal hotelRevenue = BigDecimal.ZERO;
            int completedCount = 0;
        Set<String> completedBookings=new HashSet<>();
            for (PaymentRecord record : entry.getValue()) {
                BigDecimal signed = record.getPaymentStatus() != null && record.getPaymentStatus().equalsIgnoreCase("REFUNDED")
                        ? record.getAmount().negate()
                        : record.getAmount();
                hotelRevenue = hotelRevenue.add(signed);
                if (record.getPaymentStatus() != null && record.getPaymentStatus().equalsIgnoreCase("COMPLETED")) {
                    if(completedBookings.add(text(record.getBookingId())))completedCount++;
                }
            }
            totalRevenue = totalRevenue.add(hotelRevenue);
            BigDecimal avg = completedCount > 0
                    ? hotelRevenue.divide(BigDecimal.valueOf(completedCount), 2, RoundingMode.HALF_UP)
                    : BigDecimal.ZERO;

            List<BookingStatusRecord> hotelStatuses = statusByHotel.getOrDefault(hid, List.of());
            double cancelRate = calculateCancellationRateInternal(hotelStatuses);

            // Calculate platform commission (dynamic) and net revenue
            BigDecimal commissionRate = reportCommissionRate;
            BigDecimal platformCommission = hotelRevenue.multiply(commissionRate);
            BigDecimal netRevenue = hotelRevenue.multiply(BigDecimal.ONE.subtract(commissionRate));

            double occupancyRate = lookup.occupancyRate(hid);

            items.add(new HotelSummaryItem(
                    hid, 
                    info.hotelName(), 
                    hotelRevenue, 
                    avg, 
                    occupancyRate, 
                    cancelRate,
                    platformCommission,
                    netRevenue,
                    null, // bookingStatusBreakdown
                    null  // roomTypeRevenue
            ));
        }

        items.sort(Comparator.comparing(HotelSummaryItem::hotelName, Comparator.nullsLast(String::compareToIgnoreCase)));
        
        // Calculate totals for net revenue and commission
        BigDecimal commissionRate = reportCommissionRate;
        BigDecimal totalNetRevenue = totalRevenue != null ? totalRevenue.multiply(BigDecimal.ONE.subtract(commissionRate)) : BigDecimal.ZERO;
        BigDecimal totalCommission = totalRevenue != null ? totalRevenue.multiply(commissionRate) : BigDecimal.ZERO;
        
        return new OwnerSummaryResponse(totalRevenue, totalNetRevenue, totalCommission, items,reportCommissionRate);
    }

    private RevenueResponse buildRevenueFromRecords(List<PaymentRecord> records, GroupBy groupBy) {
        Map<LocalDate, BigDecimal> buckets = new TreeMap<>();
        for (PaymentRecord record : records) {
            BigDecimal signedAmount = record.getPaymentStatus() != null && record.getPaymentStatus().equalsIgnoreCase("REFUNDED")
                    ? record.getAmount().negate()
                    : record.getAmount();
            LocalDate keyDate = resolvePeriod(record, groupBy);
            buckets.merge(keyDate, signedAmount, BigDecimal::add);
        }
        List<RevenuePoint> points = new ArrayList<>();
        for (Map.Entry<LocalDate, BigDecimal> entry : buckets.entrySet()) {
            points.add(new RevenuePoint(entry.getKey(), entry.getValue()));
        }
        return new RevenueResponse(points);
    }

    private double calculateCancellationRateInternal(List<BookingStatusRecord> records) {
        Map<String, BookingStatusRecord> latestByBooking = new HashMap<>();
        records=new ArrayList<>(records);
        records.sort(Comparator.comparing(BookingStatusRecord::getEventAt));
        for (BookingStatusRecord record : records) {
            latestByBooking.put(text(record.getBookingId()), record);
        }
        if (latestByBooking.isEmpty()) {
            return 0.0;
        }
        long cancelled = latestByBooking.values().stream()
                .filter(r -> {
                    String status = r.getBookingStatus();
                    return status != null && (status.equalsIgnoreCase("CANCELLED") || status.equalsIgnoreCase("NO_SHOW"));
                })
                .count();
        return (double) cancelled / latestByBooking.size();
    }

    // ============== ADMIN METHODS ==============

    @Transactional(readOnly = true)
    public AdminSummaryResponse adminSummary(LocalDate from, LocalDate to) {
        BigDecimal reportCommissionRate=regulationClient.getCommissionRate();
        LocalDateTime start = windowStart(from);
        LocalDateTime end = windowEnd(to);
        
        List<PaymentRecord> allPayments = cashFlows.read(null, from, to);
        List<BookingStatusRecord> allStatuses = withinWindow(bookingStatusRecordRepository.findByEventAtBetween(start, end), start, end);
        
        BigDecimal totalRevenue = BigDecimal.ZERO;
        long totalBookings = 0;
        Set<String> completedBookings=new HashSet<>();
        BigDecimal totalCommission = BigDecimal.ZERO;
        
        for (PaymentRecord record : allPayments) {
            BigDecimal signed = record.getPaymentStatus() != null && record.getPaymentStatus().equalsIgnoreCase("REFUNDED")
                    ? record.getAmount().negate()
                    : record.getAmount();
            totalRevenue = totalRevenue.add(signed);
            
            BigDecimal commission = signed.multiply(reportCommissionRate);
            totalCommission = totalCommission.add(commission);
            
            if (record.getPaymentStatus() != null && record.getPaymentStatus().equalsIgnoreCase("COMPLETED")) {
                if(completedBookings.add(text(record.getBookingId())))totalBookings++;
            }
        }
        
        double systemCancellationRate = calculateCancellationRateInternal(allStatuses);
        HotelLookup lookup = new HotelLookup(from, to);
        List<TopHotelItem> topHotels = topHotels(allPayments, 10, lookup, from, to);
        List<RegionalRevenue> regionalBreakdown = getRegionalBreakdown(allPayments, lookup);
        BigDecimal currentRevenue = netRevenue(allPayments);
        GrowthMetrics monthlyGrowth = periodGrowth(currentRevenue, previousPeriodStart(from, to), from.minusDays(1));
        GrowthMetrics yearlyGrowth = periodGrowth(currentRevenue, from.minusYears(1), to.minusYears(1));
        CustomerAnalytics customerAnalytics = calculateCustomerAnalytics(allPayments, lookup);
        
        return new AdminSummaryResponse(
                totalRevenue,
                totalCommission,
                totalBookings,
                reportCommissionRate,
                systemCancellationRate,
                topHotels,
                regionalBreakdown,
                monthlyGrowth,
                yearlyGrowth,
                customerAnalytics
        );
    }

    @Transactional(readOnly = true)
    public AdminRevenueResponse adminRevenue(LocalDate from, LocalDate to, GroupBy groupBy) {
        LocalDateTime start = windowStart(from);
        LocalDateTime end = windowEnd(to);
        List<PaymentRecord> payments = cashFlows.read(null, from, to);
        HotelLookup lookup = new HotelLookup(from, to);
        
        RevenueResponse systemRevenue = buildRevenueFromRecords(payments, groupBy);
        
        Map<String, List<PaymentRecord>> byHotel = new HashMap<>();
        for (PaymentRecord record : payments) {
            byHotel.computeIfAbsent(text(record.getHotelId()), k -> new ArrayList<>()).add(record);
        }
        
        List<HotelRevenueSeries> hotelBreakdown = new ArrayList<>();
        for (Map.Entry<String, List<PaymentRecord>> entry : byHotel.entrySet()) {
            String hid = entry.getKey();
            HotelGrpcClient.HotelOwnerInfo info = lookup.infoOrUnknown(hid);
            RevenueResponse hotelRevenue = buildRevenueFromRecords(entry.getValue(), groupBy);
            hotelBreakdown.add(new HotelRevenueSeries(hid, info.hotelName(), hotelRevenue));
        }
        
        hotelBreakdown.sort(Comparator.comparing(HotelRevenueSeries::hotelName, Comparator.nullsLast(String::compareToIgnoreCase)));
        
        return new AdminRevenueResponse(systemRevenue.data().stream()
                .map(RevenuePoint::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add), systemRevenue.data(), hotelBreakdown);
    }

    @Transactional(readOnly = true)
    public List<TopHotelItem> getTopHotels(LocalDate from, LocalDate to, int limit) {
        return topHotels(cashFlows.read(null, from, to), limit, new HotelLookup(from, to), from, to);
    }

    private List<TopHotelItem> topHotels(List<PaymentRecord> allPayments, int limit, HotelLookup lookup, LocalDate from, LocalDate to) {
        Map<String, List<PaymentRecord>> byHotel = new HashMap<>();
        Map<String, Set<String>> bookingCountByHotel = new HashMap<>();
        
        for (PaymentRecord record : allPayments) {
            byHotel.computeIfAbsent(text(record.getHotelId()), k -> new ArrayList<>()).add(record);
            if (record.getPaymentStatus() != null && record.getPaymentStatus().equalsIgnoreCase("COMPLETED")) {
                bookingCountByHotel.computeIfAbsent(text(record.getHotelId()),key->new HashSet<>()).add(text(record.getBookingId()));
            }
        }
        
        List<TopHotelItem> items = new ArrayList<>();
        
        for (Map.Entry<String, List<PaymentRecord>> entry : byHotel.entrySet()) {
            String hotelId = entry.getKey();
            HotelGrpcClient.HotelOwnerInfo info = lookup.infoOrUnknown(hotelId);
            BigDecimal revenue = netRevenue(entry.getValue());
            String city = info.city() != null ? info.city() : "Unknown";
            long bookingCount = bookingCountByHotel.getOrDefault(hotelId, Set.of()).size();
            double occupancyRate = lookup.occupancyRateOrZero(hotelId);
            
            items.add(new TopHotelItem(
                    hotelId,
                    info.hotelName(),
                    city,
                    revenue,
                    bookingCount,
                    occupancyRate
            ));
        }
        
        return items.stream()
                .sorted(Comparator.comparing(TopHotelItem::totalRevenue).reversed())
                .limit(limit)
                .toList();
    }

    private List<RegionalRevenue> getRegionalBreakdown(List<PaymentRecord> allPayments, HotelLookup lookup) {

        Map<String, List<PaymentRecord>> byCity = new HashMap<>();
        Map<String, Set<String>> hotelsByCity = new HashMap<>();
        
        for (PaymentRecord record : allPayments) {
            HotelGrpcClient.HotelOwnerInfo info = lookup.infoOrUnknown(text(record.getHotelId()));
            String city = info.city() != null ? info.city() : "Unknown";
            
            byCity.computeIfAbsent(city, k -> new ArrayList<>()).add(record);
            hotelsByCity.computeIfAbsent(city, k -> new HashSet<>()).add(text(record.getHotelId()));
        }
        
        List<RegionalRevenue> regional = new ArrayList<>();
        for (Map.Entry<String, List<PaymentRecord>> entry : byCity.entrySet()) {
            BigDecimal revenue = entry.getValue().stream()
                    .map(p -> p.getPaymentStatus() != null && p.getPaymentStatus().equalsIgnoreCase("REFUNDED")
                            ? p.getAmount().negate()
                            : p.getAmount())
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            
            long hotelCount = hotelsByCity.getOrDefault(entry.getKey(), new HashSet<>()).size();
            BigDecimal avgRevenue = hotelCount > 0 ? revenue.divide(BigDecimal.valueOf(hotelCount), 2, RoundingMode.HALF_UP) : BigDecimal.ZERO;
            
            regional.add(new RegionalRevenue(entry.getKey(), revenue, hotelCount, avgRevenue));
        }
        
        return regional.stream()
                .sorted(Comparator.comparing(RegionalRevenue::totalRevenue).reversed())
                .toList();
    }

    private LocalDate previousPeriodStart(LocalDate from, LocalDate to) {
        return from.minusDays(ChronoUnit.DAYS.between(from, to) + 1);
    }

    private GrowthMetrics periodGrowth(BigDecimal currRevenue, LocalDate previousFrom, LocalDate previousTo) {
        BigDecimal prevRevenue = netRevenue(cashFlows.read(null, previousFrom, previousTo));
        BigDecimal growth = currRevenue.subtract(prevRevenue);
        Double growthRate = prevRevenue.signum() == 0
                ? null
                : growth.divide(prevRevenue.abs(), 4, RoundingMode.HALF_UP).multiply(BigDecimal.valueOf(100)).doubleValue();
        return new GrowthMetrics(currRevenue, prevRevenue, growthRate, growth);
    }

    private BigDecimal netRevenue(List<PaymentRecord> payments) {
        return payments.stream()
                .map(p -> p.getPaymentStatus() != null && p.getPaymentStatus().equalsIgnoreCase("REFUNDED")
                        ? p.getAmount().negate()
                        : p.getAmount())
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private CustomerAnalytics calculateCustomerAnalytics(List<PaymentRecord> payments, HotelLookup lookup) {
        Set<String> uniqueCustomers = new HashSet<>();
        Set<String> uniqueHotelOwners = new HashSet<>();
        
        for (PaymentRecord p : payments) {
            if (p.getPaymentStatus() != null && p.getPaymentStatus().equalsIgnoreCase("COMPLETED")) {
                uniqueCustomers.add(text(p.getCustomerId()));
                
                // Get hotel owner info
                HotelGrpcClient.HotelOwnerInfo info = lookup.infoOrUnknown(text(p.getHotelId()));
                if (info.ownerId() != null) {
                    uniqueHotelOwners.add(info.ownerId());
                }
            }
        }
        
        long totalCustomers = uniqueCustomers.size();
        long totalHotelOwners = uniqueHotelOwners.size();
        
        return new CustomerAnalytics(totalCustomers, totalHotelOwners);
    }
}
