package com.example.orderservice.security;

import com.example.orderservice.web.ApiException;

import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

/**
 * Trips and orders of other users answer 404, never 403, so their existence is not revealed. Admins may read any
 * trip or order for support but never act on a guest's behalf.
 */
public final class OwnerAccess {

    private OwnerAccess() {
    }

    public static <T> T owned(Optional<T> found, Function<T, UUID> ownerOf, CurrentUser user) {
        return found.filter(entity -> user.id().equals(ownerOf.apply(entity))).orElseThrow(ApiException::notFound);
    }

    public static <T> T readable(Optional<T> found, Function<T, UUID> ownerOf, CurrentUser user) {
        return found.filter(entity -> user.admin() || user.id().equals(ownerOf.apply(entity))).orElseThrow(ApiException::notFound);
    }
}
