package com.example.aiagent.model;

import com.fasterxml.jackson.databind.*;
import java.nio.file.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static org.assertj.core.api.Assertions.*;

class VietnameseContextRoutingRegressionTest {
    @ParameterizedTest @CsvSource(delimiter='|',value={
        "Tìm khách sạn ở Đà Lạt nhận phòng 01/12/2026|CLARIFY",
        "Tìm khách sạn ở Đà Lạt nhận phòng 02/12/2026|CLARIFY",
        "Cho mình hỏi giá phòng mình vừa chọn|CLARIFY",
        "Hai khách sạn vừa rồi, cái nào phù hợp hơn?|COMPARISON"
    }) void knownDefectsHaveDeterministicRecognitionWithoutAuthority(String text,String action) {
        var d=VietnameseHybridRouting.route(text,GeminiQualityEvaluation.EVALUATION_CLOCK);
        assertThat(d.needsModel()).isFalse();
        assertThat(d.route()).isEqualTo(VietnameseHybridRouting.Route.DETERMINISTIC_CLARIFICATION);
        assertThat(d.canonical().path("action").asText()).isEqualTo(action);
    }
    @Test void recordPostFixChallengeWithoutChangingFrozenObservations() throws Exception {
        var json = new ObjectMapper(); var report=json.createObjectNode(); var supported=report.putArray("supported60");
        for(var p:GeminiHybridEvaluation.supported()) {
            var d=VietnameseHybridRouting.route(p.sample().input().utterance(),GeminiQualityEvaluation.EVALUATION_CLOCK);
            boolean exact=d.canonical()!=null && GeminiEvaluationDataset.semantic(d.canonical()).equals(GeminiEvaluationDataset.semantic(p.sample().expected()));
            boolean retired=p.sample().expected().path("action").asText().equals("SELECTED");
            // Phase 10 batch 3c: the ten retired phrasings are no longer read (expectation changed: exact → not exact); eight of
            // them name a lodging word and are a language gap for this older router.
            // Batch 3e: the three "giới hạn giá / số sao" removals are no longer read; this older router asks without a model.
            boolean phrasing=VietnameseHybridRoutingTest.RETIRED_3C.contains(p.sample().id());
            boolean removal=VietnameseHybridRoutingTest.RETIRED_3E.contains(p.sample().id());
            assertThat(exact).as(p.sample().id()).isEqualTo(!retired && !phrasing && !removal);
            assertThat(d.needsModel()).as(p.sample().id()).isEqualTo(java.util.Set.of("VNE1-013", "VNE1-030", "VNE1-033", "FRESH2-17").contains(p.sample().id())
                    || phrasing && !java.util.Set.of("VNE1-028", "FRESH2-15").contains(p.sample().id()));
            supported.addObject().put("id",p.sample().id()).put("exact",exact).put("modelCalls",0);
        }
        var challenge=json.readTree(Path.of("../Docs/ai-agent/hybrid-nlu-v1/challenge40-v1.json").toFile());
        var results=report.putArray("challenge40");
        for(var sample:challenge.path("samples")) {
            var d=VietnameseHybridRouting.route(sample.path("utterance").asText(),GeminiQualityEvaluation.EVALUATION_CLOCK);
            var row=results.addObject().put("id",sample.path("id").asText()).put("route",d.route().name()).put("reason",d.reason()).put("needsModel",d.needsModel());
            row.set("canonical",d.canonical());
            row.put("exact",d.canonical()!=null && GeminiEvaluationDataset.semantic(d.canonical()).equals(GeminiEvaluationDataset.semantic(sample.path("expectedExtraction"))));
        }
        report.put("scope","Post-fix replay on known challenge, not fresh generalization; assistance not executed");
        Files.writeString(Path.of("target/context-routing-regression.json"),json.writerWithDefaultPrettyPrinter().writeValueAsString(report));
        assertThat(results).hasSize(40);
    }
}
