package com.example.orderservice.saga;

public class IllegalTransitionException extends IllegalStateException {

    public IllegalTransitionException(String entity, Enum<?> from, Enum<?> to) {
        super("Illegal " + entity + " transition " + from + " -> " + to);
    }
}
