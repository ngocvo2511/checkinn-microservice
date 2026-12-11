package com.example.bookingservice.resilience;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.example.bookingservice.validation.ValidationAdvice;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

class DependencyUnavailableResponseTest {
    @RestController
    static class Failing {
        @GetMapping("/open") String open() { throw new CircuitOpenException("hotel-inventory", Duration.ofMillis(14_200)).toResponse(); }
    }

    @Test void openBreakerIs503WithRetryAfterAndTheStandardEnvelope() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(new Failing()).setControllerAdvice(new ValidationAdvice()).build();
        mvc.perform(get("/open"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Retry-After", "15"))
                .andExpect(jsonPath("$.code").value("DEPENDENCY_UNAVAILABLE"))
                .andExpect(jsonPath("$.message").value("Service temporarily unavailable"))
                .andExpect(jsonPath("$.status").value(503))
                .andExpect(jsonPath("$.requestId").isString());
    }
}
