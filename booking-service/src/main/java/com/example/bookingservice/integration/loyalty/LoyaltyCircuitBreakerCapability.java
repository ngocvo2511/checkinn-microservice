package com.example.bookingservice.integration.loyalty;

import com.example.bookingservice.resilience.CircuitBreakers;
import com.example.bookingservice.resilience.RemoteFailures;
import feign.Capability;
import feign.Client;

/** Public on purpose: Feign finds and invokes {@code enrich(Client)} reflectively. */
public final class LoyaltyCircuitBreakerCapability implements Capability {
    private final CircuitBreakers breakers;

    public LoyaltyCircuitBreakerCapability(CircuitBreakers breakers) {
        this.breakers = breakers;
    }

    @Override
    public Client enrich(Client client) {
        return (request, options) -> breakers.callIo(CircuitBreakers.USER_LOYALTY,
                () -> client.execute(request, options), response -> RemoteFailures.isServerError(response.status()));
    }
}
