package com.example.bookingservice.admission;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

@TestConfiguration
public class DisabledAdmissionConfig {
    @Bean
    HoldAdmission holdAdmission() {
        return TestAdmission.disabled();
    }
}
