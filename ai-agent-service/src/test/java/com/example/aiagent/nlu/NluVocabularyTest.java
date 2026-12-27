package com.example.aiagent.nlu;

import static org.assertj.core.api.Assertions.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;

/** Batch 3d and the validator merge: the lists moved from code (69a0535f, 68ca5f56) to the vocabulary file word for word; a bad file stops the service start. */
class NluVocabularyTest {
    @Test void listsEqualTheOnesThatWereInTheCode() {
        var v = NluVocabulary.REVIEWED;
        assertThat(v.destinations()).containsExactly("Đà Lạt", "Nha Trang", "Đà Nẵng", "Hà Nội", "Hồ Chí Minh", "Phú Quốc", "Huế", "Vũng Tàu");
        assertThat(v.fillers()).containsExactly("tim", "khach", "san", "phong", "o", "tai", "tu", "den", "cho", "minh", "toi", "xem", "kham",
                "pha", "co", "nao", "khong", "voi", "va", "can", "muon", "nhe", "a", "di", "dung");
        assertThat(v.unsupportedCriteria()).containsExactly("gan bien", "ho boi", "bai do xe", "tien ich", "sap xep", "re nhat", "gan nhat", "gia thap nhat");
        assertThat(v.guestGroups()).containsExactly("vo chong", "cap doi", "ban be", "dong nghiep", "mot minh", "minh toi");
        assertThat(v.soloGuests()).containsExactly("mot minh", "minh toi");
        assertThat(v.positionWords()).containsExactly("gan", "view", "nhin ra");
        assertThat(v.reportedWords()).containsExactly("be boi", "yen tinh");
        assertThat(v.reportedFragments()).containsExactly("ho boi", "bai do xe", "tien ich", "sap xep", "re nhat", "gia thap nhat", "khong phai");
        assertThat(v.distanceWords()).containsExactly("cach", "sat", "ngay", "canh", "ke", "doi dien", "di bo", "buoc", "phut", "trung tam", "ven", "ben", "quanh", "tren", "duoi", "mat tien", "huong");
        assertThat(v.contactWords()).containsExactly("sdt", "so", "dien", "thoai", "email", "mail", "e", "lien", "he", "goi", "minh", "toi", "tui", "em", "la", "cua", "qua", "theo", "nhe", "nha", "ban");
        assertThat(v.accommodationNouns()).containsExactly("khach san", "ks", "resort", "homestay", "villa", "nha nghi", "nha khach", "hotel", "motel", "hostel", "khu nghi duong", "can ho");
        assertThat(v.ceilingBefore()).containsExactly("cao nhất", "xuống còn");
        assertThat(v.ceilingAfter()).containsExactly("đổ lại");
        assertThat(v.ceilingBlockers()).containsExactly("danh gia", "xep hang", "hang", "diem", "chat luong", "tang", "lau");
        assertThat(v.floorWords()).containsExactly("từ", "tối thiểu", "ít nhất", "trên", "trở lên");
        assertThat(v.guestCompanions()).containsExactly("ba mẹ", "ba má");
        assertThat(v.refusalWords()).containsExactly("không", "khong", "ko", "đừng", "chẳng", "bỏ", "khỏi", "tránh");
        assertThat(v.refusalLinks()).containsExactly("cần", "can", "muốn", "muon", "thích", "thich", "phải", "phai", "có", "co", "ở", "o");
        assertThat(v.refusedPositions()).containsExactly("gần", "gan");
        assertThat(v.hotelAttributes()).containsExactly("thú cưng", "chó mèo");
        assertThat(VietnameseParser.FILLERS).containsExactlyInAnyOrderElementsOf(v.fillers());
        for (var words : List.of(v.fillers(), v.unsupportedCriteria(), v.guestGroups(), v.soloGuests(), v.positionWords(), v.reportedWords(),
                v.reportedFragments(), v.distanceWords(), v.contactWords(), v.accommodationNouns()))
            assertThat(words).allSatisfy(word -> assertThat(VietnameseParser.normalize(word)).isEqualTo(word));
        assertThatThrownBy(() -> v.fillers().add("x")).isInstanceOf(UnsupportedOperationException.class);
    }
    @Test void reviewedDefaultsAreSharedAndCompiledOnce() {
        assertThat(DestinationLabels.reviewedDefaults()).isSameAs(DestinationLabels.reviewedDefaults());
        for (String label : NluVocabulary.REVIEWED.destinations()) assertThat(DestinationLabels.reviewedDefaults().canonicalLabel(label)).isEqualTo(label);
    }

    /** Every list is checked the same way: without it, or with it empty, the file does not load. */
    @ParameterizedTest @ValueSource(strings = {"destinations", "fillers", "unsupportedCriteria", "guestGroups", "soloGuests", "positionWords", "reportedWords",
            "reportedFragments", "distanceWords", "contactWords", "accommodationNouns", "ceilingBefore", "ceilingAfter", "ceilingBlockers", "floorWords", "guestCompanions", "refusalWords", "refusalLinks", "refusedPositions", "hotelAttributes"}) void everyListIsRequired(String name) {
        String missing = VALID.replaceFirst(",\"" + name + "\":\\[[^]]*]", ""), empty = VALID.replaceFirst("(\"" + name + "\":)\\[[^]]*]", "$1[]");
        for (String text : List.of(missing, empty)) {
            assertThat(text).isNotEqualTo(VALID);
            assertThatThrownBy(() -> NluVocabulary.load(json(text))).isInstanceOf(IllegalStateException.class).rootCause().hasMessage("Empty vocabulary list " + name);
        }
    }
    static final String VALID = "{\"version\":1,\"destinations\":[\"Huế\"],\"fillers\":[\"tim\"],\"unsupportedCriteria\":[\"ho boi\"],"
            + "\"guestGroups\":[\"vo chong\"],\"soloGuests\":[\"mot minh\"]"
            + ",\"positionWords\":[\"gan\"],\"reportedWords\":[\"be boi\"],\"reportedFragments\":[\"sap xep\"],\"distanceWords\":[\"cach\"],\"contactWords\":[\"sdt\"],\"accommodationNouns\":[\"villa\"]"
            + ",\"ceilingBefore\":[\"cao nhất\"],\"ceilingAfter\":[\"đổ lại\"],\"ceilingBlockers\":[\"diem\"],\"floorWords\":[\"từ\"],\"guestCompanions\":[\"ba mẹ\"]"
            + ",\"refusalWords\":[\"không\"],\"refusalLinks\":[\"cần\"],\"refusedPositions\":[\"gần\"],\"hotelAttributes\":[\"thú cưng\"]}";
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
