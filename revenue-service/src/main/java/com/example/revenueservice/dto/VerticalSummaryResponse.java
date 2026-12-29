package com.example.revenueservice.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public record VerticalSummaryResponse(LocalDate from, LocalDate to, BigDecimal commissionRate, List<Line> verticals) {
    public record Line(String vertical, boolean unavailable, Long revenue, Long commission, Long netRevenue, boolean incomplete) {}
}
