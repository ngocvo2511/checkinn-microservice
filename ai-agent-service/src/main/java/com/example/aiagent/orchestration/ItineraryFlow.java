package com.example.aiagent.orchestration;

import com.example.aiagent.itinerary.ItineraryPlanner;
import com.example.aiagent.itinerary.ItineraryView;
import com.example.aiagent.itinerary.ItineraryView.HoursSource;
import com.example.aiagent.itinerary.ItineraryView.Kind;
import com.example.aiagent.itinerary.ItineraryView.StopView;
import com.example.aiagent.itinerary.ItineraryView.WarningCode;
import com.example.aiagent.itinerary.Pace;
import com.example.aiagent.itinerary.PlanRequest;
import com.example.aiagent.itinerary.PlanningPlaces;
import com.example.aiagent.itinerary.PlanningPlaces.Point;
import com.example.aiagent.itinerary.PlanningRejected;
import com.example.aiagent.itinerary.Theme;
import com.example.aiagent.itinerary.TripCatalog;
import com.example.aiagent.model.ProviderException;
import com.example.aiagent.nlu.ItineraryExtraction;
import com.example.aiagent.nlu.ItineraryReader;
import com.example.aiagent.nlu.ItineraryReading;
import com.example.aiagent.nlu.ItineraryRouting;
import com.example.aiagent.nlu.KnownPlaces;
import com.example.aiagent.nlu.RelativeDateResolver;
import com.example.aiagent.nlu.VietnameseParser;
import com.example.aiagent.nlu.VietnameseSecurityPreflight;
import com.example.aiagent.orchestration.ItineraryState.Choice;
import com.example.aiagent.orchestration.ItineraryState.Draft;
import com.example.aiagent.orchestration.ItineraryState.Pending;
import com.example.aiagent.orchestration.ItineraryState.Wish;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import io.micrometer.core.instrument.MeterRegistry;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * The itinerary turns of a conversation: reads the request, asks for what is missing, calls the planner in process and words the
 * answer from the planner's result. It never writes a trip and never touches the hotel criteria of the conversation.
 */
final class ItineraryFlow implements AutoCloseable {

    static final String DONE = "ITINERARY";
    static final String QUESTION = "NEED_ITINERARY_DETAILS";
    static final String UNAVAILABLE = "ITINERARY_UNAVAILABLE";
    static final String OPEN_BUTTON = "Mở để chỉnh và lưu";

    private static final Duration PLANNER_BUDGET = Duration.ofSeconds(15);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/uuuu");
    private static final int LATEST_START_TODAY = 18 * 60;
    private static final Map<Pace, String> PACES = Map.of(Pace.RELAXED, "thong thả", Pace.BALANCED, "vừa phải", Pace.PACKED, "dày đặc");

    record Outcome(String category, String message, ItineraryState state) {
    }

    /** Ends the turn with a question or an explanation. */
    private static final class Reply extends RuntimeException {
        private final transient Outcome outcome;

        Reply(Outcome outcome) {
            super(null, null, false, false);
            this.outcome = outcome;
        }
    }

    private record Turn(ConversationState previous, ItineraryReading reading, TurnBudget budget, LocalDate today, List<String> notes) {
        ItineraryState state() {
            return previous.itinerary() == null ? new ItineraryState(0, null, null) : previous.itinerary();
        }

        Draft draft() {
            return state().draft();
        }

        ItineraryState state(Draft draft, Pending pending) {
            return new ItineraryState(previous.revision() + 1, draft, pending);
        }

        Outcome ask(String question, boolean adjusts, Wish wish, List<Choice> choices) {
            return new Outcome(QUESTION, question, state(draft(), new Pending(adjusts, wish, choices)));
        }

        /** An answer that leaves the draft as it is and expects nothing in particular next. */
        Outcome tell(String category, String message) {
            return new Outcome(category, message, state(draft(), null));
        }
    }

    private record Start(String destination, Point point, String label) {
    }

    private final ItineraryPlanner planner;
    private final PlanningPlaces places;
    private final TripCatalog catalog;
    private final Clock clock;
    private final boolean hybrid;
    private final MeterRegistry meters;
    private final ExecutorService calls = Executors.newVirtualThreadPerTaskExecutor();

    ItineraryFlow(ItineraryPlanner planner, PlanningPlaces places, TripCatalog catalog, Clock clock, boolean hybrid, MeterRegistry meters) {
        this.planner = planner;
        this.places = places;
        this.catalog = catalog;
        this.clock = clock;
        this.hybrid = hybrid;
        this.meters = meters;
    }

    /** Fixed rules only. A refused or unclear message stays with the hotel flow, which has its own answers for it. */
    boolean handles(String message, ConversationState previous) {
        try {
            VietnameseSecurityPreflight.validate(message);
        } catch (IllegalArgumentException invalid) {
            return false;
        }
        var known = known(message, previous);
        if (VietnameseSecurityPreflight.refused(known.text())) return false;
        if (ItineraryRouting.requested(known.text())) return true;
        ItineraryState state = previous.itinerary();
        if (state == null || ItineraryRouting.aboutHotels(known.text())) return false;
        ItineraryReading reading = known.restore(ItineraryReader.read(known.text(), today()));
        Pending pending = pending(previous);
        if (pending != null) {
            if (choice(pending, message) != null) return true;
            if (reading.complete() && !reading.isEmpty()) return true;
            if (pending.choices().isEmpty() && pending.wish().destination() == null && message.strip().matches("(?:(?:ở|tại|đi) )?\\p{L}+(?: \\p{L}+){0,3}[.!]?")) return true;
        }
        if (state.draft() == null) return false;
        // "Thêm 2 ngày" or "đi biển" can also mean the hotel stay; after a hotel turn only places, pace and meals clearly belong to the draft.
        boolean belongs = state.revision() == previous.revision() ? reading.adjusts()
                : !reading.include().isEmpty() || !reading.exclude().isEmpty() || reading.pace() != null || reading.meals() != null;
        return ItineraryRouting.save(message) || reading.complete() && reading.destinations().isEmpty() && belongs;
    }

    Outcome handle(String message, ConversationState previous, TurnBudget budget, Function<ChatRequest, ChatResponse> model) {
        LocalDate today = today();
        var known = known(message, previous);
        ItineraryReading reading = known.restore(ItineraryReader.read(known.text(), today));
        boolean requested = ItineraryRouting.requested(known.text());
        if (hybrid && requested && !reading.complete() && !VietnameseSecurityPreflight.refused(message)) reading = extracted(reading, message, today, model);
        var turn = new Turn(previous, reading, budget, today, new ArrayList<>());
        try {
            Outcome outcome = answer(turn, message, requested);
            count(outcome.category());
            return outcome;
        } catch (Reply reply) {
            count(reply.outcome.category());
            return reply.outcome;
        } catch (PlanningRejected rejected) {
            count(rejected.code().name());
            return rejected(turn, rejected);
        }
    }

    /** The places of the open draft: their names come from the catalog, so they are recognised before any rule reads the message. */
    private static KnownPlaces known(String message, ConversationState previous) {
        Draft draft = previous.itinerary() == null ? null : previous.itinerary().draft();
        if (draft == null) return KnownPlaces.in(message, List.of());
        var names = new ArrayList<String>();
        draft.plan().days().forEach(day -> day.stops().forEach(stop -> names.add(stop.name())));
        draft.plan().unscheduled().forEach(place -> names.add(place.name()));
        return KnownPlaces.in(message, names);
    }

    private ItineraryReading extracted(ItineraryReading rules, String message, LocalDate today, Function<ChatRequest, ChatResponse> model) {
        try {
            ChatResponse response = model.apply(ItineraryExtraction.request(message, today));
            if (response == null || response.aiMessage() == null || response.aiMessage().hasToolExecutionRequests()) throw new IllegalArgumentException();
            var reading = ItineraryExtraction.complete(rules, response.aiMessage().text(), message, today);
            meters.counter("agent.nlu.itinerary", "outcome", "MODEL_USED").increment();
            return reading;
        } catch (ProviderException | IllegalArgumentException failed) {
            meters.counter("agent.nlu.itinerary", "outcome", failed instanceof ProviderException ? "MODEL_FAILED" : "MODEL_MALFORMED").increment();
            return rules;
        }
    }

    private Outcome answer(Turn turn, String message, boolean requested) {
        Draft draft = turn.draft();
        ItineraryReading reading = turn.reading();
        if (ItineraryRouting.save(message)) {
            return draft == null ? turn.ask("Mình chưa có lịch trình nào để lưu. Bạn muốn đi đâu, từ ngày nào và trong mấy ngày?", false, Wish.empty(), List.of())
                    : turn.tell(DONE, "Mình không tự lưu chuyến đi. Bạn bấm \"" + OPEN_BUTTON + "\" để mở lịch trình này, chỉnh nếu cần rồi lưu.");
        }
        Pending pending = pending(turn.previous());
        if (pending != null) {
            Choice choice = choice(pending, message);
            if (choice != null) {
                Wish wish = chosen(pending.wish(), choice);
                return pending.adjusts() && draft != null ? adjust(turn, draft, wish, true) : create(turn, wish);
            }
            if (!pending.adjusts()) return create(turn, merge(pending.wish(), withBareDestination(turn, pending, message)));
        }
        if (draft != null && sameTrip(draft, reading)) {
            if (reading.adjusts() || reading.start() != null || reading.unreadDate()) return adjust(turn, draft, merge(Wish.empty(), reading), false);
            if (requested) return turn.tell(DONE, summary(draft, turn.today()) + " Bạn có thể nói \"đổi thành 4 ngày\", \"đi thong thả hơn\", \"bỏ\" hoặc \"thêm\" một địa điểm.");
        }
        return create(turn, merge(Wish.empty(), reading));
    }

    private static boolean sameTrip(Draft draft, ItineraryReading reading) {
        return reading.destinations().isEmpty() || reading.destinations().size() == 1 && draft.destination() != null
                && ItineraryReader.plainCity(ItineraryReader.canonicalCity(reading.destinations().getFirst())).equals(ItineraryReader.plainCity(draft.destination()));
    }

    // ------------------------------------------------------------------ a new itinerary
    private Outcome create(Turn turn, Wish wish) {
        if (turn.reading().destinations().size() > 1) {
            return turn.ask("Mỗi lịch trình chỉ quanh một điểm đến. Bạn muốn bắt đầu với " + String.join(" hay ", turn.reading().destinations()) + "?", false,
                    withDestination(wish, null), List.of());
        }
        Start start = start(turn, wish);
        wish = withDestination(wish, start.destination());
        wish = dates(turn, wish);
        var chosen = new LinkedHashSet<>(wish.chosen());
        List<StopName> nearby = wish.include().isEmpty() && wish.exclude().isEmpty() ? List.of() : nearby(turn, start.point(), wish.interests());
        include(turn, wish, false, start.point(), nearby, chosen);
        var excluded = new LinkedHashSet<UUID>();
        for (String name : wish.exclude()) {
            var found = matches(name, nearby);
            found.forEach(place -> excluded.add(place.id()));
            if (found.isEmpty()) turn.notes().add("Mình không tìm thấy \"" + name + "\" quanh đây nên không cần loại.");
        }
        excluded.removeAll(chosen);
        var defaults = PlanRequest.of(new PlanRequest.Base(start.point().latitude(), start.point().longitude(), start.label()), wish.start(), wish.end());
        var request = new PlanRequest(defaults.base(), wish.start(), wish.end(), defaults.dayStart(), defaults.dayEnd(), firstStart(turn, wish.start()), null,
                wish.pace() == null ? Pace.BALANCED : wish.pace(), wish.interests(), chosen, excluded, Set.of(), wish.meals() == null || wish.meals(), defaults.radiusKm());
        return planned(turn, start.destination(), request);
    }

    /** The hotel selected in this conversation when it lies at the wanted destination, otherwise the centre of the destination. */
    private Start start(Turn turn, Wish wish) {
        var criteria = turn.previous().criteria();
        String wanted = wish.destination();
        TripCatalog.Hotel hotel = null;
        if (turn.previous().selection() != null) {
            String hotelId = turn.previous().selection().hotelId();
            try {
                hotel = await(turn, () -> catalog.hotel(hotelId));
            } catch (PlanningRejected unreadable) {
                turn.notes().add("Mình chưa đọc được khách sạn đã chọn nên chưa dùng làm điểm xuất phát.");
            }
        }
        if (hotel != null && wanted != null && !near(hotel, wanted)) hotel = null;
        if (hotel != null && hotel.point() == null) {
            turn.notes().add("Khách sạn " + hotel.name() + " chưa có toạ độ nên mình lấy trung tâm điểm đến làm điểm xuất phát.");
            if (wanted == null) wanted = hotel.city();
            hotel = null;
        }
        if (hotel != null) {
            turn.notes().addFirst("Mỗi ngày bắt đầu và kết thúc tại " + hotel.name() + ", khách sạn bạn đã chọn.");
            return new Start(wanted == null && hotel.city() != null ? ItineraryReader.canonicalCity(hotel.city()) : wanted, hotel.point(), label(hotel.name()));
        }
        if (wanted == null && criteria.confirmed("cityName") != null) {
            wanted = ItineraryReader.canonicalCity(criteria.confirmed("cityName").asText());
            turn.notes().addFirst("Mình dùng điểm đến " + wanted + " của lần tìm khách sạn.");
        }
        if (wanted == null) throw new Reply(turn.ask("Bạn muốn đi đâu?" + (wish.start() == null ? " Bạn cho mình biết cả ngày bắt đầu và số ngày nhé." : ""), false, wish, List.of()));
        return centre(turn, wish, wanted);
    }

    private Start centre(Turn turn, Wish wish, String wanted) {
        String name = ItineraryReader.canonicalCity(wanted);
        String plain = ItineraryReader.plainCity(name);
        List<TripCatalog.Destination> found = await(turn, () -> catalog.destinations(name));
        List<TripCatalog.Destination> exact = found.stream().filter(d -> ItineraryReader.plainCity(d.name()).equals(plain)).toList();
        var placed = exact.stream().filter(d -> d.center() != null).min(Comparator.comparing(d -> !d.city()));
        if (placed.isPresent()) return new Start(placed.get().name(), placed.get().center(), placed.get().name());
        Wish open = withDestination(wish, null);
        if (!exact.isEmpty()) {
            throw new Reply(turn.ask("Mình chưa có toạ độ của " + exact.getFirst().name() + " nên chưa lập được lịch trình ở đó. Bạn chọn một thành phố khác, hoặc mở trang Lập lịch trình và chọn một điểm xuất phát.", false, open, List.of()));
        }
        if (found.isEmpty()) throw new Reply(turn.ask("Mình không tìm thấy điểm đến \"" + wanted + "\". Bạn ghi lại tên tỉnh hoặc thành phố nhé.", false, open, List.of()));
        throw new Reply(turn.ask("Có nhiều nơi khớp với \"" + wanted + "\": " + String.join(", ", found.stream().map(TripCatalog.Destination::name).distinct().limit(5).toList())
                + ". Bạn muốn đến nơi nào?", false, open, List.of()));
    }

    private static boolean near(TripCatalog.Hotel hotel, String wanted) {
        return hotel.city() != null && VietnameseParser.normalize(hotel.city()).contains(ItineraryReader.plainCity(ItineraryReader.canonicalCity(wanted)));
    }

    private Wish dates(Turn turn, Wish wish) {
        LocalDate start = wish.start();
        LocalDate end = wish.end();
        Integer days = wish.days();
        if (turn.reading().unreadDate()) throw new Reply(turn.ask("Mình chưa rõ ngày đi. Bạn ghi ngày cụ thể nhé, ví dụ \"từ 10/1/2027\".", false, withDates(wish, null, null, days), List.of()));
        var criteria = turn.previous().criteria();
        if (start == null && criteria.hasDates()) {
            start = LocalDate.parse(criteria.confirmed("checkIn").asText());
            if (days == null) end = LocalDate.parse(criteria.confirmed("checkOut").asText());
            turn.notes().add("Mình dùng ngày lưu trú bạn đã chọn khi tìm khách sạn.");
        }
        if (start == null) {
            throw new Reply(turn.ask("Bạn bắt đầu đi từ ngày nào" + (days == null ? " và đi mấy ngày" : "") + "?", false, wish, List.of()));
        }
        if (days != null) end = start.plusDays(days - 1L);
        if (end == null) throw new Reply(turn.ask("Bạn đi mấy ngày?", false, withDates(wish, start, null, null), List.of()));
        checkDates(turn, start, end, wish, false);
        return withDates(wish, start, end, (int) ChronoUnit.DAYS.between(start, end) + 1);
    }

    private static void checkDates(Turn turn, LocalDate start, LocalDate end, Wish wish, boolean adjusts) {
        long days = ChronoUnit.DAYS.between(start, end) + 1;
        String problem = null;
        Wish open = withDates(wish, null, null, null);
        if (start.isBefore(turn.today())) {
            problem = "Ngày " + DAY.format(start) + " đã qua. Bạn muốn bắt đầu từ ngày nào?";
            open = withDates(wish, null, null, days >= 1 && days <= PlanRequest.MAX_DAYS ? (int) days : null);
        } else if (days < 1) {
            problem = "Ngày kết thúc phải từ ngày bắt đầu trở đi. Bạn đi từ ngày nào đến ngày nào?";
        } else if (days > PlanRequest.MAX_DAYS) {
            problem = "Mình lập được lịch trình tối đa " + PlanRequest.MAX_DAYS + " ngày. Bạn muốn mình xếp mấy ngày, từ " + DAY.format(start) + "?";
            open = withDates(wish, start, null, null);
        }
        if (problem != null) throw new Reply(adjusts ? turn.tell(QUESTION, problem) : turn.ask(problem, false, open, List.of()));
    }

    /** A trip that starts today begins after the current time. */
    private Integer firstStart(Turn turn, LocalDate start) {
        if (!start.equals(turn.today())) return null;
        LocalTime now = LocalTime.now(clock.withZone(RelativeDateResolver.ZONE));
        int next = (now.getHour() * 60 + now.getMinute() + 59) / 30 * 30;
        if (next <= PlanRequest.DEFAULT_DAY_START) return null;
        if (next > LATEST_START_TODAY) throw new Reply(turn.tell(QUESTION, "Hôm nay không còn đủ thời gian để đi. Bạn lập lại lịch trình với ngày bắt đầu từ ngày mai nhé."));
        turn.notes().add("Ngày đầu bắt đầu từ " + time(next) + " vì hôm nay đã qua giờ đó.");
        return next;
    }

    // ------------------------------------------------------------------ a change of the draft
    private Outcome adjust(Turn turn, Draft draft, Wish wish, boolean answered) {
        PlanRequest old = draft.request();
        ItineraryReading reading = turn.reading();
        if (reading.unreadDate() && !answered) return turn.tell(QUESTION, "Mình chưa rõ ngày bạn muốn đổi. Bạn ghi ngày cụ thể nhé, ví dụ \"từ 10/1/2027\".");
        LocalDate start = wish.start() == null ? old.startDate() : wish.start();
        int days = wish.days() != null ? wish.days() : old.dayCount() + (answered || reading.dayChange() == null ? 0 : reading.dayChange());
        LocalDate end = wish.end() != null ? wish.end() : start.plusDays(days - 1L);
        checkDates(turn, start, end, wish, true);

        var excluded = new LinkedHashSet<>(old.excluded());
        var must = new LinkedHashSet<>(old.mustVisit());
        for (String name : wish.exclude()) {
            var found = matches(name, inDraft(draft));
            if (found.isEmpty()) return turn.tell(DONE, "Lịch trình hiện tại không có \"" + name + "\" nên mình giữ nguyên.");
            if (found.size() > 1) return turn.tell(QUESTION, "Có " + found.size() + " địa điểm khớp với \"" + name + "\": " + names(found) + ". Bạn ghi rõ tên cần bỏ nhé.");
            excluded.add(found.getFirst().id());
            must.remove(found.getFirst().id());
        }
        var added = new LinkedHashSet<>(wish.chosen());
        if (!wish.include().isEmpty()) {
            Point centre = new Point(old.base().latitude(), old.base().longitude());
            include(turn, wish, true, centre, nearby(turn, centre, old.interests()), added);
            if (added.isEmpty()) return turn.tell(DONE, String.join(" ", turn.notes()) + " Mình giữ nguyên lịch trình.");
        }
        must.addAll(added);
        excluded.removeAll(added);
        var locked = new LinkedHashSet<>(old.locked());
        locked.removeAll(excluded);
        var interests = new LinkedHashSet<>(old.interests());
        interests.addAll(wish.interests());
        interests.removeAll(reading.dislikes());

        var request = new PlanRequest(old.base(), start, end, old.dayStart(), old.dayEnd(), firstStart(turn, start), null, wish.pace() == null ? old.pace() : wish.pace(),
                interests, must, excluded, locked, wish.meals() == null ? old.meals() : wish.meals(), old.radiusKm());
        if (request.toJson().equals(old.toJson())) return turn.tell(DONE, "Lịch trình đã đúng như vậy nên mình giữ nguyên.");
        return planned(turn, draft.destination(), request);
    }

    private static List<StopName> inDraft(Draft draft) {
        var all = new ArrayList<StopName>();
        draft.plan().days().forEach(day -> day.stops().forEach(stop -> all.add(new StopName(stop.placeId(), stop.name()))));
        draft.plan().unscheduled().forEach(place -> all.add(new StopName(place.placeId(), place.name())));
        return all;
    }

    // ------------------------------------------------------------------ place names
    private record StopName(UUID id, String name) {
    }

    private List<StopName> nearby(Turn turn, Point centre, Set<Theme> interests) {
        return await(turn, () -> places.sights(centre, PlanRequest.DEFAULT_RADIUS_KM, interests, 80)).stream().map(p -> new StopName(p.id(), p.name())).toList();
    }

    /** Resolves the names in order and stops with a question at the first one that means several places. */
    private void include(Turn turn, Wish wish, boolean adjusts, Point centre, List<StopName> nearby, Set<UUID> chosen) {
        for (int i = 0; i < wish.include().size(); i++) {
            String name = wish.include().get(i);
            List<StopName> found = matches(name, nearby);
            boolean dining = false;
            if (found.isEmpty()) {
                var named = await(turn, () -> catalog.placesNamed(name)).stream().filter(p -> kilometres(centre, p.point()) <= PlanRequest.DEFAULT_RADIUS_KM).toList();
                dining = !named.isEmpty() && named.stream().allMatch(TripCatalog.NamedPlace::dining);
                found = matches(name, named.stream().filter(p -> !p.dining()).map(p -> new StopName(p.id(), p.name())).toList());
            }
            if (found.isEmpty()) {
                turn.notes().add(dining ? "\"" + name + "\" là quán ăn nên mình chưa xếp theo yêu cầu được." : "Mình không tìm thấy điểm tham quan \"" + name + "\" quanh đây.");
            } else if (found.size() > 1) {
                var choices = found.stream().limit(ItineraryState.MAX_CHOICES).map(p -> new Choice(p.id(), p.name())).toList();
                var rest = new Wish(wish.destination(), wish.start(), wish.end(), wish.days(), wish.pace(), wish.interests(), wish.meals(),
                        wish.include().subList(i, wish.include().size()), wish.exclude(), List.copyOf(chosen));
                var list = new StringBuilder("\"" + name + "\" khớp với nhiều địa điểm. Bạn muốn nơi nào?");
                for (int n = 0; n < choices.size(); n++) list.append(" ").append(n + 1).append(". ").append(choices.get(n).name()).append(n == choices.size() - 1 ? "." : ";");
                throw new Reply(turn.ask(list.toString(), adjusts, rest, choices));
            } else if (chosen.size() < PlanRequest.MAX_MUST_VISIT) {
                chosen.add(found.getFirst().id());
            }
        }
    }

    /** Same name first, then names that contain the text; accents decide only when they were typed. */
    private static List<StopName> matches(String name, Collection<StopName> places) {
        String wanted = plain(name);
        var unique = new LinkedHashMap<UUID, StopName>();
        places.forEach(place -> unique.putIfAbsent(place.id(), place));
        List<StopName> found = unique.values().stream().filter(p -> plain(p.name()).equals(wanted)).toList();
        if (found.isEmpty()) found = unique.values().stream().filter(p -> (" " + plain(p.name()) + " ").contains(" " + wanted + " ")).toList();
        String typed = name.strip().toLowerCase(Locale.ROOT);
        List<StopName> accented = found.stream().filter(p -> p.name().toLowerCase(Locale.ROOT).contains(typed)).toList();
        return accented.isEmpty() ? found : accented;
    }

    private static String plain(String name) {
        return VietnameseParser.normalize(name).replaceAll("[^a-z0-9]+", " ").strip();
    }

    private static String names(List<StopName> places) {
        return String.join(", ", places.stream().map(StopName::name).limit(ItineraryState.MAX_CHOICES).toList());
    }

    private static double kilometres(Point a, Point b) {
        double lat = Math.toRadians(b.latitude() - a.latitude());
        double lng = Math.toRadians(b.longitude() - a.longitude()) * Math.cos(Math.toRadians((a.latitude() + b.latitude()) / 2));
        return 6371 * Math.hypot(lat, lng);
    }

    // ------------------------------------------------------------------ the open question
    private static Pending pending(ConversationState previous) {
        var state = previous.itinerary();
        return state == null || state.pending() == null || state.revision() != previous.revision() ? null : state.pending();
    }

    private static Choice choice(Pending pending, String message) {
        if (pending.choices().isEmpty()) return null;
        String text = plain(message);
        var number = java.util.regex.Pattern.compile("(?:(?:chon|lay|so|cai|noi|dia diem|thu) )*([1-5])(?: (?:nhe|nha|di|a))?").matcher(text);
        if (number.matches()) {
            int index = Integer.parseInt(number.group(1)) - 1;
            return index < pending.choices().size() ? pending.choices().get(index) : null;
        }
        var named = pending.choices().stream().filter(c -> plain(c.name()).equals(text)).toList();
        if (named.isEmpty() && text.length() >= 3) named = pending.choices().stream().filter(c -> (" " + plain(c.name()) + " ").contains(" " + text + " ")).toList();
        return named.size() == 1 ? named.getFirst() : null;
    }

    private static Wish chosen(Wish wish, Choice choice) {
        var ids = new ArrayList<>(wish.chosen());
        if (ids.size() < PlanRequest.MAX_MUST_VISIT) ids.add(choice.id());
        return new Wish(wish.destination(), wish.start(), wish.end(), wish.days(), wish.pace(), wish.interests(), wish.meals(),
                wish.include().subList(1, wish.include().size()), wish.exclude(), ids);
    }

    /** "Bảo Lộc" on its own is a destination only because the agent has just asked for one. */
    private static ItineraryReading withBareDestination(Turn turn, Pending pending, String message) {
        var reading = turn.reading();
        if (pending.wish().destination() != null || !reading.destinations().isEmpty() || !reading.isEmpty() && reading.complete()) return reading;
        String name = message.strip().replaceFirst("^(?:ở|tại|đi) ", "").replaceFirst("[.!]$", "");
        return name.matches("\\p{L}+(?: \\p{L}+){0,3}") ? new ItineraryReading(List.of(name), null, null, null, null, null, Set.of(), Set.of(), List.of(), List.of(), null, false, true) : reading;
    }

    private static Wish merge(Wish wish, ItineraryReading reading) {
        var interests = new LinkedHashSet<>(wish.interests());
        interests.addAll(reading.interests());
        interests.removeAll(reading.dislikes());
        boolean newStart = reading.start() != null;
        return new Wish(reading.destinations().size() == 1 ? ItineraryReader.canonicalCity(reading.destinations().getFirst()) : wish.destination(),
                newStart ? reading.start() : wish.start(), newStart ? reading.end() : reading.days() == null ? wish.end() : null,
                reading.days() != null ? reading.days() : newStart && reading.end() != null ? null : wish.days(), reading.pace() == null ? wish.pace() : reading.pace(),
                interests, reading.meals() == null ? wish.meals() : reading.meals(), joined(wish.include(), reading.include()), joined(wish.exclude(), reading.exclude()), wish.chosen());
    }

    private static List<String> joined(List<String> first, List<String> second) {
        var all = new LinkedHashSet<>(first);
        all.addAll(second);
        return all.stream().limit(ItineraryState.MAX_NAMES).toList();
    }

    private static Wish withDestination(Wish w, String destination) {
        return new Wish(destination, w.start(), w.end(), w.days(), w.pace(), w.interests(), w.meals(), w.include(), w.exclude(), w.chosen());
    }

    private static Wish withDates(Wish w, LocalDate start, LocalDate end, Integer days) {
        return new Wish(w.destination(), start, end, days, w.pace(), w.interests(), w.meals(), w.include(), w.exclude(), w.chosen());
    }

    // ------------------------------------------------------------------ planning and wording
    private Outcome planned(Turn turn, String destination, PlanRequest request) {
        long remaining = TimeUnit.NANOSECONDS.toMillis(turn.budget().remainingNanos());
        Duration budget = Duration.ofMillis(Math.max(1, Math.min(PLANNER_BUDGET.toMillis(), remaining - 500)));
        ItineraryView plan = await(turn, () -> planner.plan(request, budget));
        var draft = new Draft(destination, request, plan);
        String notes = turn.notes().isEmpty() ? "" : " " + String.join(" ", turn.notes());
        return new Outcome(DONE, summary(draft, turn.today()) + notes + disclosures(plan) + " Bấm \"" + OPEN_BUTTON + "\" để xem bản đồ, chỉnh và lưu thành chuyến đi.", turn.state(draft, null));
    }

    private static String summary(Draft draft, LocalDate today) {
        ItineraryView plan = draft.plan();
        String where = draft.destination() != null ? draft.destination() : plan.base().label();
        LocalDate start = LocalDate.parse(plan.startDate());
        LocalDate end = LocalDate.parse(plan.endDate());
        return "Lịch trình " + plan.days().size() + " ngày" + (where == null ? "" : " ở " + where) + ", " + (start.equals(end) ? "ngày " + DAY.format(start) : "từ " + DAY.format(start) + " đến " + DAY.format(end))
                + ", nhịp " + PACES.get(plan.pace()) + ": " + plan.totals().sights() + " điểm tham quan, di chuyển khoảng " + duration(plan.totals().travelMinutes()) + ".";
    }

    private static String disclosures(ItineraryView plan) {
        List<StopView> stops = plan.days().stream().flatMap(day -> day.stops().stream()).toList();
        long assumed = stops.stream().filter(stop -> stop.hoursSource() == HoursSource.ASSUMED).count();
        boolean estimated = stops.stream().anyMatch(StopView::travelEstimated) || plan.days().stream().anyMatch(ItineraryView.DayView::returnTravelEstimated);
        var text = new StringBuilder();
        for (var place : plan.unscheduled()) {
            text.append(" Chưa xếp được ").append(place.name()).append(switch (place.reason()) {
                case CLOSED_ON_TRIP_DATES -> " vì đóng cửa trong những ngày này.";
                case NOT_ENOUGH_TIME -> " vì không đủ thời gian.";
                case TOO_FAR -> " vì quá xa điểm xuất phát.";
            });
        }
        if (assumed > 0) text.append(" ").append(assumed).append("/").append(stops.size()).append(" điểm dùng giờ mở cửa giả định; bạn nên kiểm tra trước khi đi.");
        if (estimated) text.append(" Một số thời gian di chuyển chỉ là ước lượng.");
        if (plan.warnings().stream().anyMatch(w -> w.code() == WarningCode.FEW_CANDIDATES)) text.append(" Khu vực này có ít địa điểm trong dữ liệu.");
        if (stops.stream().anyMatch(stop -> stop.kind() == Kind.MEAL) && plan.warnings().stream().anyMatch(w -> w.code() != WarningCode.FEW_CANDIDATES)) text.append(" Có bữa ăn chưa xếp được quán.");
        return text.toString();
    }

    private static Outcome rejected(Turn turn, PlanningRejected rejected) {
        return switch (rejected.code()) {
            case NO_CANDIDATES -> turn.tell(QUESTION, "Mình không có đủ địa điểm tham quan quanh điểm này để lập lịch trình. Bạn chọn một điểm đến khác nhé.");
            case VALIDATION_ERROR, MALFORMED_JSON -> turn.tell(QUESTION, "Mình chưa lập được lịch trình với yêu cầu này. Bạn bớt số địa điểm bắt buộc hoặc đổi ngày rồi thử lại nhé.");
            case PLANNER_BUSY, PLACES_UNAVAILABLE -> turn.tell(UNAVAILABLE, "Hiện mình chưa lập được lịch trình. Bạn thử lại sau ít phút nhé." + (turn.draft() == null ? "" : " Lịch trình trước vẫn được giữ."));
        };
    }

    private static String duration(int minutes) {
        return minutes < 60 ? minutes + " phút" : minutes / 60 + " giờ" + (minutes % 60 == 0 ? "" : " " + minutes % 60 + " phút");
    }

    private static String time(int minutes) {
        return "%02d:%02d".formatted(minutes / 60, minutes % 60);
    }

    private static String label(String name) {
        return name.length() <= 200 ? name : name.substring(0, 200);
    }

    // ------------------------------------------------------------------ support
    /** Runs one lookup or the planner while watching the turn's deadline and cancellation. */
    private <T> T await(Turn turn, Supplier<T> call) {
        turn.budget().check();
        Future<T> future = calls.submit(call::get);
        try {
            while (true) {
                try {
                    return future.get(20, TimeUnit.MILLISECONDS);
                } catch (TimeoutException waiting) {
                    turn.budget().check();
                }
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new TurnBudget.Stop("CANCELLED");
        } catch (ExecutionException failure) {
            if (failure.getCause() instanceof RuntimeException cause) throw cause;
            throw new IllegalStateException("Itinerary call failed");
        } finally {
            future.cancel(true);
        }
    }

    private LocalDate today() {
        return RelativeDateResolver.today(clock);
    }

    private void count(String outcome) {
        meters.counter("agent.itinerary.turns", "outcome", outcome).increment();
    }

    @Override
    public void close() {
        calls.shutdownNow();
    }
}
