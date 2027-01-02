package com.example.bookingservice.payment.dto;

import java.util.UUID;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import com.example.bookingservice.payment.enums.PaymentStatus;
import com.example.bookingservice.payment.enums.PaymentMethod;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PaymentResponse {
    private String refundExecutionMode;
    private UUID id;
    private UUID bookingId;
    private BigDecimal amount;
    private PaymentMethod method;
    private PaymentStatus status;
    private String transactionId;
    private String vnpayOrderId;
    private String vnpayResponseCode;
    private String vnpayTransactionNo;
    private OffsetDateTime paidAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
