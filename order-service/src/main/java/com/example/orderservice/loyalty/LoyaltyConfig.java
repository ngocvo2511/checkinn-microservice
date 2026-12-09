package com.example.orderservice.loyalty;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class LoyaltyConfig {

    @Bean
    @ConditionalOnMissingBean(LoyaltyGateway.class)
    public LoyaltyGateway noopLoyaltyGateway() {
        return new NoopLoyaltyGateway();
    }
}
