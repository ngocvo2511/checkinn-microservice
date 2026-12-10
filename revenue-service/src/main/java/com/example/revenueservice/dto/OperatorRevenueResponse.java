package com.example.revenueservice.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public record OperatorRevenueResponse(String vertical, String operatorId, LocalDate from, LocalDate to, GroupBy groupBy,
                                      long totalRevenue, long totalCommission, long totalNetRevenue,
                                      BigDecimal commissionRate, long soldUnits, long guestCancellations,
                                      long providerCancellations, List<RevenuePoint> series,
                                      List<OperatorListingRevenue> listings) {}
