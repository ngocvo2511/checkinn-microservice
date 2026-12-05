package com.example.bookingservice.booking.dto;

import java.util.UUID;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import com.example.bookingservice.booking.enums.BookingMode;
import com.example.bookingservice.booking.enums.BookingStatus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class BookingResponse {
    private UUID id;
    private UUID userId;
    private UUID hotelId;
    private String hotelName;
    private LocalDate checkInDate;
    private LocalDate checkOutDate;
    private Integer adults;
    private Integer children;
    private BookingStatus status;
    private BigDecimal totalAmount;
    private BigDecimal paidAmount;
    private String voucherCode;
    private BigDecimal voucherDiscount;
    private Long earnedPoints;  // Điểm tích lũy từ booking này
    private String loyaltyStatus;
    private Long usedPoints;    // Điểm đã sử dụng để giảm giá
    private BigDecimal pointsDiscountAmount;  // Số tiền giảm từ điểm
    private String contactName;
    private String contactEmail;
    private String contactPhone;
    private String specialRequests;
    private String paymentMethod; // HOTEL, VNPAY - lấy từ Payment entity
    private String onsiteReservationStatus;
    private String paidReservationStatus;
    private UUID holdId;
    private java.time.Instant holdExpiresAt;
    private String cancellationPolicyVersion;
    private java.time.Instant checkInAt;
    private java.time.Instant freeCancellationUntil;
    private BookingMode bookingMode;
    private UUID orderId;
    private List<BookingItemResponse> items;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
