package com.example.userservice.repository;

import com.example.userservice.model.LoyaltyCommand;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Collection;
import java.util.Optional;
import java.util.UUID;

public interface LoyaltyCommandRepository extends JpaRepository<LoyaltyCommand, String> {
    Optional<LoyaltyCommand> findByBookingIdAndCommandType(UUID bookingId, String commandType);
    boolean existsByBookingIdAndCommandTypeIn(UUID bookingId, Collection<String> commandTypes);
}
