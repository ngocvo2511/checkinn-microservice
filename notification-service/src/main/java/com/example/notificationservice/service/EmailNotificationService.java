package com.example.notificationservice.service;

import com.example.notificationservice.model.BookingNotificationEvent;
import com.example.notificationservice.model.order.OrderConfirmedNotification;
import com.example.notificationservice.model.order.OrderLegCancelledNotification;
import com.example.notificationservice.model.order.OrderLegReminderNotification;
import com.example.notificationservice.model.order.OrderRefundCompletedNotification;
import jakarta.mail.internet.MimeMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;

import java.time.format.DateTimeFormatter;

@Service
public class EmailNotificationService {

    private static final Logger logger = LoggerFactory.getLogger(EmailNotificationService.class);

    private final JavaMailSender mailSender;
    private final TemplateEngine templateEngine;
    private final OrderEmailRenderer orderEmails;

    @Value("${notification.from-email}")
    private String fromEmail;

    @Value("${notification.from-name}")
    private String fromName;

    @Value("${notification.frontend-base-url:http://localhost:3000}")
    private String frontendBaseUrl;

    public EmailNotificationService(JavaMailSender mailSender, TemplateEngine templateEngine) {
        this.mailSender = mailSender;
        this.templateEngine = templateEngine;
        this.orderEmails = new OrderEmailRenderer(templateEngine);
    }

    public void sendBookingConfirmation(BookingNotificationEvent event) {
        try {
            logger.info("[NOTIFICATION_BOOKING_CONFIRMATION_EMAIL_SEND]");
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");

            helper.setFrom(fromEmail, fromName);
            helper.setTo(event.getUserEmail());
            helper.setSubject("Xác nhận đặt phòng - Booking #" + event.getBookingId());

            Context context = new Context();
            context.setVariable("userName", event.getUserName());
            context.setVariable("bookingId", event.getBookingId());
            context.setVariable("hotelName", event.getHotelName());
            context.setVariable("checkInDate", event.getCheckInDate().format(DateTimeFormatter.ofPattern("dd/MM/yyyy")));
            context.setVariable("checkOutDate", event.getCheckOutDate().format(DateTimeFormatter.ofPattern("dd/MM/yyyy")));
            context.setVariable("numberOfGuests", event.getNumberOfGuests());
            context.setVariable("numberOfRooms", event.getRooms());
            context.setVariable("roomType", event.getRoomType());
            context.setVariable("totalAmount", String.format("%,.0f VNĐ", event.getAmount()));
            context.setVariable("paymentDate", event.getPaidAt().format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")));

            String htmlContent = templateEngine.process("booking-confirmation", context);
            helper.setText(htmlContent, true);

            mailSender.send(message);
            logger.info("[NOTIFICATION_BOOKING_CONFIRMATION_EMAIL_SENT]");

        } catch (Exception e) {
            logger.error("[NOTIFICATION_BOOKING_CONFIRMATION_EMAIL_ERROR]");
            throw new IllegalStateException("Booking confirmation delivery failed");
        }
    }

    public void sendPaymentSuccessNotification(BookingNotificationEvent event) {
        String reservationNotice = "CONFIRMED".equals(event.getBookingStatus())
                ? "Phòng đã được xác nhận. Vui lòng mang theo email này khi check-in."
                : "Đã ghi nhận thanh toán nhưng đặt phòng chưa được xác nhận. Bộ phận hỗ trợ sẽ đối soát; email này không phải xác nhận nhận phòng.";
        try {
            logger.info("[NOTIFICATION_PAYMENT_SUCCESS_EMAIL_SEND]");
            
            // Simple text email
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");

            helper.setFrom(fromEmail, fromName);
            helper.setTo(event.getUserEmail());
            helper.setSubject("Thanh toán thành công - CheckInn Booking #" + event.getBookingId());

            String content = String.format("""
                    <html>
                    <body style='font-family: Arial, sans-serif;'>
                        <h2 style='color: #4CAF50;'>Thanh toán thành công!</h2>
                        <p>Xin chào <strong>%s</strong>,</p>
                        <p>Cảm ơn bạn đã đặt phòng tại <strong>%s</strong>.</p>
                        
                        <div style='background-color: #f5f5f5; padding: 15px; border-radius: 5px; margin: 20px 0;'>
                            <h3>Thông tin đặt phòng:</h3>
                            <ul style='list-style: none; padding: 0;'>
                                <li><strong>Mã đặt phòng:</strong> #%s</li>
                                <li><strong>Khách sạn:</strong> %s</li>
                                <li><strong>Ngày nhận phòng:</strong> %s</li>
                                <li><strong>Ngày trả phòng:</strong> %s</li>
                                <li><strong>Số đêm:</strong> %d đêm</li>
                                <li><strong>Số khách:</strong> %d người</li>
                                <li><strong>Số phòng:</strong> %s</li>
                                <li><strong>Loại phòng:</strong> %s</li>
                                <li><strong>Tổng tiền:</strong> %,.0f VNĐ</li>
                                <li><strong>Phương thức thanh toán:</strong> %s</li>
                            </ul>
                        </div>
                        
                        <p style='color: #666;'>%s</p>
                        <p style='color: #666;'>Nếu có bất kỳ thắc mắc nào, vui lòng liên hệ với chúng tôi.</p>
                        
                        <hr style='margin: 30px 0; border: none; border-top: 1px solid #ddd;'>
                        <p style='color: #999; font-size: 12px;'>Đây là email tự động, vui lòng không trả lời email này.</p>
                    </body>
                    </html>
                    """,
                    event.getUserName(),
                    event.getHotelName(),
                    event.getBookingId(),
                    event.getHotelName(),
                    event.getCheckInDate().format(DateTimeFormatter.ofPattern("dd/MM/yyyy")),
                    event.getCheckOutDate().format(DateTimeFormatter.ofPattern("dd/MM/yyyy")),
                    event.getNights(),
                    event.getNumberOfGuests(),
                    event.getRooms()>0 ? Integer.toString(event.getRooms()) : "Chưa có thông tin",
                    event.getRoomType() != null ? event.getRoomType() : "Chưa có thông tin",
                    event.getAmount(),
                    event.getPaymentMethod(),
                    reservationNotice
            );

            helper.setText(content, true);
            mailSender.send(message);
            
            logger.info("[NOTIFICATION_PAYMENT_SUCCESS_EMAIL_SENT]");

        } catch (Exception e) {
            logger.error("[NOTIFICATION_PAYMENT_SUCCESS_EMAIL_ERROR]");
            throw new IllegalStateException("Payment notification delivery failed");
        }
    }

    public void sendOrderConfirmed(OrderConfirmedNotification event) {
        sendOrderEmail("ORDER_CONFIRMED", event.userEmail(), () -> orderEmails.confirmed(event));
    }

    public void sendOrderLegCancelled(OrderLegCancelledNotification event) {
        sendOrderEmail("ORDER_LEG_CANCELLED", event.userEmail(), () -> orderEmails.legCancelled(event));
    }

    public void sendOrderRefundCompleted(OrderRefundCompletedNotification event) {
        sendOrderEmail("ORDER_REFUND_COMPLETED", event.userEmail(), () -> orderEmails.refundCompleted(event));
    }

    public void sendOrderLegReminder(OrderLegReminderNotification event) {
        sendOrderEmail("ORDER_LEG_REMINDER", event.userEmail(), () -> orderEmails.legReminder(event, frontendBaseUrl));
    }

    private void sendOrderEmail(String kind, String to, java.util.function.Supplier<OrderEmailRenderer.Rendered> rendered) {
        try {
            logger.info("[NOTIFICATION_{}_EMAIL_SEND]", kind);
            OrderEmailRenderer.Rendered email = rendered.get();
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");
            helper.setFrom(fromEmail, fromName);
            helper.setTo(to);
            helper.setSubject(email.subject());
            helper.setText(email.html(), true);
            mailSender.send(message);
            logger.info("[NOTIFICATION_{}_EMAIL_SENT]", kind);
        } catch (Exception e) {
            logger.error("[NOTIFICATION_{}_EMAIL_ERROR]", kind);
            throw new IllegalStateException("Order notification delivery failed");
        }
    }

    public void sendOtpVerificationEmail(String email, String otpCode) {
        try {
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");

            helper.setFrom(fromEmail, fromName);
            helper.setTo(email);
            helper.setSubject("CheckInn - Mã xác thực email");

            String content = String.format("""
                    <html>
                    <body style='font-family: Arial, sans-serif;'>
                        <div style='max-width: 600px; margin: 0 auto;'>
                            <h2 style='color: #0057FF;'>Xác thực email CheckInn</h2>
                            <p>Cảm ơn bạn đã đăng ký tài khoản CheckInn!</p>
                            
                            <div style='background-color: #f0f4ff; padding: 20px; border-radius: 8px; margin: 30px 0; text-align: center;'>
                                <p style='color: #666; margin: 0 0 10px 0;'>Mã xác thực của bạn:</p>
                                <div style='font-size: 32px; font-weight: bold; color: #0057FF; letter-spacing: 4px;'>%s</div>
                            </div>
                            
                            <p style='color: #666;'>
                                Mã này sẽ hết hạn trong <strong>10 phút</strong>. 
                                Vui lòng không chia sẻ mã này với bất kỳ ai.
                            </p>
                            
                            <p style='color: #666;'>
                                Nếu bạn không yêu cầu mã này, vui lòng bỏ qua email này.
                            </p>
                            
                            <hr style='margin: 30px 0; border: none; border-top: 1px solid #ddd;'>
                            <p style='color: #999; font-size: 12px;'>Đây là email tự động từ hệ thống CheckInn. Vui lòng không trả lời email này.</p>
                        </div>
                    </body>
                    </html>
                    """, otpCode);

            helper.setText(content, true);
            mailSender.send(message);

            logger.info("[NOTIFICATION_OTP_EMAIL_SENT]");

        } catch (Exception e) {
            logger.error("[NOTIFICATION_OTP_EMAIL_ERROR]");
            throw new IllegalStateException("OTP notification delivery failed");
        }
    }
}
