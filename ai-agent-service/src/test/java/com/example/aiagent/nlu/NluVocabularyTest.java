package com.example.aiagent.nlu;

import static org.assertj.core.api.Assertions.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;

/** Batch 3d: the lists moved from code (69a0535f) to the vocabulary file word for word; a bad file stops the service start. */
class NluVocabularyTest {
    @Test void listsEqualTheOnesThatWereInTheCode() {
        var v = NluVocabulary.REVIEWED;
        assertThat(v.destinations()).containsExactly("Đà Lạt", "Nha Trang", "Đà Nẵng", "Hà Nội", "Hồ Chí Minh", "Phú Quốc", "Huế", "Vũng Tàu");
        assertThat(v.fillers()).containsExactly("tim", "khach", "san", "phong", "o", "tai", "tu", "den", "cho", "minh", "toi", "xem", "kham",
                "pha", "co", "nao", "khong", "voi", "va", "can", "muon", "nhe", "a", "di", "dung");
        assertThat(v.unsupportedCriteria()).containsExactly("gan bien", "ho boi", "bai do xe", "tien ich", "sap xep", "re nhat", "gan nhat", "gia thap nhat");
        assertThat(v.guestGroups()).containsExactly("vo chong", "cap doi", "ban be", "dong nghiep", "mot minh", "minh toi");
        assertThat(v.soloGuests()).containsExactly("mot minh", "minh toi");
        assertThat(VietnameseParser.FILLERS).containsExactlyInAnyOrderElementsOf(v.fillers());
        for (var words : List.of(v.fillers(), v.unsupportedCriteria(), v.guestGroups(), v.soloGuests()))
            assertThat(words).allSatisfy(word -> assertThat(VietnameseParser.normalize(word)).isEqualTo(word));
        assertThatThrownBy(() -> v.fillers().add("x")).isInstanceOf(UnsupportedOperationException.class);
    }
    @Test void reviewedDefaultsAreSharedAndCompiledOnce() {
        assertThat(DestinationLabels.reviewedDefaults()).isSameAs(DestinationLabels.reviewedDefaults());
        for (String label : NluVocabulary.REVIEWED.destinations()) assertThat(DestinationLabels.reviewedDefaults().canonicalLabel(label)).isEqualTo(label);
    }

    static final String VALID = "{\"version\":1,\"destinations\":[\"Huế\"],\"fillers\":[\"tim\"],\"unsupportedCriteria\":[\"ho boi\"],"
            + "\"guestGroups\":[\"vo chong\"],\"soloGuests\":[\"mot minh\"]}";
    static InputStream json(String text) { return new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)); }
    @Test void validFileLoads() { assertThat(NluVocabulary.load(json(VALID)).unsupportedCriteria()).containsExactly("ho boi"); }
    @Test void missingFileFails() {
        assertThatThrownBy(() -> NluVocabulary.load(null)).isInstanceOf(IllegalStateException.class).hasMessageContaining("Missing");
    }
    static Stream<Arguments> brokenFiles() {
        return Stream.of(
                Arguments.of("empty file", ""),
                Arguments.of("not JSON", VALID.substring(0, 60)),
                Arguments.of("trailing content", VALID + "{}"),
                Arguments.of("unknown key", VALID.replace("{\"version\"", "{\"other\":[\"x\"],\"version\"")),
                Arguments.of("repeated key", VALID.replace("{\"version\":1", "{\"version\":1,\"fillers\":[\"a\"]")),
                Arguments.of("missing version", VALID.replace("\"version\":1,", "")),
                Arguments.of("other version", VALID.replace("\"version\":1", "\"version\":2")),
                Arguments.of("missing list", VALID.replace("\"unsupportedCriteria\":[\"ho boi\"],", "")),
                Arguments.of("null list", VALID.replace("[\"ho boi\"]", "null")),
                Arguments.of("empty list", VALID.replace("[\"ho boi\"]", "[]")),
                Arguments.of("not a list", VALID.replace("[\"ho boi\"]", "\"ho boi\"")),
                Arguments.of("null word", VALID.replace("[\"ho boi\"]", "[null]")),
                Arguments.of("blank word", VALID.replace("\"ho boi\"", "\" \"")),
                Arguments.of("blank destination", VALID.replace("\"Huế\"", "\"\"")),
                Arguments.of("repeated word", VALID.replace("\"ho boi\"", "\"ho boi\",\"ho boi\"")),
                Arguments.of("repeated destination", VALID.replace("\"Huế\"", "\"Huế\",\"Huế\"")),
                Arguments.of("accented word", VALID.replace("ho boi", "hồ bơi")),
                Arguments.of("upper case word", VALID.replace("ho boi", "Ho boi")),
                Arguments.of("double space", VALID.replace("ho boi", "ho  boi")),
                Arguments.of("outer space", VALID.replace("ho boi", "ho boi ")),
                Arguments.of("regex syntax", VALID.replace("ho boi", "ho.*boi")));
    }
    @ParameterizedTest(name = "{0}") @MethodSource("brokenFiles") void brokenFileFails(String name, String text) {
        assertThatThrownBy(() -> NluVocabulary.load(json(text))).isInstanceOf(IllegalStateException.class).hasMessageContaining("Invalid NLU vocabulary");
    }
    /** The orchestrator is a singleton bean, so an initialization failure of its class is a failure of the service start. */
    @ParameterizedTest @ValueSource(strings = {"", "{\"version\":1}"}) void orchestratorCannotInitializeWithABadFile(String text) {
        var loader = new ClassLoader(getClass().getClassLoader()) {
            @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if (!name.startsWith("com.example.aiagent.")) return super.loadClass(name, resolve);
                synchronized (getClassLoadingLock(name)) {
                    var loaded = findLoadedClass(name);
                    if (loaded != null) return loaded;
                    try (var in = getParent().getResourceAsStream(name.replace('.', '/') + ".class")) {
                        byte[] bytes = in.readAllBytes();
                        return defineClass(name, bytes, 0, bytes.length);
                    } catch (IOException failure) { throw new ClassNotFoundException(name, failure); }
                }
            }
            @Override public InputStream getResourceAsStream(String name) {
                if (!("/" + name).equals(NluVocabulary.RESOURCE)) return super.getResourceAsStream(name);
                return text.isEmpty() ? null : json(text);
            }
        };
        assertThatThrownBy(() -> Class.forName("com.example.aiagent.orchestration.AgentOrchestrator", true, loader))
                .isInstanceOf(ExceptionInInitializerError.class).rootCause().hasMessageContaining(text.isEmpty() ? "Missing NLU vocabulary" : "Empty vocabulary list");
    }
}
