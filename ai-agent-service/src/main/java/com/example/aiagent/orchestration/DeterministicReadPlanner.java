package com.example.aiagent.orchestration;

import com.example.aiagent.tools.ToolId;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import java.util.*;

/**
 * Application-built READ proposals for the tools {@link PolicyExecutor#exposed} currently offers. Arguments come only
 * from the trusted scope, server-validated criteria and current evidence, never from chat or model text. The proposals
 * still go through {@link PolicyExecutor#executeRound}: admission, exact-argument matching, duplicate suppression and
 * the proposal/round/HTTP budget are unchanged. Unknown required values yield no proposal (the policy would deny it).
 */
final class DeterministicReadPlanner {
    private static final ObjectMapper JSON = new ObjectMapper();

    List<ToolExecutionRequest> proposals(Set<ToolId> offered, PolicyExecutor.Scope scope, SearchCriteriaState criteria) {
        var result = new ArrayList<ToolExecutionRequest>();
        // Stable order (enum order) keeps the dispatch sequence deterministic for one round.
        var ordered = EnumSet.noneOf(ToolId.class); ordered.addAll(offered);
        for (var id : ordered) {
            var args = arguments(id, scope, criteria);
            if (args != null) result.add(ToolExecutionRequest.builder().id(UUID.randomUUID().toString())
                    .name(id.toolName()).arguments(args.toString()).build());
        }
        return List.copyOf(result);
    }

    /** Exact contract of {@code tools/read-input-schemas.json}; A01 defaults (page/size/sort) are added downstream. */
    static ObjectNode arguments(ToolId id, PolicyExecutor.Scope scope, SearchCriteriaState criteria) {
        var args = JSON.createObjectNode();
        switch (id) {
            case A01 -> args.setAll(criteria.searchArguments());
            case A02, A03 -> { if (scope.hotelId() == null) return null; args.put("hotelId", scope.hotelId()); }
            case A04 -> { if (scope.roomTypeId() == null) return null; args.put("roomTypeId", scope.roomTypeId()); }
            case A05 -> {
                var checkIn = criteria.confirmed("checkIn"); var checkOut = criteria.confirmed("checkOut"); var rooms = criteria.occupancy("rooms");
                if (scope.roomTypeId() == null || checkIn == null || checkOut == null || rooms == null) return null;
                args.put("roomTypeId", scope.roomTypeId()).put("checkIn", checkIn.asText()).put("checkOut", checkOut.asText()).put("quantity", rooms);
            }
            case A06 -> { var city = criteria.confirmed("cityName"); if (city == null) return null; args.set("query", city); }
            case A07, A08, A10 -> { }
            case A09 -> { if (scope.hotelId() == null) return null; args.putArray("hotelIds").add(scope.hotelId()); }
        }
        return args;
    }
}
