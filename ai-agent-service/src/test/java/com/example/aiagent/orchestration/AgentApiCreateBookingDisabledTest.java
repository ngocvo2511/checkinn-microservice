package com.example.aiagent.orchestration;

import com.example.aiagent.config.AgentProperties;
import com.example.aiagent.tools.UserBearer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.context.properties.bind.*;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import static com.example.aiagent.orchestration.PublicApiHarness.*;
import static org.assertj.core.api.Assertions.*;

/** The flag: off by default, and without effect unless agent writes are on too. */
class AgentApiCreateBookingDisabledTest {
    @ParameterizedTest @CsvSource(nullValues = "-", value = {"-,-,false", "true,-,false", "-,true,false", "false,true,false", "true,false,false", "true,true,true"})
    void bothFlagsAreNeeded(String write, String booking, boolean expected) {
        var source = new MapConfigurationPropertySource();
        if (write != null) source.put("w.enabled", write);
        if (booking != null) source.put("w.booking-enabled", booking);
        assertThat(new Binder(source).bindOrCreate("w", Bindable.of(AgentProperties.Write.class)).createsBookings()).isEqualTo(expected);
    }

    @Test void withTheFlagOffBothCommandsAreRefusedEvenForAStoredCard() {
        var clock = Clock.fixed(CreateBookingStoreFailureTest.NOW, ZoneOffset.UTC);
        var store = new InMemoryConversationStore(clock); var bookings = new FakePersonalBookings();
        var app = new PublicAgentApplication(OrchestrationTest.limits(), null, store, clock,
                new PersonalBookingFlows(store, bookings, clock, new SimpleMeterRegistry(), true));
        String owner = USERS.get("A"), id = store.create(owner).conversationId();
        try (var lease = store.beginOwned(id, owner, 0)) {
            var s = lease.state();
            lease.commit(new ConversationState(id, 1, 0, List.of(), s.criteria(), List.of(), s.lastActivity(), s.expiresAt(), null, null, List.of(), null, null,
                    PersonalState.empty().withPending(CreateBookingStoreFailureTest.pending(1)), null));
        }
        var bearer = UserBearer.of(token("VALID", "A"));
        assertThatThrownBy(() -> app.read(owner, id, 1, ReadType.BOOKING_PREVIEW, null, bearer)).hasMessage("WRITE_DISABLED");
        assertThatThrownBy(() -> app.confirmCreateBooking(owner, id, 1, CreateBookingStoreFailureTest.CF, CreateBookingStoreFailureTest.CONTACT, "STANDARD_24H_V1", bearer))
                .hasMessage("WRITE_DISABLED");
        assertThat(bookings.calls).isEmpty();
    }
}
