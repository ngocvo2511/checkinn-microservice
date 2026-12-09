package com.example.notificationservice.service;

import com.example.notificationservice.model.order.OrderConfirmedNotification;
import com.example.notificationservice.model.order.OrderLegCancelledNotification;
import com.example.notificationservice.model.order.OrderLegLine;
import com.example.notificationservice.model.order.OrderRefundCompletedNotification;
import org.junit.jupiter.api.Test;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class OrderEmailRendererTest {
    private static final String XSS = "<script>alert('x')</script>";

    private final OrderEmailRenderer renderer = new OrderEmailRenderer(engine());

    private static SpringTemplateEngine engine() {
        var resolver = new ClassLoaderTemplateResolver();
        resolver.setPrefix("templates/");
        resolver.setSuffix(".html");
        resolver.setCharacterEncoding("UTF-8");
        var engine = new SpringTemplateEngine();
        engine.setTemplateResolver(resolver);
        return engine;
    }

    private static OrderLegLine leg(String state, String title, long net) {
        return new OrderLegLine("l1", "HOTEL", state, true, title, "10/01 → 13/01", null, null, net);
    }

    private static OrderConfirmedNotification confirmed(String orderState, String name, List<OrderLegLine> legs, long refund) {
        return new OrderConfirmedNotification("e1", "OrderConfirmed", Instant.parse("2027-01-01T05:00:00Z"), "o1", "u1",
                "a@example.invalid", name, orderState, "Chuyến Đà Lạt", "VND", 5_000_000, 100_000, 4_900_000, 1_000,
                refund, Instant.parse("2027-01-01T05:00:00Z"), legs);
    }

    @Test void vndUsesDotGrouping() {
        assertThat(OrderEmailRenderer.vnd(4_900_000)).isEqualTo("4.900.000 VNĐ");
        assertThat(OrderEmailRenderer.vnd(0)).isEqualTo("0 VNĐ");
    }

    @Test void confirmedEscapesUserStringsAndFormatsAmounts() {
        var html = renderer.confirmed(confirmed("CONFIRMED", XSS, List.of(leg("CONFIRMED", XSS, 588_000)), 0)).html();
        assertThat(html).doesNotContain("<script>").contains("&lt;script&gt;");
        assertThat(html).contains("4.900.000 VNĐ").contains("588.000 VNĐ").contains("Đã thanh toán");
        assertThat(html).doesNotContain("Dịch vụ không xác nhận được");
        assertThat(html).contains("12:00");
    }

    @Test void partialConfirmationListsFailedOptionalLegsAsRefunded() {
        var legs = List.of(leg("CONFIRMED", "Khách sạn A", 588_000), leg("CONFIRM_FAILED", "Tour B", 300_000));
        var rendered = renderer.confirmed(confirmed("PARTIALLY_CONFIRMED", "An", legs, 300_000));
        assertThat(rendered.subject()).contains("một phần");
        assertThat(rendered.html()).contains("Dịch vụ không xác nhận được (đã hoàn tiền)", "Tour B", "Đã hoàn 300.000 VNĐ");
        assertThat(rendered.html().indexOf("Khách sạn A")).isLessThan(rendered.html().indexOf("Dịch vụ không xác nhận được"));
    }

    @Test void legCancelledMapsReasonCodesAndNotesFullRefund() {
        var cancelled = new OrderLegCancelledNotification("e", "OrderLegCancelledByProvider", Instant.now(), "o1", "u1",
                "a@example.invalid", "An", XSS, new OrderLegLine("l", "TOUR", "CANCELLED", false, XSS, null, null, null, 588_000),
                "MIN_GROUP_NOT_MET", "VND", 588_000, 120);
        var html = renderer.legCancelled(cancelled).html();
        assertThat(html).contains("không đủ số khách tối thiểu", "toàn bộ", "588.000 VNĐ", "120").doesNotContain("<script>");
        assertThat(OrderEmailRenderer.providerReason("DEPARTURE_CANCELLED")).contains("khởi hành");
        assertThat(OrderEmailRenderer.providerReason("SOMETHING_NEW")).doesNotContain("SOMETHING_NEW");
    }

    @Test void refundCompletedShowsAmountPointsAndHandlesWholePaymentRefund() {
        var refund = new OrderRefundCompletedNotification("e", "OrderRefundCompleted", Instant.now(), "o1", "u1",
                "a@example.invalid", "An", "Đơn", "r1", null, "LATE_PAYMENT", "VND", 5_000_000, 0, XSS,
                Instant.parse("2027-01-01T05:00:00Z"));
        var html = renderer.refundCompleted(refund).html();
        assertThat(html).contains("5.000.000 VNĐ", "Thanh toán đến sau").doesNotContain("Điểm được hoàn lại", "<script>");

        var withPoints = new OrderRefundCompletedNotification("e", "OrderRefundCompleted", Instant.now(), "o1", "u1",
                "a@example.invalid", "An", "Đơn", "r1", leg("CANCELLED", "Khách sạn A", 1), "GUEST_CANCEL", "VND", 588_000,
                120, null, null);
        assertThat(renderer.refundCompleted(withPoints).html()).contains("Điểm được hoàn lại", "120", "Khách sạn A");
    }

    @Test void missingNameFallsBack() {
        var html = renderer.confirmed(confirmed("CONFIRMED", null, List.of(), 0)).html();
        assertThat(html).contains("Xin chào <strong>bạn</strong>");
    }
}
