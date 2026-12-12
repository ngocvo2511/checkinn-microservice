package com.example.bookingservice.payment.vnpay;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "vnpay")
public class VnPayProperties {
    private String tmnCode;
    private String hashSecret;
    private String returnUrl;
    private String payUrl;
    private String version = "2.1.0";
    private java.time.Duration minRemainingHold = java.time.Duration.ofMinutes(3);

    public String getTmnCode() { return tmnCode; }
    public void setTmnCode(String tmnCode) { this.tmnCode = tmnCode; }

    public String getHashSecret() { return hashSecret; }
    public void setHashSecret(String hashSecret) { this.hashSecret = hashSecret; }

    public String getReturnUrl() { return returnUrl; }
    public void setReturnUrl(String returnUrl) { this.returnUrl = returnUrl; }

    public String getPayUrl() { return payUrl; }
    public void setPayUrl(String payUrl) { this.payUrl = payUrl; }

    public java.time.Duration getMinRemainingHold() { return minRemainingHold; }
    public void setMinRemainingHold(java.time.Duration minRemainingHold) { this.minRemainingHold = minRemainingHold; }

    public String getVersion() { return version; }
    public void setVersion(String version) { this.version = version; }
}
