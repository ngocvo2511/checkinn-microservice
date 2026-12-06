package com.example.orderservice.loyalty;

public interface UserLoyaltyClient {

    /** Never throws: every failure is reported as a {@link LoyaltyCallResult}. */
    LoyaltyCallResult send(LoyaltyRequest request);
}
