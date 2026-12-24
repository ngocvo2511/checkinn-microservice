package com.example.aiagent.model;

import com.example.aiagent.nlu.OfflineVietnameseExtraction;
import java.nio.file.*;
import static com.example.aiagent.model.GeminiExtractionProtocol.hash;

/** Post-freeze offline analysis only: replay retained actual responses; no provider or credential access. */
public final class GeminiHybridReplay {
    public static void main(String[] args) throws Exception {
        if (args.length != 2) throw new IllegalArgumentException("Source campaign and new output required");
        var source=Path.of(args[0]); var json=GeminiLlmProviderAdapter.JSON;
        var campaign=json.readTree(Files.readString(source));
        if (campaign.path("stopReason").asText().equals("RUNNING")) throw new IllegalArgumentException("Campaign still active");
        var result=json.createObjectNode().put("actualHttpAttempts",0).put("credentialReads",0)
                .put("sourceSha256",hash(Files.readAllBytes(source))).put("scope","Same actual response; frozen original C and unchanged hybrid verifier");
        var rows=result.putArray("observations");
        for(var sample:campaign.path("observations")) for(var attempt:sample.path("attempts")) {
            if(!attempt.hasNonNull("actualExtractionText")) continue;
            var row=rows.addObject().put("sampleId",sample.path("sampleId").asText()).put("attemptId",attempt.path("attemptId").asText())
                    .put("responseTextSha256",hash(attempt.path("actualExtractionText").asText()));
            var clock=GeminiQualityEvaluation.EVALUATION_CLOCK;
            String raw=sample.path("utterance").asText(), text=attempt.path("actualExtractionText").asText();
            for(String path:new String[]{"originalC","hybrid"}) {
                var outcome=row.putObject(path).put("compiled",false);
                try {
                    var compiled=path.equals("originalC") ? VietnameseEvidenceCompiler.compile(VietnameseEvidenceCompiler.parse(text),raw,clock)
                            : VietnameseHybridRouting.assist(VietnameseHybridRouting.route(raw,clock),raw,text,clock);
                    outcome.put("compiled",true).set("canonical",compiled);
                    var proposed=OfflineVietnameseExtraction.parse(compiled.toString(),clock);
                    GeminiExtractionSmoke.corroborateQuality(proposed,raw,clock);
                    outcome.put("corroborated",true);
                } catch(IllegalArgumentException | java.time.DateTimeException rejected) { outcome.put("rejected",true); }
            }
        }
        Files.writeString(Path.of(args[1]),result.toPrettyString(),StandardOpenOption.CREATE_NEW);
    }
    private GeminiHybridReplay() { }
}
