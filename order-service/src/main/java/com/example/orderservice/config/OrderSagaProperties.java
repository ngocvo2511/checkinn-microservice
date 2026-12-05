package com.example.orderservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/** holdingDeadline: how long a new or replacing order may stay HOLDING before it is abandoned. */
@ConfigurationProperties(prefix = "order.saga")
public record OrderSagaProperties(@DefaultValue("10m") Duration holdingDeadline) {
}
