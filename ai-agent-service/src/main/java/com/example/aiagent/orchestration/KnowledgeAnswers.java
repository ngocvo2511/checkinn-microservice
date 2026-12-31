package com.example.aiagent.orchestration;

import com.example.aiagent.knowledge.KnowledgeSource;
import com.example.aiagent.knowledge.Passage;
import com.example.aiagent.knowledge.PassageAnswer;
import com.example.aiagent.model.ProviderException;
import com.example.aiagent.nlu.PiiRedactor;
import com.fasterxml.jackson.annotation.JsonInclude;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

/**
 * Replaces the words of a finished answer with content of the help center or of the hotel just read. Only the words: status, facts,
 * criteria and selection of the turn stay as they are, and whatever goes wrong here leaves the finished answer in place.
 */
final class KnowledgeAnswers {
    /** What the sentence of the guest is to be answered from. */
    enum Topic {
        /** Refused by the safety filter: shown a help article as it is written, never sent to a model. */
        REFUSED,
        /** The model read a question about a hotel or room that code verified and that this turn read. */
        STAY,
        /** The same question later: the hotel is still known, but its reading is too old for the card, so the turn asks to select again. */
        STAY_LATER,
        // The rest applied nothing. The answer of the turn stands unless the content answers the sentence.
        /** Asked back for a budget, a date, a number or a clearer sentence. */
        ASKED_BACK,
        /** The model read an action, a booking the guest already has, or something else that is no search. */
        ACTION,
        /** The model read a question about the cancellation policy; its card stays. */
        CANCELLATION,
        /** The extraction call failed or gave no usable JSON. */
        MODEL_FAILED,
        /** A question about a room while only a hotel is selected: its own passages, and no room is guessed. */
        ROOM_OPEN,
        /**
         * A question read as one about free rooms while no usable room is selected, so the turn asks to select one. Some are about the
         * hotel ("mấy giờ được nhận phòng"): only an answer from content may stand in, since any other line would speak about free rooms.
         */
        FREE_ROOMS,
        /** Only wishes, or a type the catalog lacks, while a hotel is selected. */
        WISH,
        /** Only wishes that are about to replace the list of the selected hotel: looked up before the search, which runs unless this answers. */
        WISH_FIRST
    }

    /**
     * {@code hotelId}: the hotel the guest selected, or null; {@code roomTypeId}: only a room selected with it; {@code hotelName}: as
     * code read it, or null; {@code facility}: the one facility a wish is about, or null.
     */
    record Lookup(Topic topic, String hotelId, String roomTypeId, String hotelName, String facility) {
        Lookup(Topic topic, String hotelId, String roomTypeId) { this(topic, hotelId, roomTypeId, null, null); }
        static Lookup of(Topic topic) { return new Lookup(topic, null, null); }
        Lookup named(String name) { return new Lookup(topic, hotelId, roomTypeId, name, facility); }
    }

    /** {@code excerpt}: absent when the answer already is that text. {@code articleId}: only for a help article. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Source(String title, String type, String excerpt, String articleId) {
        @Override public String toString() { return "Source[type=" + type + "]"; }
    }

    /** {@code fromContent}: the words come from passages, so they are never history for the model. */
    record Reply(String message, List<Source> sources, boolean fromContent) {
        @Override public String toString() { return "Reply[sources=" + sources.size() + "]"; }
    }

    interface ModelCall { ChatResponse answer(ChatRequest request, Duration timeout); }

    static final String BUTTONS_REMINDER = "Để an toàn, mình không đặt, hủy hay thanh toán qua tin nhắn. Bạn dùng nút bên dưới để tiếp tục.";
    static final String NO_GUIDANCE = "Mình chưa có hướng dẫn cho câu này.";
    static final String NOT_PUBLISHED = "Mình chưa thấy thông tin khách sạn công bố về điều này.";
    /** From this score a help article may be shown as it is written. */
    static final double HELP_MATCH = 0.55;
    /** From this score the model is asked whether a help article answers the sentence, when there is nothing else to read. */
    static final double ASK_MATCH = 0.40;
    private static final int MAX_HOTEL_PASSAGES = 4;
    /** Next to passages of the hotel. Three, because a rule for tours may rank above the one for rooms. */
    private static final int MAX_HELP_PASSAGES = 3;

    private static final Logger LOG = LoggerFactory.getLogger(KnowledgeAnswers.class);
    private static final Duration PASSAGE_TIMEOUT = Duration.ofMillis(2500);
    private static final Duration MIN_MODEL_TIME = Duration.ofSeconds(3);
    /** Kept free for storing the answer that is already there. */
    private static final Duration RESERVE = Duration.ofMillis(1500);
    /** The same, when a search with one READ of up to ten seconds may still follow. */
    private static final Duration SEARCH_RESERVE = Duration.ofMillis(11_500);
    private static final int MAX_QUESTION = 300;
    private static final int MAX_EXCERPT = 700;

    private final KnowledgeSource source;
    private final MeterRegistry meters;

    KnowledgeAnswers(KnowledgeSource source, MeterRegistry meters) { this.source = source; this.meters = meters; }

    /**
     * Null: the finished answer stays. For {@link Topic#WISH_FIRST} there is none yet: a reply that is not from content then means that
     * the hotel does not publish what was asked.
     */
    Reply reply(Lookup lookup, String sentence, GroundingGate.Answer finished, TurnBudget budget, ModelCall model) {
        Topic topic = lookup.topic();
        if ((topic == Topic.STAY || topic == Topic.CANCELLATION) && !finished.category().equals("GROUNDED")) return null;
        String question = question(sentence);
        if (question.codePointCount(0, question.length()) < 2) return null;
        if (topic != Topic.REFUSED && !budget.modelLeft()) return done(budget, topic, "MODEL_BUDGET", List.of(), null);
        Duration reserve = topic == Topic.WISH_FIRST ? SEARCH_RESERVE : RESERVE;
        Duration left = left(budget, reserve);
        if (left.compareTo(topic == Topic.REFUSED ? Duration.ofMillis(500) : MIN_MODEL_TIME) < 0) return done(budget, topic, "TURN_TIMEOUT", List.of(), null);
        Found found = find(lookup, question, left.compareTo(PASSAGE_TIMEOUT) < 0 ? left : PASSAGE_TIMEOUT);
        budget.check();
        if (found == null) return done(budget, topic, "PASSAGES_UNAVAILABLE", List.of(), null);
        var passages = found.passages();
        Passage article = passages.stream().filter(p -> p.type() == Passage.Type.HELP && p.score() >= HELP_MATCH).findFirst().orElse(null);
        if (topic == Topic.REFUSED) return article != null ? done(budget, topic, "SHOWN", passages, verbatim(article, "\n\n" + BUTTONS_REMINDER))
                : done(budget, topic, "NO_MATCH", passages, new Reply(NO_GUIDANCE, List.of(), false));
        if (topic == Topic.WISH_FIRST && !found.ofHotel()) return done(budget, topic, "NO_MATCH", passages, null);
        if (!found.ofHotel() && (passages.isEmpty() || passages.getFirst().score() < ASK_MATCH)) return done(budget, topic, "NO_MATCH", passages, null);
        PassageAnswer answer;
        String failure;
        try {
            left = left(budget, reserve);
            if (left.compareTo(MIN_MODEL_TIME) < 0) throw new TurnBudget.Stop("TURN_TIMEOUT");
            budget.reserveModel();
            var response = model.answer(PassageAnswer.request(sentence, passages), left);
            if (response == null || response.aiMessage() == null || response.aiMessage().hasToolExecutionRequests())
                throw new ProviderException(ProviderException.Category.MALFORMED_RESPONSE);
            answer = PassageAnswer.parse(response.aiMessage().text(), passages); failure = null;
        } catch (PassageAnswer.Refused refused) { answer = null; failure = "REFUSED_" + refused.getMessage(); }
        catch (ProviderException failed) { answer = null; failure = "MODEL_" + failed.category().name(); }
        catch (TurnBudget.Stop stop) {
            if (stop.category().equals("CANCELLED")) throw stop;
            answer = null; failure = stop.category();
        }
        Reply unpublished = found.ofHotel() && topic != Topic.FREE_ROOMS ? new Reply(notPublished(topic, finished), List.of(), false) : null;
        if (failure != null && failure.equals("REFUSED_" + PassageAnswer.UNSUPPORTED_DENIAL)) return done(budget, topic, failure, passages, unpublished);
        if (answer == null) return done(budget, topic, failure, passages, article == null || topic == Topic.WISH_FIRST || topic == Topic.FREE_ROOMS ? null : verbatim(article, ""));
        return done(budget, topic, answer.status().name(), passages, switch (answer.status()) {
            case ANSWERED -> new Reply(answer.text(), answer.sentences().stream().flatMap(s -> s.sources().stream()).distinct()
                    .map(n -> cited(passages.get(n - 1), lookup.hotelName())).toList(), true);
            case NOT_FOUND -> unpublished;
            case NOT_A_QUESTION -> null;
        });
    }

    /** What the turn asked back stays next to it, since the model may have misread a search; the lines about a card or a selection do not. */
    private static String notPublished(Topic topic, GroundingGate.Answer finished) {
        return switch (topic) {
            case STAY, STAY_LATER, ROOM_OPEN, WISH_FIRST -> NOT_PUBLISHED;
            default -> NOT_PUBLISHED + " " + finished.message();
        };
    }

    /** {@code ofHotel}: at least one passage is content of the hotel. */
    private record Found(List<Passage> passages, boolean ofHotel) {}

    /** The passages of the hotel first, then the best help article and up to two more that match; one side stands in when the other fails. Null: nothing could be read. */
    private Found find(Lookup lookup, String question, Duration timeout) {
        if (lookup.hotelId() == null) {
            var help = read(() -> source.help(question, timeout));
            return help == null ? null : new Found(help, false);
        }
        if (lookup.topic() == Topic.ROOM_OPEN) {
            var hotel = read(() -> source.hotel(lookup.hotelId(), null, question, timeout));
            return hotel == null ? null : new Found(hotel, !hotel.isEmpty());
        }
        var helpRead = new FutureTask<>(() -> read(() -> source.help(question, timeout)));
        Thread.ofVirtual().name("agent-help-passages").start(helpRead);
        var hotel = read(() -> source.hotel(lookup.hotelId(), lookup.roomTypeId(), question, timeout));
        List<Passage> help;
        try { help = helpRead.get(timeout.toMillis(), TimeUnit.MILLISECONDS); }
        catch (InterruptedException stop) { helpRead.cancel(true); Thread.currentThread().interrupt(); throw new TurnBudget.Stop("CANCELLED"); }
        catch (ExecutionException | TimeoutException failed) { helpRead.cancel(true); help = null; }
        if (hotel == null && help == null) return null;
        if (hotel == null || hotel.isEmpty()) return new Found(help == null ? List.of() : help, false);
        var both = new ArrayList<>(hotel.subList(0, Math.min(hotel.size(), MAX_HOTEL_PASSAGES)));
        if (help != null) for (int i = 0; i < Math.min(help.size(), MAX_HELP_PASSAGES); i++)
            if (i == 0 || help.get(i).score() >= ASK_MATCH) both.add(help.get(i));
        return new Found(List.copyOf(both), true);
    }

    private static List<Passage> read(Supplier<List<Passage>> passages) {
        try { return passages.get(); } catch (KnowledgeSource.Unavailable | IllegalArgumentException unavailable) { return null; }
    }

    private static Duration left(TurnBudget budget, Duration reserve) { return Duration.ofNanos(budget.remainingNanos()).minus(reserve); }

    /** The passage search takes at most 300 characters. */
    private static String question(String sentence) {
        String masked = PiiRedactor.redact(sentence).strip();
        return masked.codePointCount(0, masked.length()) <= MAX_QUESTION ? masked : masked.substring(0, masked.offsetByCodePoints(0, MAX_QUESTION)).strip();
    }

    private static Reply verbatim(Passage passage, String closing) {
        return new Reply(passage.name() + "\n" + passage.content() + closing,
                List.of(new Source(passage.name(), passage.type().name(), null, passage.articleId())), true);
    }

    /** A passage of the hotel is titled with its name, so the guest sees which hotel the answer is about. */
    private static Source cited(Passage passage, String hotelName) {
        String text = passage.content().strip();
        if (text.length() > MAX_EXCERPT) {
            int cut = text.lastIndexOf(' ', MAX_EXCERPT);
            text = text.substring(0, cut > 0 ? cut : MAX_EXCERPT) + "…";
        }
        String title = hotelName == null || passage.type() == Passage.Type.HELP ? passage.name() : hotelName + ": " + passage.name();
        return new Source(title, passage.type().name(), text, passage.articleId());
    }

    /** Codes and numbers only. */
    private Reply done(TurnBudget budget, Topic topic, String outcome, List<Passage> passages, Reply reply) {
        meters.counter("agent.knowledge", "topic", topic.name(), "outcome", outcome).increment();
        LOG.info("agent_knowledge requestId={} topic={} outcome={} passages={} best={}", budget.requestId(), topic, outcome, passages.size(),
                passages.isEmpty() ? "-" : passages.getFirst().score());
        return reply;
    }
}
