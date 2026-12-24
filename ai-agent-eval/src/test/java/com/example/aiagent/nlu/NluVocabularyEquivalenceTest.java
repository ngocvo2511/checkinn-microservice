package com.example.aiagent.nlu;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.function.Function;
import java.util.regex.*;
import org.junit.jupiter.api.*;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Batch 3d: the matchers built from the vocabulary file against the regexes of 69a0535f (written out here as the reference), on
 * every string of every dataset and on generated sentences (fixed seed). Match positions and matched text are compared too.
 */
class NluVocabularyEquivalenceTest {
    private static final Pattern OLD_PEOPLE = Pattern.compile("(?<![a-z])(?:vo chong|cap doi|ban be|dong nghiep|mot minh|minh toi)(?![a-z])");
    private static final Pattern OLD_ALONE = Pattern.compile("(?<![a-z])(?:mot minh|minh toi)(?![a-z])");
    private static final Pattern OLD_UNSUPPORTED = Pattern.compile("gan bien|ho boi|bai do xe|tien ich|sap xep|re nhat|gan nhat|gia thap nhat");
    private static final List<String> OLD_DESTINATIONS = List.of("da lat", "nha trang", "da nang", "ha noi", "ho chi minh", "phu quoc", "hue", "vung tau");
    private static List<String> sentences;
    private static int datasetStrings;

    @BeforeAll static void collect() throws Exception {
        var found = new LinkedHashSet<String>();
        var roots = new ArrayList<>(List.of(Path.of("src/main/resources/gemini"), Path.of("src/test/resources/gemini"),
                Path.of("src/test/resources/phase7"), Path.of("src/test/resources/phase10")));
        for (int v = 1; v <= 6; v++) roots.add(Path.of("../Docs/ai-agent/hybrid-nlu-live-v" + v + "/datasets"));
        roots.add(Path.of("../ai-agent-service/src/test/resources"));
        for (var root : roots) try (var files = Files.walk(root)) {
            for (var file : files.filter(f -> f.toString().endsWith(".json")).sorted().toList()) strings(new ObjectMapper().readTree(file.toFile()), found);
        }
        datasetStrings = found.size();
        generate(found);
        sentences = List.copyOf(found);
    }
    private static void strings(JsonNode node, Set<String> found) {
        if (node.isTextual()) found.add(node.asText());
        node.forEach(child -> strings(child, found));
    }
    private static void generate(Set<String> found) {
        var random = new Random(20261223);
        var phrases = new ArrayList<>(List.of("Đà Lạt", "Nha Trang", "Đà Nẵng", "Hà Nội", "Hồ Chí Minh", "Phú Quốc", "Huế", "Vũng Tàu",
                "vợ chồng", "cặp đôi", "bạn bè", "đồng nghiệp", "một mình", "mình tôi", "một mình tôi", "mot minh toi", "minh toi mot minh",
                "gần biển", "hồ bơi", "bãi đỗ xe", "tiện ích", "sắp xếp", "rẻ nhất", "gần nhất", "giá thấp nhất"));
        phrases.addAll(OLD_DESTINATIONS);
        phrases.addAll(List.of("vo chong", "cap doi", "ban be", "dong nghiep", "mot minh", "minh toi", "gan bien", "ho boi", "bai do xe", "re nhat"));
        var plain = List.of("tìm", "khách sạn", "ở", "2", "phòng", "nha", "minh", "toi", "mot", "chong", "gan", "trang", "da", "ho");
        var glue = List.of(" ", " ", " ", " ", "", "", ",", ". ", "-", "/", "?", "!", "2", "9 ", "a", "x", "Đ", "\"", "(", ")", "  ", "\t", "\n", "\r\n", "\u00a0", "\u0085", "\u2028");
        for (int i = 0; i < 40_000; i++) {
            var text = new StringBuilder(random.nextInt(3) == 0 ? glue.get(random.nextInt(glue.size())) : "");
            for (int n = 1 + random.nextInt(5); n > 0; n--) {
                var source = random.nextInt(3) == 0 ? plain : phrases;
                text.append(source.get(random.nextInt(source.size())));
                if (n > 1 || random.nextInt(3) == 0) text.append(glue.get(random.nextInt(glue.size())));
            }
            found.add(text.toString());
        }
    }
    /** Every sentence as typed and as the parser / validator read it (normalized). */
    private static int compare(Function<String, Object> before, Function<String, Object> after, Object none) {
        int hits = 0;
        for (String raw : sentences) for (String text : List.of(raw, VietnameseParser.normalize(raw))) {
            var expected = before.apply(text);
            assertThat(after.apply(text)).as(text).isEqualTo(expected);
            if (!expected.equals(none)) hits++;
        }
        assertThat(hits).isGreaterThan(1000);
        return hits;
    }
    private static List<String> found(Pattern pattern, String text) {
        return pattern.matcher(text).results().map(m -> m.start() + "-" + m.end() + ":" + m.group()).toList();
    }
    private static Pattern validator(String field) { return (Pattern) ReflectionTestUtils.getField(ExtractionValidator.class, field); }

    @Test void guestWordsMatchAtTheSamePositions() {
        var people = validator("PEOPLE"); var alone = validator("ALONE");
        int a = compare(t -> found(OLD_PEOPLE, t), t -> found(people, t), List.of());
        int b = compare(t -> found(OLD_ALONE, t), t -> found(alone, t), List.of());
        System.out.printf("3d equivalence: %d strings (%d from datasets); PEOPLE %d, ALONE %d texts with a match%n", sentences.size(), datasetStrings, a, b);
    }
    @Test void destinationsMatchAtTheSamePositions() {
        @SuppressWarnings("unchecked") var now = (Map<String, Pattern>) ReflectionTestUtils.getField(DestinationLabels.reviewedDefaults(), "patterns");
        assertThat(now.keySet()).containsExactlyInAnyOrderElementsOf(OLD_DESTINATIONS);
        var old = new HashMap<String, Pattern>();
        for (String alias : OLD_DESTINATIONS) old.put(alias, Pattern.compile("(?<![a-z])" + Pattern.quote(alias) + "(?![a-z])"));
        int hits = compare(t -> all(old, t), t -> all(now, t), Map.of());
        compare(t -> all(old, t).keySet(), t -> DestinationLabels.reviewedDefaults().matches(t).keySet(), Set.of());
        compare(t -> { for (String alias : OLD_DESTINATIONS) t = old.get(alias).matcher(t).replaceAll(" "); return t; },
                t -> DestinationLabels.reviewedDefaults().remove(t), "");
        System.out.printf("3d equivalence: destinations %d texts with a match%n", hits);
    }
    private static Map<String, List<String>> all(Map<String, Pattern> patterns, String text) {
        var result = new HashMap<String, List<String>>();
        patterns.forEach((alias, pattern) -> { var at = found(pattern, text); if (!at.isEmpty()) result.put(alias, at); });
        return result;
    }
    @Test void unsupportedCriteriaMatchAsSubstrings() {
        int hits = compare(t -> OLD_UNSUPPORTED.matcher(t).find(), t -> NluVocabulary.REVIEWED.mentionsUnsupported(t), false);
        assertThat(NluVocabulary.REVIEWED.mentionsUnsupported("xho boix")).isTrue();
        System.out.printf("3d equivalence: unsupported criteria %d texts with a match%n", hits);
    }
    /**
     * The copy in {@code OfflineVietnameseExtraction.corroborate} was {@code matches(".*(?:…).*")}, which differs from the shared check on
     * U+2028 (accepted input). No result can change: a sentence the parser asks about must be CLARIFY or COMPARISON, and both
     * return before that branch. Every other action is refused.
     */
    @Test void extractionCopyIsNeverReached() {
        String separated = "Tìm khách sạn hồ bơi\u2028ở Huế";
        VietnameseSecurityPreflight.validate(separated);
        String normalized = VietnameseParser.normalize(separated);
        assertThat(normalized.matches(".*(?:" + OLD_UNSUPPORTED.pattern() + ").*")).isFalse();
        assertThat(NluVocabulary.REVIEWED.mentionsUnsupported(normalized)).isTrue();
        var asked = new ArrayList<>(List.of(separated, "So sánh hai khách sạn đầu tiên gần biển"));
        for (String word : NluVocabulary.REVIEWED.unsupportedCriteria()) asked.add("Tìm khách sạn ở Huế " + word);
        int returned = 0;
        for (String sentence : asked) {
            var literal = VietnameseParser.reviewedDefaults().extract(sentence, Clock.fixed(Instant.parse("2026-12-23T00:00:00Z"), ZoneOffset.UTC));
            assertThat(literal.clarification()).as(sentence).isNotNull();
            for (var action : OfflineVietnameseExtraction.Action.values()) for (var intent : ExtractionProposal.Intent.values())
                for (String reference : List.of("", sentence)) {
                    var proposed = new OfflineVietnameseExtraction.Proposal(action, new ExtractionProposal(intent, Map.of(), null), reference, List.of(), List.of());
                    ExtractionProposal result;
                    try { result = OfflineVietnameseExtraction.corroborate(proposed, literal, sentence); } catch (IllegalArgumentException refused) { continue; }
                    returned++;
                    assertThat(result.clarification()).doesNotStartWith("Không thể áp dụng bộ lọc này").doesNotStartWith("Khoảng giá hoặc đơn vị giá");
                }
        }
        assertThat(returned).isGreaterThanOrEqualTo(asked.size());
    }
}
