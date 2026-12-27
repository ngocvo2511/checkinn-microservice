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
import java.util.List;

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
        /** Nothing was understood and nothing was applied. */
        NOT_UNDERSTOOD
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
    /** Below this score the best help passage is about something else. */
    static final double HELP_MATCH = 0.55;

    private static final Logger LOG = LoggerFactory.getLogger(KnowledgeAnswers.class);
    private static final Duration PASSAGE_TIMEOUT = Duration.ofMillis(2500);
    private static final Duration MIN_MODEL_TIME = Duration.ofSeconds(3);
    /** Kept free for storing the answer that is already there. */
    private static final Duration RESERVE = Duration.ofMillis(1500);
    private static final int MAX_QUESTION = 300;
    private static final int MAX_EXCERPT = 700;

    private final KnowledgeSource source;
    private final MeterRegistry meters;

    KnowledgeAnswers(KnowledgeSource source, MeterRegistry meters) { this.source = source; this.meters = meters; }

    /** Null: the finished answer stays. */
    Reply reply(Topic topic, String sentence, GroundingGate.Answer finished, PolicyExecutor.Scope scope, TurnBudget budget, ModelCall model) {
        if (topic == Topic.STAY && !finished.category().equals("GROUNDED")) return null;
        String question = question(sentence);
        if (question.codePointCount(0, question.length()) < 2) return null;
        List<Passage> passages;
        try {
            Duration left = left(budget);
            if (left.compareTo(topic == Topic.REFUSED ? Duration.ofMillis(500) : MIN_MODEL_TIME) < 0) return done(budget, topic, "TURN_TIMEOUT", List.of(), null);
            Duration timeout = left.compareTo(PASSAGE_TIMEOUT) < 0 ? left : PASSAGE_TIMEOUT;
            passages = topic == Topic.STAY ? source.hotel(scope.hotelId(), scope.roomTypeId(), question, timeout) : source.help(question, timeout);
        } catch (KnowledgeSource.Unavailable | IllegalArgumentException unavailable) { return done(budget, topic, "PASSAGES_UNAVAILABLE", List.of(), null); }
        budget.check();
        boolean match = !passages.isEmpty() && (topic == Topic.STAY || passages.getFirst().score() >= HELP_MATCH);
        if (topic == Topic.REFUSED) return match ? done(budget, topic, "SHOWN", passages, verbatim(passages.getFirst(), "\n\n" + BUTTONS_REMINDER))
                : done(budget, topic, "NO_MATCH", passages, new Reply(NO_GUIDANCE, List.of(), false));
        if (!match) return done(budget, topic, "NO_MATCH", passages, null);
        PassageAnswer answer;
        String failure;
        try {
            Duration left = left(budget);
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
        if (answer == null) return done(budget, topic, failure, passages, topic == Topic.STAY ? null : verbatim(passages.getFirst(), ""));
        return done(budget, topic, answer.status().name(), passages, switch (answer.status()) {
            case ANSWERED -> new Reply(answer.text(), answer.sentences().stream().flatMap(s -> s.sources().stream()).distinct()
                    .map(n -> cited(passages.get(n - 1))).toList(), true);
            case NOT_FOUND -> topic == Topic.STAY ? new Reply(NOT_PUBLISHED + " " + finished.message(), List.of(), false) : null;
            case NOT_A_QUESTION -> null;
        });
    }

    private static Duration left(TurnBudget budget) { return Duration.ofNanos(budget.remainingNanos()).minus(RESERVE); }

    /** The passage search takes at most 300 characters. */
    private static String question(String sentence) {
        String masked = PiiRedactor.redact(sentence).strip();
        return masked.codePointCount(0, masked.length()) <= MAX_QUESTION ? masked : masked.substring(0, masked.offsetByCodePoints(0, MAX_QUESTION)).strip();
    }

    private static Reply verbatim(Passage passage, String closing) {
        return new Reply(passage.name() + "\n" + passage.content() + closing,
                List.of(new Source(passage.name(), passage.type().name(), null, passage.articleId())), true);
    }

    private static Source cited(Passage passage) {
        String text = passage.content().strip();
        if (text.length() > MAX_EXCERPT) {
            int cut = text.lastIndexOf(' ', MAX_EXCERPT);
            text = text.substring(0, cut > 0 ? cut : MAX_EXCERPT) + "…";
        }
        return new Source(passage.name(), passage.type().name(), text, passage.articleId());
    }

    /** Codes and numbers only. */
    private Reply done(TurnBudget budget, Topic topic, String outcome, List<Passage> passages, Reply reply) {
        meters.counter("agent.knowledge", "topic", topic.name(), "outcome", outcome).increment();
        LOG.info("agent_knowledge requestId={} topic={} outcome={} passages={} best={}", budget.requestId(), topic, outcome, passages.size(),
                passages.isEmpty() ? "-" : passages.getFirst().score());
        return reply;
    }
}
