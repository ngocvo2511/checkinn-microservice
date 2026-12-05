package com.example.userservice.service;

public record ReviewRewardOutcome(Kind kind, long points) {
    public enum Kind { GRANTED, ALREADY_GRANTED, BLOCKED_BY_REVOCATION, REVOKED, ALREADY_REVOKED, NOTHING_TO_REVOKE }
}
