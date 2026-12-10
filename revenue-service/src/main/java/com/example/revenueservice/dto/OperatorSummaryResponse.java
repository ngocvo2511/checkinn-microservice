package com.example.revenueservice.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public record OperatorSummaryResponse(String vertical, String operatorId, LocalDate from, LocalDate to,
                                      long totalRevenue, long totalCommission, long totalNetRevenue,
                                      BigDecimal commissionRate, long soldUnits, long guestCancellations,
                                      long providerCancellations, List<OperatorListingRevenue> listings) {}
