package com.example.orderservice.grpc;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

@ConfigurationProperties(prefix = "order.leg-provider")
public record LegProviderProperties(@DefaultValue("5s") Duration deadline) {
}
