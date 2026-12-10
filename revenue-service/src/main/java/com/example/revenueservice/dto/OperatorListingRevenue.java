package com.example.revenueservice.dto;

public record OperatorListingRevenue(String listingId, String title, long revenue, long commission, long netRevenue,
                                     long soldUnits, long guestCancellations, long providerCancellations) {}
