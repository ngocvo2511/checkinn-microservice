package com.example.notificationservice.service;

import com.example.notificationservice.model.order.OrderConfirmedNotification;
import com.example.notificationservice.model.order.OrderLegCancelledNotification;
import com.example.notificationservice.model.order.OrderLegLine;
import com.example.notificationservice.model.order.OrderLegReminderLine;
import com.example.notificationservice.model.order.OrderLegReminderNotification;
import com.example.notificationservice.model.order.OrderRefundCompletedNotification;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/**
 * Builds order emails with Thymeleaf th:text so every order-service supplied string is HTML-escaped.
 */
class OrderEmailRenderer {

    record Rendered(String subject, String html) {}

    record LegView(String typeLabel, String title, String subtitle, String amount) {}

    private static final String FALLBACK_NAME = "bạn";
    private static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

    private final TemplateEngine templateEngine;

    OrderEmailRenderer(TemplateEngine templateEngine) {
        this.templateEngine = templateEngine;
    }

    Rendered confirmed(OrderConfirmedNotification event) {
        boolean partial = "PARTIALLY_CONFIRMED".equals(event.orderState());
        List<OrderLegLine> legs = event.legs() == null ? List.of() : event.legs();
        Context context = base(event.userName(), event.orderId());
        context.setVariable("orderTitle", orElse(event.title(), "của bạn"));
        context.setVariable("partial", partial);
        context.setVariable("confirmedLegs", legs.stream().filter(l -> !"CONFIRM_FAILED".equals(l.state())).map(this::view).toList());
        context.setVariable("refundedLegs", legs.stream().filter(l -> "CONFIRM_FAILED".equals(l.state())).map(this::view).toList());
        context.setVariable("refundAmount", vnd(event.refundAmount()));
        context.setVariable("grossAmount", vnd(event.grossAmount()));
        context.setVariable("hasDiscount", event.discountAmount() > 0);
        context.setVariable("discountAmount", vnd(event.discountAmount()));
        context.setVariable("hasPoints", event.pointsUsed() > 0);
        context.setVariable("pointsUsed", points(event.pointsUsed()));
        context.setVariable("netAmount", vnd(event.netAmount()));
        context.setVariable("paidAt", dateTime(event.paidAt()));
        String subject = partial ? "Đơn đặt chỗ được xác nhận một phần - CheckInn" : "Đơn đặt chỗ đã được xác nhận - CheckInn";
        return new Rendered(subject, templateEngine.process("order-confirmed", context));
    }

    Rendered legCancelled(OrderLegCancelledNotification event) {
        Context context = base(event.userName(), event.orderId());
        context.setVariable("orderTitle", orElse(event.orderTitle(), "của bạn"));
        context.setVariable("leg", event.leg() == null ? new LegView("Dịch vụ", "", null, vnd(0)) : view(event.leg()));
        context.setVariable("reasonText", providerReason(event.reasonCode()));
        context.setVariable("refundAmount", vnd(event.refundAmount()));
        context.setVariable("hasPoints", event.pointsReturned() > 0);
        context.setVariable("pointsReturned", points(event.pointsReturned()));
        return new Rendered("Dịch vụ trong đơn của bạn đã bị hủy - CheckInn", templateEngine.process("order-leg-cancelled", context));
    }

    Rendered refundCompleted(OrderRefundCompletedNotification event) {
        Context context = base(event.userName(), event.orderId());
        context.setVariable("orderTitle", orElse(event.orderTitle(), "của bạn"));
        context.setVariable("leg", event.leg() == null ? null : view(event.leg()));
        context.setVariable("reasonText", refundReason(event.reason()));
        context.setVariable("amount", vnd(event.amount()));
        context.setVariable("hasPoints", event.pointsReturned() > 0);
        context.setVariable("pointsReturned", points(event.pointsReturned()));
        context.setVariable("externalRef", blankToNull(event.externalRef()));
        context.setVariable("completedAt", dateTime(event.completedAt()));
        return new Rendered("Hoàn tiền thành công - CheckInn", templateEngine.process("order-refund-completed", context));
    }

    Rendered legReminder(OrderLegReminderNotification event, String frontendBaseUrl) {
        OrderLegReminderLine leg = event.leg();
        String legType = leg == null ? null : leg.legType();
        String title = leg == null ? "" : orElse(leg.title(), "");
        // Hotel and tour startsAt is local midnight of the start day, not a clock time, so an hour would be misleading.
        boolean dateOnly = "HOTEL".equals(legType) || "TOUR".equals(legType);
        Instant startsAt = leg == null ? null : leg.startsAt();
        String start = startsAt == null ? null
                : dateOnly ? DATE.format(startsAt.atZone(ZONE)) : dateTime(startsAt);
        Context context = base(event.userName(), event.orderId());
        context.setVariable("orderTitle", orElse(event.orderTitle(), "của bạn"));
        context.setVariable("leg", new LegView(legTypeLabel(legType), title, leg == null ? null : blankToNull(leg.subtitle()), null));
        context.setVariable("startLabel", "HOTEL".equals(legType) ? "Ngày nhận phòng" : dateOnly ? "Ngày khởi hành" : "Khởi hành");
        context.setVariable("start", start);
        context.setVariable("orderUrl", orderUrl(frontendBaseUrl, event.orderUrlPath()));
        String day = startsAt == null ? "" : " ngày " + DATE.format(startsAt.atZone(ZONE));
        String subject = "Nhắc lịch: " + orElse(title, legTypeLabel(legType)) + day + " - CheckInn";
        return new Rendered(subject, templateEngine.process("order-leg-reminder", context));
    }

    private static String orderUrl(String baseUrl, String path) {
        String base = baseUrl == null ? "" : baseUrl.replaceAll("/+$", "");
        if (path == null || path.isBlank()) return base;
        return base + (path.startsWith("/") ? path : "/" + path);
    }

    static String vnd(long amount) {
        DecimalFormatSymbols symbols = new DecimalFormatSymbols(Locale.ROOT);
        symbols.setGroupingSeparator('.');
        return new DecimalFormat("#,##0", symbols).format(amount) + " VNĐ";
    }

    static String providerReason(String code) {
        if (code == null) return "Nhà cung cấp đã hủy dịch vụ này.";
        return switch (code) {
            case "DEPARTURE_CANCELLED" -> "Chuyến khởi hành đã bị nhà cung cấp hủy.";
            case "MIN_GROUP_NOT_MET" -> "Chuyến đi không đủ số khách tối thiểu để khởi hành.";
            default -> "Nhà cung cấp đã hủy dịch vụ này.";
        };
    }

    static String refundReason(String reason) {
        if (reason == null) return "Hoàn tiền đơn đặt chỗ";
        return switch (reason) {
            case "GUEST_CANCEL" -> "Bạn đã hủy dịch vụ";
            case "PROVIDER_CANCELLED" -> "Nhà cung cấp đã hủy dịch vụ";
            case "CONFIRM_FAILED" -> "Dịch vụ không thể xác nhận";
            case "LATE_PAYMENT" -> "Thanh toán đến sau khi đơn đã hết hạn";
            default -> "Hoàn tiền đơn đặt chỗ";
        };
    }

    private Context base(String userName, String orderId) {
        Context context = new Context();
        context.setVariable("userName", orElse(userName, FALLBACK_NAME));
        context.setVariable("orderId", orElse(orderId, ""));
        return context;
    }

    private LegView view(OrderLegLine leg) {
        return new LegView(legTypeLabel(leg.legType()), orElse(leg.title(), ""), blankToNull(leg.subtitle()), vnd(leg.netAmount()));
    }

    private static String legTypeLabel(String legType) {
        if (legType == null) return "Dịch vụ";
        return switch (legType) {
            case "HOTEL" -> "Khách sạn";
            case "BUS" -> "Xe khách";
            case "TOUR" -> "Tour";
            default -> "Dịch vụ";
        };
    }

    private static String dateTime(Instant instant) {
        return instant == null ? null : DATE_TIME.format(instant.atZone(ZONE));
    }

    private static String points(long value) {
        return new DecimalFormat("#,##0", DecimalFormatSymbols.getInstance(Locale.ROOT)).format(value);
    }

    private static String orElse(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
