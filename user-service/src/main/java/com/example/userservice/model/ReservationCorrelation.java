package com.example.userservice.model;

/** Who owns a points reservation. Booking code paths and the recovery job act only on BOOKING rows. */
public enum ReservationCorrelation { BOOKING, ORDER }
