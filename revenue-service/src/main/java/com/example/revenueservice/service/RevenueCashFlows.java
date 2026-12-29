package com.example.revenueservice.service;
import static com.example.revenueservice.contract.UuidContract.*;

import com.example.revenueservice.client.HotelGrpcClient;
import com.example.revenueservice.dto.Coverage;
import com.example.revenueservice.entity.PaymentRecord;
import com.example.revenueservice.exception.ReportReconciliationRequiredException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.*;
import java.util.*;

/** Reporting adapter keeps existing response shapes while reading immutable cash movements. */
@Service
public class RevenueCashFlows {
    private final JdbcTemplate jdbc;
    private final HotelGrpcClient hotels;
    private final ZoneId zone;
    public RevenueCashFlows(JdbcTemplate jdbc,HotelGrpcClient hotels,@Value("${reporting.zone:Asia/Ho_Chi_Minh}") String zone) {
        this.jdbc=jdbc;this.hotels=hotels;this.zone=ZoneId.of(zone);
    }
    public List<PaymentRecord> read(String hotelId,LocalDate from,LocalDate to) {
        return readScope(hotelId==null?null:Set.of(hotelId),from,to);
    }
    public List<PaymentRecord> readOwner(String ownerId,LocalDate from,LocalDate to) {
        Set<String> owned=new HashSet<>();
        for(var hotel:hotels.ownerHotels(ownerId))owned.add(hotel.id());
        return readScope(owned,from,to);
    }
    public record PlatformRead(List<PaymentRecord> payments,Coverage coverage) {}

    // Old payment rows carry no event version and count until reviewed. Versionless events update the same row and
    // leave the resolved gap untouched, so a payment applied after the review reopens it.
    private static final String UNSETTLED_LEGACY_PAYMENTS="""
            FROM payment_records p WHERE p.event_version IS NULL AND NOT EXISTS(
              SELECT 1 FROM revenue_cashflow_gaps g
              WHERE lower(g.booking_id::text)=lower(p.booking_id::text) AND lower(g.hotel_id::text)=lower(p.hotel_id::text)
                AND g.resolved_at IS NOT NULL AND NOT EXISTS(
                  SELECT 1 FROM revenue_event_receipts a WHERE a.kind='PAYMENT' AND a.disposition='APPLIED'
                    AND lower(a.booking_id::text)=lower(p.booking_id::text) AND a.received_at>g.resolved_at))""";

    // One statement: under READ COMMITTED, separate queries could report a coverage that does not match the movements.
    // Coverage ignores the range because unsettled records have no trusted transaction date.
    private static final String PLATFORM_SQL="""
            WITH unsettled(booking,hotel) AS (
              SELECT lower(booking_id::text),lower(hotel_id::text) FROM revenue_cashflow_gaps WHERE resolved_at IS NULL
              UNION SELECT lower(p.booking_id::text),lower(p.hotel_id::text) %s
              UNION SELECT lower(coalesce(nullif(trim(booking_id::text),''),id::text)),lower(nullif(trim(payload->>'hotelId'),'')) FROM revenue_event_receipts
                    WHERE kind='PAYMENT' AND disposition='REVIEW_REQUIRED')
            SELECT c.unresolved_bookings,c.unresolved_hotels,t.*
            FROM (SELECT count(DISTINCT booking) unresolved_bookings,count(DISTINCT hotel) unresolved_hotels FROM unsettled) c
            LEFT JOIN revenue_cash_transactions t ON t.occurred_at>=? AND t.occurred_at<?
            ORDER BY t.occurred_at,t.id""".formatted(UNSETTLED_LEGACY_PAYMENTS);

    /** Recorded movements of all hotels; unsettled data is reported instead of refused. */
    public PlatformRead readPlatform(LocalDate from,LocalDate to) {
        return jdbc.query(PLATFORM_SQL,r->{
            var payments=new ArrayList<PaymentRecord>();
            Coverage coverage=null;
            while(r.next()) {
                if(coverage==null) {
                    long bookings=r.getLong("unresolved_bookings");
                    coverage=new Coverage(bookings==0,bookings,r.getLong("unresolved_hotels"));
                }
                if(r.getObject("id")!=null)payments.add(movement(r));
            }
            return new PlatformRead(payments,coverage);
        },start(from),end(to));
    }
    private List<PaymentRecord> readScope(Set<String> ids,LocalDate from,LocalDate to) {
        if(ids!=null && ids.isEmpty())return List.of();
        String clause=ids==null?"":" AND hotel_id IN ("+String.join(",",Collections.nCopies(ids.size(),"?"))+")";
        Object[] scope=ids==null?new Object[0]:ids.stream().map(com.example.revenueservice.contract.UuidContract::required).toArray();
        if(Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM revenue_cashflow_gaps WHERE resolved_at IS NULL"+clause+")",Boolean.class,scope)))
            throw new ReportReconciliationRequiredException();
        if(Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 "+UNSETTLED_LEGACY_PAYMENTS+clause+")",Boolean.class,scope)))
            throw new ReportReconciliationRequiredException();
        String reviews=ids==null?"":" AND lower(payload->>'hotelId') IN ("+String.join(",",Collections.nCopies(ids.size(),"?"))+")";
        if(Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM revenue_event_receipts WHERE kind='PAYMENT' AND disposition='REVIEW_REQUIRED'"+reviews+")",Boolean.class,ids==null?new Object[0]:ids.stream().map(v -> required(v).toString()).toArray())))
            throw new ReportReconciliationRequiredException();
        var args=new ArrayList<Object>();
        args.add(start(from));
        args.add(end(to));
        if(ids!=null)args.addAll(ids.stream().map(com.example.revenueservice.contract.UuidContract::required).toList());
        return jdbc.query("SELECT * FROM revenue_cash_transactions WHERE occurred_at>=? AND occurred_at<?"+clause+" ORDER BY occurred_at,id",(r,n)->movement(r),args.toArray());
    }
    private OffsetDateTime start(LocalDate from) {
        return OffsetDateTime.ofInstant(from.atStartOfDay(zone).toInstant(),ZoneOffset.UTC);
    }
    private OffsetDateTime end(LocalDate to) {
        return OffsetDateTime.ofInstant(to.plusDays(1).atStartOfDay(zone).toInstant(),ZoneOffset.UTC);
    }
    private PaymentRecord movement(ResultSet r) throws SQLException {
        var row=new PaymentRecord();row.setBookingId(r.getObject("booking_id",UUID.class));row.setCustomerId(r.getObject("customer_id",UUID.class));row.setHotelId(r.getObject("hotel_id",UUID.class));row.setRoomTypeId(r.getObject("room_type_id",UUID.class));
        row.setCheckInDate(r.getObject("check_in_date",LocalDate.class));row.setCheckOutDate(r.getObject("check_out_date",LocalDate.class));row.setNights(r.getInt("nights"));row.setRooms(r.getInt("rooms"));row.setAmount(r.getBigDecimal("amount"));
        row.setPaymentStatus(r.getString("kind").equals("CREDIT")?"COMPLETED":"REFUNDED");row.setPaymentMethod(r.getString("payment_method"));
        var at=r.getTimestamp("occurred_at").toInstant().atZone(zone).toLocalDateTime();row.setPaidAt(at);row.setEventAt(at);return row;
    }
}
