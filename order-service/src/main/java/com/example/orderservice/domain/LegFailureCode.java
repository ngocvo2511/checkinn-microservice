package com.example.orderservice.domain;

public enum LegFailureCode {
    CONFLICT, NOT_SELLABLE, PRICE_CHANGED, HOLD_EXPIRED, PROVIDER_ERROR,
    /** The order ended before a Hold was ever sent for the leg; never used once a Hold was attempted (D14). */
    ABANDONED
}
