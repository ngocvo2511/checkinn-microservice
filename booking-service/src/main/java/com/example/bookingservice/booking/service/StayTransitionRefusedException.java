package com.example.bookingservice.booking.service;

public class StayTransitionRefusedException extends IllegalArgumentException {
    public static final String BEFORE_ARRIVAL = "BEFORE_ARRIVAL";
    public static final String AFTER_DEPARTURE = "AFTER_DEPARTURE";

    private final String reasonCode;

    public StayTransitionRefusedException(String reasonCode) {
        super("Stay transition refused: " + reasonCode);
        this.reasonCode = reasonCode;
    }

    public String getReasonCode() {
        return reasonCode;
    }
}
