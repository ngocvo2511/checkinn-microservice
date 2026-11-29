package com.example.aiagent.orchestration;
import com.example.aiagent.tools.*;
import com.fasterxml.jackson.databind.node.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static com.example.aiagent.orchestration.OrchestrationTest.*;
class DeepSyntheticControlsTest {
    @Test void contextCancellationDuringReadCannotCommitCriteriaOrEvidenceAndCanRecover() throws Exception {
        var f=new OrchestrationTest(); f.start();
        try {
            f.delay=700; var cancel=new AtomicBoolean();
            var agent=f.agent(List.of(r -> tools(proposal("search_hotels",searchArgs().replace("Synthetic","Đà Lạt")))));
            AgentOrchestrator.Result result;
            try(var workers=Executors.newSingleThreadExecutor()) {
                var future=workers.submit(() -> agent.turnVietnameseWithContext("cancel-read",0,"Tìm khách sạn ở Đà Lạt từ 01/12/2026 đến 03/12/2026, 2 người lớn, 0 trẻ em, 1 phòng.",cancel));
                long deadline=System.nanoTime()+Duration.ofSeconds(2).toNanos();
                while(f.http.get()==0 && System.nanoTime()<deadline) Thread.sleep(5);
                assertThat(f.http).hasValue(1); cancel.set(true); result=future.get(2,TimeUnit.SECONDS);
            }
            assertThat(result.answer().category()).isEqualTo("CANCELLED"); assertThat(f.store.findById("cancel-read")).isEmpty(); assertThat(f.model).hasValue(1);
            f.delay=0;
            var retry=f.agent(List.of()).turnVietnameseWithContext("cancel-read",0,"Huế",new AtomicBoolean());
            assertThat(retry.answer().category()).isEqualTo("NEED_DATES"); assertThat(f.store.findById("cancel-read").orElseThrow().revision()).isEqualTo(1);
            var out=JSON.createObjectNode().put("stage","in-flight loopback request; result ignored and commit prevented").put("httpAttempts",result.budget().httpAttempts()).put("cancelledCategory",result.answer().category()).put("cancelledStateAbsent",true).put("recoveryRevision",1);
            Files.writeString(Path.of("target/context-inflight-cancellation.json"),out.toPrettyString());
        } finally { f.close(); }
    }
    @Test void strictReferenceBoundaryAndMissingPriceNeverBecomeZero() throws Exception {
        var f=new OrchestrationTest(); f.start();
        try {
            var page=(ObjectNode)f.fixtures.path("PAGE").path("body").deepCopy();
            var content=(ArrayNode)page.path("content"); content.add(content.get(0).deepCopy());
            String third="77777777-7777-4777-8777-777777777777";
            ((ObjectNode)content.get(2).path("hotel")).put("id",third); ((ObjectNode)content.get(2).path("reviews")).put("hotelId",third);
            long[] prices={1500000,2000000,2300000};
            for(int i=0;i<3;i++) { var offer=(ObjectNode)content.get(i).path("offer"); offer.put("unitPrice",prices[i]).put("totalPerNight",prices[i]); for(String k:List.of("checkIn","checkOut","checkedAt","availableRooms"))offer.putNull(k); }
            page.put("totalElements",3); f.body=p -> page.toString();
            var agent=f.agent(List.of(r -> tools(proposal("search_hotels",context(r).path("confirmedCriteria").toString())),OrchestrationTest::grounded));
            var result=agent.turnVietnameseWithContext("boundary",0,"Tìm khách sạn ở Nha Trang giá tham khảo dưới 2 triệu.",new AtomicBoolean());
            assertThat(result.answer().category()).isEqualTo("GROUNDED");
            var items=result.answer().facts().getFirst().values().path("items"); assertThat(items).hasSize(1); assertThat(items.get(0).path("hotelId").asText()).isEqualTo(H);
            assertThat(result.answer().facts().getFirst().values().path("filterScope").asText()).isEqualTo("RETURNED_PAGE_ONLY");
            ((ObjectNode)content.get(0).path("offer")).putNull("unitPrice");
            var invalid=f.agent(List.of(r -> tools(proposal("search_hotels",context(r).path("confirmedCriteria").toString())),OrchestrationTest::grounded))
                    .turnVietnameseWithContext("missing-price",0,"Tìm khách sạn ở Nha Trang giá tham khảo dưới 2 triệu.",new AtomicBoolean());
            assertThat(invalid.answer().category()).isEqualTo("READ_UNAVAILABLE"); assertThat(invalid.answer().facts()).isEmpty();
            var out=JSON.createObjectNode().put("belowCount",items.size()).put("equalBoundaryExcluded",true).put("aboveBoundaryExcluded",true).put("missingPriceOutcome",invalid.answer().category()).put("contract","A01 offer.unitPrice is required; null invalidates response, never zero");
            Files.writeString(Path.of("target/reference-boundary-controls.json"),out.toPrettyString());
        } finally { f.close(); }
    }
    @Test void mismatchedRoomParentIsRejectedByActualProjection() throws Exception {
        var f=new OrchestrationTest(); f.start();
        try {
            var room=(ObjectNode)f.fixtures.path("ROOM").path("body").deepCopy(); room.put("hotelId",ApprovedDecisionsTest.H2); f.body=p -> JSON.createArrayNode().add(room).toString();
            var result=f.agent(List.of(r -> tools(proposal("list_public_rooms","{\"hotelId\":\""+H+"\"}")),OrchestrationTest::grounded))
                    .turn(f.request("wrong-parent",0,PolicyExecutor.Intent.ROOMS,Map.of()));
            assertThat(result.answer().facts()).isEmpty(); assertThat(result.answer().category()).isEqualTo("READ_UNAVAILABLE");
            assertThat(f.store.findById("wrong-parent").orElseThrow().evidence()).isEmpty(); assertThat(result.budget().httpAttempts()).isEqualTo(1);
            Files.writeString(Path.of("target/room-parent-control.json"),JSON.createObjectNode().put("category",result.answer().category()).put("roomSpecificReads",0).put("invalidBinding",false).toPrettyString());
        } finally { f.close(); }
    }
}
