package com.example.userservice.dto.order;

import java.util.UUID;

public record OrderPointsEarnResponse(
        UUID commandId,
        UUID orderId,
        UUID legId,
        long earnedPoints) {}
