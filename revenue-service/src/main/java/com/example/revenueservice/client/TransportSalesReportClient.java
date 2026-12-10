package com.example.revenueservice.client;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.time.Duration;

@Component
public class TransportSalesReportClient extends InternalSalesReportClient {
    @Autowired
    public TransportSalesReportClient(RestTemplateBuilder builder,
                                  @Value("${transport.service.url:http://transport-service:8093}") String base,
                                  @Value("${jwt.secret:${SECRET_KEY}}") String secret,
                                  @Value("${revenue.sales-client.connect-timeout-ms:2000}") long connectMs,
                                  @Value("${revenue.sales-client.read-timeout-ms:5000}") long readMs) {
        super(builder.setConnectTimeout(Duration.ofMillis(connectMs)).setReadTimeout(Duration.ofMillis(readMs)).build(), base, secret);
    }

    TransportSalesReportClient(RestTemplate rest, String base, String secret) {
        super(rest, base, secret);
    }
}
