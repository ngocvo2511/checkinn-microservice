package com.example.revenueservice.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.time.LocalDate;
import java.util.List;

/** Raw sales facts returned by transport-service and tour-service internal report endpoints. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ProviderSales(String operatorId, LocalDate from, LocalDate to, List<Row> rows) {
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Row(String listingId, String listingTitle, LocalDate serviceDate,
                      long confirmedUnits, long confirmedAmount,
                      long guestCancelledUnits, long guestCancelledAmount, long guestRefundedAmount,
                      long providerCancelledUnits, long providerCancelledAmount) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Totals(LocalDate from, LocalDate to, long confirmedUnits, long confirmedAmount,
                         long guestCancelledUnits, long guestCancelledAmount, long guestRefundedAmount,
                         long providerCancelledUnits, long providerCancelledAmount) {}
}
