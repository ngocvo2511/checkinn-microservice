package com.example.userservice.dto.order;

import java.util.UUID;

public record OrderPointsReturnResponse(
        UUID commandId,
        UUID reservationId,
        UUID refundCommandId,
        long returnedPoints,
        long totalReturnedPoints,
        long committedPoints) {}
