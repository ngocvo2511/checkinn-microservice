package com.example.aiagent.model;

import com.example.aiagent.nlu.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import static com.example.aiagent.model.GeminiExtractionProtocol.*;

/** Explicit local-only experiment. No Spring wiring, ingress, domain clients or state updates. */
public final class GeminiHybridEvaluation {
    static final Path EVIDENCE = Path.of("Docs/ai-agent/hybrid-nlu-v1");
    static final Path LOCAL = Path.of("ai-agent-service/.local/hybrid-nlu-v1");
    static JsonNode challenge() throws Exception {
        var root = GeminiLlmProviderAdapter.JSON.readTree(Files.readString(EVIDENCE.resolve("challenge40-v1.json")));
        var freeze = GeminiLlmProviderAdapter.JSON.readTree(Files.readString(EVIDENCE.resolve("challenge-freeze-v1.json")));
        if (!hash(Files.readAllBytes(EVIDENCE.resolve("challenge40-v1.json"))).equals(freeze.path("sha256").asText())
                || root.path("samples").size() != 40) throw denied();
        return root;
    }
    static List<GeminiLocalFallbackEvaluation.Planned> supported() throws Exception {
        return GeminiEvidenceEvaluation.plan().stream().filter(p -> Set.of("FROZEN40", "FRESH").contains(p.phase())).toList();
    }
    static List<GeminiLocalFallbackEvaluation.Planned> livePlan() throws Exception {
        var all = new ArrayList<GeminiLocalFallbackEvaluation.Planned>();
        var supported = supported();
        var first = supported.getFirst().sample();
        all.add(planned("TECH-HYBRID-01", "TECHNICAL", first.input().utterance(), first.expected(), null));
        var comparison = new ArrayList<JsonNode>();
        for (var row : challenge().path("samples")) {
            String raw = row.path("utterance").asText();
            if (VietnameseHybridRouting.route(raw, GeminiQualityEvaluation.EVALUATION_CLOCK).needsModel()) {
                all.add(planned(row.path("id").asText(), "CHALLENGE", raw, row.path("expectedExtraction"), null));
                if (comparison.size() < 8) comparison.add(row);
            }
        }
        all.addAll(supported);
        // Paired sample-major order; no fallback in comparison. Selection precedes every live response.
        for (var row : comparison) for (var model : GeminiLocalModelProfile.values())
            all.add(planned("CMP-" + model.name() + "-" + row.path("id").asText(), "COMPARISON",
                    row.path("utterance").asText(), row.path("expectedExtraction"), model));
        return List.copyOf(all);
    }
    private static GeminiLocalFallbackEvaluation.Planned planned(String id, String phase, String raw, JsonNode expected, GeminiLocalModelProfile model) {
        VietnameseSecurityPreflight.validate(raw);
        if (VietnameseSecurityPreflight.refused(raw)) throw denied();
        OfflineVietnameseExtraction.parse(expected.toString(), GeminiQualityEvaluation.EVALUATION_CLOCK);
        String protocol = VietnameseEvidenceCompiler.VERSION;
        String body = syntheticBody(GeminiLocalExtractionContract.request(raw, protocol));
        var input = new GeminiEvaluationDataset.Input(id, raw, hash("NO_CONTEXT_SENT"), "HYBRID_SYNTHETIC", "DEVELOPMENT", true, body,
                new Binding(hash(raw), hash(VietnameseEvidenceCompiler.instruction()), hash(VietnameseEvidenceCompiler.schema()), hash(body)));
        return new GeminiLocalFallbackEvaluation.Planned(new GeminiLocalEvaluation.Sample(id, phase, input, expected, true), phase, protocol, model);
    }
    static ObjectNode candidate() throws Exception {
        var root = GeminiEvidenceEvaluation.candidate();
        root.put("hybridVersion", VietnameseHybridRouting.VERSION).put("composition", "NOT_IMPLEMENTED_COMPLETENESS_PROOF_UNAVAILABLE")
                .put("challengeHash", hash(Files.readAllBytes(EVIDENCE.resolve("challenge40-v1.json"))))
                .put("authorizedAttemptCeiling",160).put("effectiveExistingLimiterCeiling",120);
        var sources = (ObjectNode) root.path("sources");
        for (String name : List.of("VietnameseHybridRouting.java", "GeminiHybridEvaluation.java")) {
            var p = Path.of("ai-agent-service/src/main/java/com/example/aiagent/model").resolve(name);
            sources.put(p.toString().replace('\\','/'),hash(Files.readAllBytes(p)));
        }
        return root;
    }
    static void freeze() throws Exception {
        challenge(); var path=EVIDENCE.resolve("frozen-candidate-v1.json");
        if (Files.exists(path)) {
            if (!GeminiLlmProviderAdapter.JSON.readTree(Files.readString(path)).equals(candidate())) throw denied();
        } else Files.writeString(path,candidate().toPrettyString(),StandardOpenOption.CREATE_NEW);
    }
    static void offline() throws Exception {
        freeze(); var json=GeminiLlmProviderAdapter.JSON;
        var root=json.createObjectNode().put("actualHttpAttempts",0).put("credentialReads",0).put("version",VietnameseHybridRouting.VERSION);
        var rows=root.putArray("supported60");
        for (var p:supported()) observation(rows.addObject(),p.sample().id(),p.sample().input().utterance(),p.sample().expected());
        var challenges=root.putArray("challenge40");
        for (var s:challenge().path("samples")) {
            var row=challenges.addObject(); observation(row,s.path("id").asText(),s.path("utterance").asText(),s.path("expectedExtraction"));
            row.set("oracle",s); row.put("routeMatchesAuthoredExpectation",row.path("route").asText().equals(s.path("expectedRoute").asText()));
        }
        var plan=root.putArray("livePlan");
        for(var p:livePlan()) {
            var row=plan.addObject().put("sampleId",p.sample().id()).put("phase",p.phase()).put("utterance",p.sample().input().utterance())
                    .put("model",p.fixedModel()==null?"PRIMARY_CAPACITY_FALLBACK":p.fixedModel().id).put("status","NOT_RUN");
            row.set("expectedExtraction",p.sample().expected());
            var wires=row.putObject("wires"); for(var m:GeminiLocalModelProfile.values())
                wires.put(m.id,hash(syntheticBody(GeminiLocalExtractionContract.request(p.sample().input().utterance(),p.protocol(),m),m)));
        }
        Files.writeString(EVIDENCE.resolve("offline-observations-v1.json"),root.toPrettyString(),StandardOpenOption.CREATE_NEW);
    }
    private static void observation(ObjectNode row,String id,String raw,JsonNode expected) {
        var clock=GeminiQualityEvaluation.EVALUATION_CLOCK;
        // Warmed, bounded local measurements include routing + canonical validation, not tools/network.
        for(int i=0;i<3;i++) VietnameseHybridRouting.route(raw,clock);
        long start=System.nanoTime(); var decision=VietnameseHybridRouting.route(raw,clock);
        row.put("routingNanos",System.nanoTime()-start).put("sampleId",id).put("utterance",raw).put("route",decision.route().name())
                .put("routingReason",decision.reason()).put("modelCalls",0).put("needsModel",decision.needsModel());
        row.set("expectedExtraction",expected); row.set("hybridDeterministic",decision.canonical());
        row.put("hybridDeterministicExact",decision.canonical()!=null && GeminiEvaluationDataset.semantic(decision.canonical()).equals(GeminiEvaluationDataset.semantic(expected)));
        try {
            var canonical=VietnameseEvidenceCompiler.deterministic(raw,clock); row.set("parserOnly",canonical);
            row.put("parserExact",GeminiEvaluationDataset.semantic(canonical).equals(GeminiEvaluationDataset.semantic(expected)));
        } catch(RuntimeException invalid) { row.put("parserExact",false).put("parserStatus","REJECTED"); }
    }
    public static void main(String[] args) throws Exception {
        if(args.length==1 && args[0].equals("--offline")) { offline(); return; }
        if(args.length!=1 || !args[0].equals("--live")) throw denied();
        freeze();
        if(!Files.isRegularFile(EVIDENCE.resolve("offline-verification-v1.json"))) throw denied();
        Files.createDirectories(LOCAL);
        // One process/one durable ledger for every phase; predecessor sealed campaigns are untouched.
        var result=GeminiLocalFallbackEvaluation.run(LOCAL,true,true,"ALL",Clock.systemUTC(),()->System.getenv("GEMINI_API_KEY"),
                (request,control,timeout)->GeminiLocalFallbackEvaluation.exchange(new GeminiHttpTransport().localDiagnostics(),request,control,timeout),
                System::nanoTime,nanos->Thread.sleep(Duration.ofNanos(nanos)),new GeminiLocalModelFallback(),"campaign",false,VietnameseEvidenceCompiler.VERSION,false,true,true);
        System.out.println("HYBRID_EVALUATION "+result.path("stopReason").asText()+" attempts="+result.path("actualHttpAttempts").asInt());
    }
    private GeminiHybridEvaluation() { }
}
