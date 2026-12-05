package com.example.userservice.regulations;

/** The regulation could not be read; the caller must retry rather than assume a value. */
public class RegulationUnavailableException extends RuntimeException {
    public RegulationUnavailableException(String message) { super(message); }
}
