package com.example.tourservice.web;

import com.example.tourservice.repository.SalesReportQueries;
import com.example.tourservice.repository.SalesReportQueries.Row;
import com.example.tourservice.repository.SalesReportQueries.Totals;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/internal/reports")
@RequiredArgsConstructor
public class InternalReportController {

    private static final long MAX_DAYS = 366;

    public record OperatorSales(String operatorId, LocalDate from, LocalDate to, List<Row> rows) {}

    public record SalesSummary(LocalDate from, LocalDate to, long confirmedUnits, long confirmedAmount, long guestCancelledUnits,
                               long guestCancelledAmount, long guestRefundedAmount, long providerCancelledUnits,
                               long providerCancelledAmount) {}

    private final SalesReportQueries queries;

    @GetMapping("/operators/{operatorId}/sales")
    public OperatorSales operatorSales(@PathVariable UUID operatorId,
                                       @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                       @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        validate(from, to);
        return new OperatorSales(operatorId.toString(), from, to, queries.byOperator(operatorId, from, to));
    }

    @GetMapping("/sales/summary")
    public SalesSummary summary(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        validate(from, to);
        Totals t = queries.summary(from, to);
        return new SalesSummary(from, to, t.confirmedUnits(), t.confirmedAmount(), t.guestCancelledUnits(),
                t.guestCancelledAmount(), t.guestRefundedAmount(), t.providerCancelledUnits(), t.providerCancelledAmount());
    }

    private static void validate(LocalDate from, LocalDate to) {
        if (from.isAfter(to) || ChronoUnit.DAYS.between(from, to) + 1 > MAX_DAYS)
            throw ApiException.badRequest("from must not be after to, and the range is at most 366 days");
    }
}
