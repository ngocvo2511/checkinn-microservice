package com.example.orderservice.support;

import com.example.orderservice.domain.LoyaltyCommandStatus;
import com.example.orderservice.domain.OrderLoyaltyCommand;
import com.example.orderservice.loyalty.LegCompletionService;
import com.example.orderservice.loyalty.LoyaltyCommandGateway;
import com.example.orderservice.loyalty.LoyaltyCommands;
import com.example.orderservice.loyalty.LoyaltyDispatcher;
import com.example.orderservice.loyalty.LoyaltyProperties;
import com.example.orderservice.order.OrderPointsService;
import com.example.orderservice.reminder.LegReminderService;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import com.example.orderservice.repository.OrderLoyaltyCommandRepository;
import com.example.orderservice.admin.AdminAttentionService;
import com.example.orderservice.admin.AdminLoyaltyService;
import com.example.orderservice.admin.AdminPaymentService;
import com.example.orderservice.admin.AdminRefundService;
import com.example.orderservice.admin.AttentionCauses;
import com.example.orderservice.domain.OrderAttentionAck;
import com.example.orderservice.repository.OrderAttentionAckRepository;
import com.example.orderservice.admin.OrderAdminQueryService;
import com.example.orderservice.allocation.AllocationLedger;
import com.example.orderservice.config.OrderSagaProperties;
import com.example.orderservice.domain.Allocation;
import com.example.orderservice.domain.LegState;
import com.example.orderservice.domain.LegType;
import com.example.orderservice.domain.ManualRefundRequest;
import com.example.orderservice.domain.Order;
import com.example.orderservice.domain.OrderEventOutboxEntry;
import com.example.orderservice.domain.OrderLeg;
import com.example.orderservice.domain.OrderPayment;
import com.example.orderservice.domain.PaymentState;
import com.example.orderservice.domain.OrderState;
import com.example.orderservice.domain.OrderTransition;
import com.example.orderservice.domain.OutboxStatus;
import com.example.orderservice.domain.ProcessedEvent;
import com.example.orderservice.domain.Refund;
import com.example.orderservice.domain.RefundState;
import com.example.orderservice.domain.SagaOutboxEntry;
import com.example.orderservice.domain.Trip;
import com.example.orderservice.domain.TripDay;
import com.example.orderservice.domain.TripItem;
import com.example.orderservice.domain.TripItemType;
import com.example.orderservice.event.OrderEvents;
import com.example.orderservice.event.ProviderCancellationIntake;
import com.example.orderservice.loyalty.LoyaltyGateway;
import com.example.orderservice.order.OrderCheckoutService;
import com.example.orderservice.order.OrderCommandService;
import com.example.orderservice.order.OrderQueryService;
import com.example.orderservice.order.RefundQuoteService;
import com.example.orderservice.payment.OrderPaymentController;
import com.example.orderservice.payment.OrderPaymentService;
import com.example.orderservice.payment.OrderVnPayProperties;
import com.example.orderservice.payment.VnPayUtil;
import com.example.orderservice.refund.LedgerRefundRequester;
import com.example.orderservice.refund.ManualRefundProvider;
import com.example.orderservice.refund.RefundPipeline;
import com.example.orderservice.refund.RefundProvider;
import com.example.orderservice.repository.AllocationRepository;
import com.example.orderservice.repository.ManualRefundRequestRepository;
import com.example.orderservice.repository.OrderEventOutboxRepository;
import com.example.orderservice.repository.OrderLegRepository;
import com.example.orderservice.repository.OrderPaymentRepository;
import com.example.orderservice.repository.OrderRepository;
import com.example.orderservice.repository.OrderTransitionRepository;
import com.example.orderservice.repository.ProcessedEventRepository;
import com.example.orderservice.repository.RefundRepository;
import com.example.orderservice.repository.SagaOutboxRepository;
import com.example.orderservice.repository.TripDayRepository;
import com.example.orderservice.repository.TripItemRepository;
import com.example.orderservice.repository.TripRepository;
import com.example.orderservice.saga.LockedOrder;
import com.example.orderservice.saga.OrderLocks;
import com.example.orderservice.saga.OrderSagaService;
import com.example.orderservice.saga.SagaDispatcher;
import com.example.orderservice.saga.SagaEngine;
import com.example.orderservice.saga.SagaOutbox;
import com.example.orderservice.saga.SagaTransitions;
import com.example.orderservice.security.CurrentUser;
import com.example.orderservice.trip.TripItemValidator;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Stream;

/** The real saga services wired over {@link InMemoryDb}, fake providers and a mutable clock. */
public final class SagaHarness {

    public static final Instant START = Instant.parse("2027-01-01T00:00:00Z");
    public static final String TMN = "TESTTMN1";
    public static final String SECRET = "test-only-vnpay-secret";

    public final MutableClock clock = new MutableClock(START);
    public final InMemoryDb db = new InMemoryDb(clock);
    public final FakeLegProviders providers = new FakeLegProviders(clock);
    public final FakeUserLoyalty userLoyalty = new FakeUserLoyalty();
    public final FakeCatalog catalog = new FakeCatalog();
    public final OrderSagaProperties properties = new OrderSagaProperties(Duration.ofMinutes(10), Duration.ofMinutes(2), 4,
            Duration.ofSeconds(2), Duration.ofMinutes(1), Duration.ofSeconds(60), 50);
    public final OrderVnPayProperties vnpay = new OrderVnPayProperties(TMN, SECRET, "https://pay.example.test/vpcpay.html",
            "http://localhost:3000/orders/payment/return", "2.1.0", Duration.ofMinutes(15), Duration.ofMinutes(1));
    public final CurrentUser owner = new CurrentUser(UUID.randomUUID(), "CUSTOMER");
    public final CurrentUser admin = new CurrentUser(UUID.randomUUID(), CurrentUser.ADMIN_ROLE);
    private final ObjectMapper json = new ObjectMapper();

    public final OrderRepository orders;
    public final OrderLegRepository legs;
    public final AllocationRepository allocations;
    public final OrderPaymentRepository payments;
    public final RefundRepository refunds;
    public final ManualRefundRequestRepository manualRefunds;
    public final SagaOutboxRepository outbox;
    public final OrderTransitionRepository transitions;
    public final OrderEventOutboxRepository events;
    public final ProcessedEventRepository processedEvents;
    public final OrderLoyaltyCommandRepository loyaltyCommands;
    public final OrderAttentionAckRepository attentionAcks;
    public final TripRepository trips;
    public final TripDayRepository days;
    public final TripItemRepository items;

    public final SagaEngine engine;
    public final LedgerRefundRequester refundRequester;
    public final OrderLocks locks;
    public final SagaDispatcher dispatcher;
    public final OrderSagaService saga;
    public final OrderPaymentService paymentService;
    public final OrderPaymentController paymentController;
    public final OrderQueryService queries;
    public final OrderCheckoutService checkout;
    public final OrderCommandService commands;
    public final RefundQuoteService refundQuotes;
    public final ProviderCancellationIntake providerCancellations;
    public final RecordingRefundProvider refundProvider;
    public final RefundPipeline refundPipeline;
    public final OrderAdminQueryService adminQueries;
    public final AdminRefundService adminRefunds;
    public final AttentionCauses attentionCauses;
    public final AdminPaymentService adminPayments;
    public final AdminLoyaltyService adminLoyalty;
    public final AdminAttentionService adminAttention;
    public final LoyaltyCommands loyaltyRecords;
    public final LoyaltyGateway loyalty;
    public final LoyaltyDispatcher loyaltyDispatcher;
    public final LegCompletionService completions;
    public final OrderPointsService points;
    public final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    public final LegReminderService reminders;

    public SagaHarness() {
        orders = db.repository(OrderRepository.class, Order.class, Map.of(
                "findByIdForUpdate", a -> locked("order", find(Order.class, a[0])),
                "findByOwnerUserIdAndIdempotencyKey", a -> rows(Order.class)
                        .filter(o -> o.getOwnerUserId().equals(a[0]) && o.getIdempotencyKey().equals(a[1])).findFirst(),
                "findExpiredIds", a -> rows(Order.class).filter(o -> ((Collection<?>) a[0]).contains(o.getState()))
                        .filter(o -> expired(o, (Instant) a[1]))
                        .filter(o -> rows(OrderPayment.class).noneMatch(p -> p.getOrderId().equals(o.getId())
                                && p.getState() == PaymentState.REVIEW_REQUIRED
                                && "00".equals(p.getResponseCode()) && "00".equals(p.getTransactionStatus())))
                        .map(Order::getId).toList(),
                "findByOwnerUserIdOrderByCreatedAtDesc", a -> page(rows(Order.class).filter(o -> o.getOwnerUserId().equals(a[0]))
                        .sorted(Comparator.comparing(Order::getCreatedAt).reversed()).toList(), (Pageable) a[1]),
                "findByOwnerUserIdAndStateInOrderByCreatedAtDesc", a -> page(rows(Order.class)
                        .filter(o -> o.getOwnerUserId().equals(a[0]) && ((Collection<?>) a[1]).contains(o.getState()))
                        .sorted(Comparator.comparing(Order::getCreatedAt).reversed()).toList(), (Pageable) a[2]),
                "findAttentionIds", a -> page(rows(Order.class)
                        .filter(this::needsAttention)
                        .sorted(Comparator.comparing(Order::getUpdatedAt)).map(Order::getId).toList(), (Pageable) a[2])));
        legs = db.repository(OrderLegRepository.class, OrderLeg.class, merged(Map.of(
                "findDueForReminder", a -> rows(OrderLeg.class).filter(l -> reminderDue(l, (Collection<?>) a[0], (Instant) a[1], (Instant) a[2]))
                        .sorted(Comparator.comparing(OrderLeg::getServiceStartsAt)).map(OrderLeg::getId).toList(),
                "claimForReminder", a -> find(OrderLeg.class, a[0])
                        .filter(l -> reminderDue(l, List.of(OrderState.CONFIRMED, OrderState.PARTIALLY_CONFIRMED), (Instant) a[1], (Instant) a[2]))
                        .map(l -> locked("reminderLeg", l))), Map.of(
                "findByOrderIdForUpdate", a -> locked("legs", rows(OrderLeg.class).filter(l -> l.getOrderId().equals(a[0]))
                        .sorted(Comparator.comparing(l -> l.getId().toString())).toList()),
                "findByOrderIdOrderByCreatedAtAsc", a -> rows(OrderLeg.class).filter(l -> l.getOrderId().equals(a[0]))
                        .sorted(Comparator.comparing(OrderLeg::getCreatedAt)).toList(),
                "findByIdAndOrderId", a -> find(OrderLeg.class, a[0]).filter(l -> l.getOrderId().equals(a[1])),
                "findOrderIdById", a -> find(OrderLeg.class, a[0]).map(OrderLeg::getOrderId),
                "findByOrderIdIn", a -> rows(OrderLeg.class).filter(l -> ((Collection<?>) a[0]).contains(l.getOrderId())).toList(),
                "findOrderIdsByLegTypeAndLegRef", a -> rows(OrderLeg.class)
                        .filter(l -> l.getLegType() == a[0] && a[1].equals(l.getLegRef())).map(OrderLeg::getOrderId).toList(),
                "findDueForCompletion", a -> rows(OrderLeg.class)
                        .filter(l -> ((Collection<?>) a[0]).contains(l.getLegType()) && l.getState() == LegState.CONFIRMED
                                && l.getCompletedAt() == null && l.getServiceStartsAt() != null
                                && !l.getServiceStartsAt().isAfter((Instant) a[2])
                                && ((Collection<?>) a[1]).contains(find(Order.class, l.getOrderId()).orElseThrow().getState()))
                        .sorted(Comparator.comparing(OrderLeg::getServiceStartsAt)).map(OrderLeg::getId).toList(),
                "findTripItemsInActiveOrders", a -> rows(OrderLeg.class)
                        .filter(l -> ((Collection<?>) a[0]).contains(l.getTripItemId()))
                        .filter(l -> !((Collection<?>) a[1]).contains(find(Order.class, l.getOrderId()).orElseThrow().getState()))
                        .filter(l -> l.getState() != LegState.DROPPED && l.getState() != LegState.CANCELLED
                                && l.getState() != LegState.CONFIRM_FAILED)
                        .map(OrderLeg::getTripItemId).toList())));
        allocations = db.repository(AllocationRepository.class, Allocation.class, Map.of(
                "findByOrderIdForUpdate", a -> locked("allocations", byOrder(Allocation.class, Allocation::getOrderId, a[0])),
                "findByOrderId", a -> byOrder(Allocation.class, Allocation::getOrderId, a[0])));
        payments = db.repository(OrderPaymentRepository.class, OrderPayment.class, Map.of(
                "findByOrderIdForUpdate", a -> locked("payments", byOrder(OrderPayment.class, OrderPayment::getOrderId, a[0])),
                "findOrderIdByTxnRef", a -> rows(OrderPayment.class).filter(p -> p.getTxnRef().equals(a[0]))
                        .map(OrderPayment::getOrderId).findFirst(),
                "findByProviderTransactionNoAndState", a -> rows(OrderPayment.class)
                        .filter(p -> Objects.equals(p.getProviderTransactionNo(), a[0]) && p.getState() == a[1]).findFirst(),
                "findByOrderIdOrderByCreatedAtDesc", a -> reversed(byOrder(OrderPayment.class, OrderPayment::getOrderId, a[0])),
                "findByOrderIdInAndState", a -> rows(OrderPayment.class)
                        .filter(p -> ((Collection<?>) a[0]).contains(p.getOrderId()) && p.getState() == a[1]).toList()));
        refunds = db.repository(RefundRepository.class, Refund.class, Map.of(
                "findByOrderIdForUpdate", a -> locked("refunds", byOrder(Refund.class, Refund::getOrderId, a[0])),
                "findByOrderIdOrderByCreatedAtDesc", a -> reversed(byOrder(Refund.class, Refund::getOrderId, a[0])),
                "findDueIds", a -> rows(Refund.class).filter(r -> ((Collection<?>) a[0]).contains(r.getState())
                                && r.getNextAttemptAt() != null && !r.getNextAttemptAt().isAfter((Instant) a[1]))
                        .sorted(Comparator.comparing(Refund::getNextAttemptAt)).map(Refund::getId).toList(),
                "findOrderIdById", a -> find(Refund.class, a[0]).map(Refund::getOrderId),
                "findByOrderIdIn", a -> rows(Refund.class).filter(r -> ((Collection<?>) a[0]).contains(r.getOrderId())).toList()));
        manualRefunds = db.repository(ManualRefundRequestRepository.class, ManualRefundRequest.class, Map.of(
                "findByCommandId", a -> rows(ManualRefundRequest.class).filter(m -> m.getCommandId().equals(a[0])).findFirst(),
                "findByStateOrderByCreatedAtAsc", a -> page(rows(ManualRefundRequest.class).filter(m -> m.getState() == a[0])
                        .sorted(Comparator.comparing(ManualRefundRequest::getCreatedAt)).toList(), (Pageable) a[1]),
                "findOrderIdById", a -> find(ManualRefundRequest.class, a[0]).map(ManualRefundRequest::getOrderId),
                "findByIdForUpdate", a -> locked("manualRefund", find(ManualRefundRequest.class, a[0]))));
        outbox = db.repository(SagaOutboxRepository.class, SagaOutboxEntry.class, Map.of(
                "findByCommandId", a -> rows(SagaOutboxEntry.class).filter(e -> e.getCommandId().equals(a[0])).findFirst(),
                "findOrderIdById", a -> find(SagaOutboxEntry.class, a[0]).map(SagaOutboxEntry::getOrderId),
                "findDueIds", a -> rows(SagaOutboxEntry.class).filter(e -> e.getStatus() == a[0] && !e.getNextAttemptAt().isAfter((Instant) a[1]))
                        .sorted(Comparator.comparing(SagaOutboxEntry::getNextAttemptAt)).map(SagaOutboxEntry::getId).toList(),
                "findByOrderIdAndStatus", a -> rows(SagaOutboxEntry.class)
                        .filter(e -> e.getOrderId().equals(a[0]) && e.getStatus() == a[1]).toList(),
                "findByOrderIdInAndStatusIn", a -> rows(SagaOutboxEntry.class)
                        .filter(e -> ((Collection<?>) a[0]).contains(e.getOrderId()) && ((Collection<?>) a[1]).contains(e.getStatus())).toList(),
                "findByLegIdOrderByCreatedAtAsc", a -> rows(SagaOutboxEntry.class).filter(e -> e.getLegId().equals(a[0]))
                        .sorted(Comparator.comparing(SagaOutboxEntry::getCreatedAt)).toList()));
        transitions = db.repository(OrderTransitionRepository.class, OrderTransition.class, Map.of(
                "findByOrderIdOrderByIdDesc", a -> rows(OrderTransition.class).filter(t -> t.getOrderId().equals(a[0]))
                        .sorted(Comparator.comparing(OrderTransition::getId).reversed()).limit(((Pageable) a[1]).getPageSize()).toList(),
                "findFirstByOrderIdAndEntityAndToStateInOrderByIdAsc", a -> rows(OrderTransition.class)
                        .filter(t -> t.getOrderId().equals(a[0]) && t.getEntity() == a[1] && ((Collection<?>) a[2]).contains(t.getToState()))
                        .min(Comparator.comparing(OrderTransition::getId)),
                "findByOrderIdInAndReasonIn", a -> rows(OrderTransition.class)
                        .filter(t -> ((Collection<?>) a[0]).contains(t.getOrderId()) && ((Collection<?>) a[1]).contains(t.getReason()))
                        .toList()));
        attentionAcks = db.repository(OrderAttentionAckRepository.class, OrderAttentionAck.class, Map.of(
                "findByOrderIdIn", a -> rows(OrderAttentionAck.class).filter(k -> ((Collection<?>) a[0]).contains(k.getOrderId())).toList()));
        events = db.repository(OrderEventOutboxRepository.class, OrderEventOutboxEntry.class, Map.of());
        processedEvents = db.repository(ProcessedEventRepository.class, ProcessedEvent.class, Map.of());
        loyaltyCommands = db.repository(OrderLoyaltyCommandRepository.class, OrderLoyaltyCommand.class, Map.of(
                "findByCommandId", a -> rows(OrderLoyaltyCommand.class).filter(c -> c.getCommandId().equals(a[0])).findFirst(),
                "findByOrderIdOrderByCreatedAtAsc", a -> byOrder(OrderLoyaltyCommand.class, OrderLoyaltyCommand::getOrderId, a[0]),
                "findByOrderIdAndStatus", a -> rows(OrderLoyaltyCommand.class)
                        .filter(c -> c.getOrderId().equals(a[0]) && c.getStatus() == a[1]).toList(),
                "findByOrderIdInAndStatusIn", a -> rows(OrderLoyaltyCommand.class)
                        .filter(c -> ((Collection<?>) a[0]).contains(c.getOrderId()) && ((Collection<?>) a[1]).contains(c.getStatus())).toList(),
                "findByLegIdAndKind", a -> rows(OrderLoyaltyCommand.class)
                        .filter(c -> a[0].equals(c.getLegId()) && c.getKind() == a[1]).findFirst(),
                "findOrderIdById", a -> find(OrderLoyaltyCommand.class, a[0]).map(OrderLoyaltyCommand::getOrderId),
                "findDueIds", a -> rows(OrderLoyaltyCommand.class)
                        .filter(c -> c.getStatus() == a[0] && !c.getNextAttemptAt().isAfter((Instant) a[1]))
                        .sorted(Comparator.comparing(OrderLoyaltyCommand::getNextAttemptAt)).map(OrderLoyaltyCommand::getId).toList()));
        trips = db.repository(TripRepository.class, Trip.class, Map.of(
                "findByIdForUpdate", a -> locked("trip", find(Trip.class, a[0]))));
        days = db.repository(TripDayRepository.class, TripDay.class, Map.of(
                "findByTripIdOrderByDayIndexAsc", a -> rows(TripDay.class).filter(d -> d.getTripId().equals(a[0]))
                        .sorted(Comparator.comparingInt(TripDay::getDayIndex)).toList()));
        items = db.repository(TripItemRepository.class, TripItem.class, Map.of(
                "findByIdAndTripId", a -> find(TripItem.class, a[0]).filter(i -> i.getTripId().equals(a[1]))));

        loyaltyRecords = new LoyaltyCommands(loyaltyCommands, clock);
        loyalty = new LoyaltyCommandGateway(loyaltyRecords);
        SagaTransitions sagaTransitions = new SagaTransitions(transitions, clock);
        SagaOutbox sagaOutbox = new SagaOutbox(outbox, clock);
        AllocationLedger ledger = new AllocationLedger(allocations, loyalty, sagaTransitions);
        refundRequester = new LedgerRefundRequester(refunds, allocations, clock);
        OrderEvents orderEvents = new OrderEvents(events, clock);
        engine = new SagaEngine(sagaTransitions, sagaOutbox, ledger, refundRequester, loyalty, orderEvents,
                legs, properties, clock);
        locks = new OrderLocks(orders, legs, payments, allocations, refunds);
        dispatcher = new SagaDispatcher(outbox, locks, engine, providers, new NoTransactions(), properties, clock);
        saga = new OrderSagaService(orders, locks, engine, outbox, clock);
        paymentService = new OrderPaymentService(locks, payments, engine, refundRequester, vnpay, new NoTransactions(), clock);
        paymentController = new OrderPaymentController(paymentService, vnpay);
        queries = new OrderQueryService(orders, legs, allocations, payments, refunds, transitions, outbox);
        checkout = new OrderCheckoutService(orders, legs, trips, days, items, sagaTransitions, engine, queries, properties, clock);
        ObjectMapper springLike = new ObjectMapper().findAndRegisterModules().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        refundQuotes = new RefundQuoteService(orders, legs, allocations, refunds, clock);
        commands = new OrderCommandService(locks, engine, queries, orders, legs, trips, new TripItemValidator(springLike), catalog,
                refundQuotes, new NoTransactions(), clock);
        providerCancellations = new ProviderCancellationIntake(legs, locks, processedEvents, engine, clock);
        refundProvider = new RecordingRefundProvider(new ManualRefundProvider(manualRefunds));
        refundPipeline = new RefundPipeline(refunds, allocations, locks, engine, orderEvents, refundProvider,
                loyalty, new NoTransactions(), properties, clock);
        attentionCauses = new AttentionCauses(orders, legs, refunds, payments, outbox, loyaltyCommands, transitions, attentionAcks,
                properties, clock);
        adminQueries = new OrderAdminQueryService(manualRefunds, refunds, orders, payments, allocations, attentionCauses);
        adminRefunds = new AdminRefundService(manualRefunds, refunds, locks, sagaTransitions, attentionCauses, clock);
        adminPayments = new AdminPaymentService(locks, payments, engine, sagaTransitions, refundRequester, attentionCauses, clock);
        adminLoyalty = new AdminLoyaltyService(locks, loyaltyCommands, sagaTransitions, attentionCauses, clock);
        adminAttention = new AdminAttentionService(locks, attentionAcks, sagaTransitions, attentionCauses, clock);
        loyaltyDispatcher = new LoyaltyDispatcher(loyaltyCommands, loyaltyRecords, locks, ledger, engine, orderEvents, userLoyalty,
                new NoTransactions(), properties, LoyaltyProperties.defaults(), clock);
        completions = new LegCompletionService(legs, locks, loyalty, processedEvents, clock);
        reminders = new LegReminderService(legs, orders, transitions, orderEvents, meters, clock);
        points = new OrderPointsService(locks, loyalty, loyaltyRecords, loyaltyDispatcher, loyaltyCommands, ledger, queries,
                new NoTransactions());
    }

    private static <K, V> Map<K, V> merged(Map<K, V> first, Map<K, V> second) {
        Map<K, V> all = new HashMap<>(first);
        all.putAll(second);
        return all;
    }

    private boolean reminderDue(OrderLeg leg, Collection<?> orderStates, Instant from, Instant until) {
        Instant start = leg.getServiceStartsAt();
        return leg.getState() == LegState.CONFIRMED && leg.getReminderQueuedAt() == null && start != null
                && start.isAfter(from) && !start.isAfter(until)
                && orderStates.contains(find(Order.class, leg.getOrderId()).orElseThrow().getState());
    }

    private boolean needsAttention(Order order) {
        return !attentionCauses.reasons(attentionCauses.of(List.of(order)).get(0)).isEmpty();
    }

    // ------------------------------------------------------------------ data helpers

    private <T> Stream<T> rows(Class<T> type) {
        return db.all(type).stream();
    }

    private <T> Optional<T> find(Class<T> type, Object id) {
        return rows(type).filter(row -> id.equals(idOf(row))).findFirst();
    }

    private static Object idOf(Object row) {
        try {
            return row.getClass().getMethod("getId").invoke(row);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private <T> List<T> byOrder(Class<T> type, Function<T, UUID> orderOf, Object orderId) {
        return rows(type).filter(row -> orderOf.apply(row).equals(orderId)).toList();
    }

    private static <T> List<T> reversed(List<T> rows) {
        List<T> copy = new ArrayList<>(rows);
        java.util.Collections.reverse(copy);
        return copy;
    }

    private <T> T locked(String group, T value) {
        db.lockLog.add(group);
        return value;
    }

    private static <T> PageImpl<T> page(List<T> all, Pageable pageable) {
        int from = (int) Math.min(all.size(), pageable.getOffset());
        return new PageImpl<>(all.subList(from, Math.min(all.size(), from + pageable.getPageSize())), pageable, all.size());
    }

    private static boolean expired(Order o, Instant now) {
        if (o.getExpiresAt() != null && !o.getExpiresAt().isAfter(now)) return true;
        boolean pastDeadline = !o.getHoldingDeadline().isAfter(now);
        return (o.getState() == OrderState.HOLDING && pastDeadline)
                || (o.getState() == OrderState.NEEDS_REPLACEMENT && o.getExpiresAt() == null && pastDeadline);
    }

    // ------------------------------------------------------------------ scenario helpers

    public record Item(LegType type, boolean required) {}

    public static Item required(LegType type) {
        return new Item(type, true);
    }

    public static Item optional(LegType type) {
        return new Item(type, false);
    }

    public UUID checkout(Item... selected) {
        Trip trip = new Trip();
        trip.setOwnerUserId(owner.id());
        trip.setTitle("Sa Pa");
        trip.setDestination("Lào Cai");
        trip.setStartDate(LocalDate.of(2027, 1, 10));
        trip.setEndDate(LocalDate.of(2027, 1, 13));
        db.store(trip);
        TripDay day = new TripDay();
        day.setTripId(trip.getId());
        day.setDayIndex(0);
        day.setDayDate(trip.getStartDate());
        db.store(day);
        List<UUID> ids = new ArrayList<>();
        int sort = 0;
        for (Item selection : selected) {
            TripItem item = new TripItem();
            item.setTripId(trip.getId());
            item.setTripDayId(day.getId());
            item.setItemType(switch (selection.type()) {
                case HOTEL -> TripItemType.HOTEL_STAY;
                case BUS -> TripItemType.BUS_DEPARTURE;
                case TOUR -> TripItemType.TOUR_DEPARTURE;
            });
            item.setSortOrder(sort++);
            item.setRequired(selection.required());
            item.setListingId(UUID.randomUUID());
            item.setSelection(selection(selection.type()));
            item.setDisplay(display(selection.type()));
            db.store(item);
            ids.add(item.getId());
        }
        return checkout(trip.getId(), ids, "key-" + UUID.randomUUID()).order().id();
    }

    public OrderCheckoutService.CheckoutResult checkout(UUID tripId, List<UUID> itemIds, String key) {
        OrderCheckoutService.CheckoutRequest request = new OrderCheckoutService.CheckoutRequest(tripId, itemIds,
                new OrderCheckoutService.ContactInput("Nguyen Van A", "guest@example.test", "+84900000000"));
        return checkout.replay(owner, key, request).orElseGet(() -> checkout.checkout(owner, key, request));
    }

    public ObjectNode selection(LegType type) {
        ObjectNode node = json.createObjectNode();
        switch (type) {
            case HOTEL -> node.put("hotelId", UUID.randomUUID().toString()).put("roomTypeId", UUID.randomUUID().toString())
                    .put("checkInDate", "2027-01-10").put("checkOutDate", "2027-01-13").put("quantity", 1)
                    .put("adults", 2).put("children", 0);
            case BUS -> {
                node.put("departureId", UUID.randomUUID().toString());
                node.putArray("seatCodes").add("A01");
            }
            case TOUR -> node.put("departureId", UUID.randomUUID().toString()).put("slots", 2);
        }
        return node;
    }

    private ObjectNode display(LegType type) {
        ObjectNode node = json.createObjectNode();
        switch (type) {
            case HOTEL -> node.put("hotelName", "Khách sạn A").put("roomTypeName", "Deluxe");
            case BUS -> node.put("originCityName", "Hà Nội").put("destinationCityName", "Sa Pa")
                    .put("departureAt", "2027-01-10T01:00:00Z").put("arrivalAt", "2027-01-10T07:00:00Z");
            case TOUR -> node.put("tourTitle", "Fansipan").put("startDate", "2027-01-11").put("durationDays", 1);
        }
        return node;
    }

    /** Runs the dispatcher until nothing is due, jumping the clock to each retry; never runs the expiry job. */
    public void settle() {
        for (int round = 0; round < 1000; round++) {
            if (dispatcher.dispatchDue() + loyaltyDispatcher.dispatchDue() > 0) continue;
            Instant now = clock.instant();
            // A loyalty command that is due but waits for another one is not a reason to stop.
            Optional<Instant> next = Stream.concat(
                    rows(SagaOutboxEntry.class).filter(e -> e.getStatus() == OutboxStatus.PENDING).map(SagaOutboxEntry::getNextAttemptAt),
                    rows(OrderLoyaltyCommand.class).filter(c -> c.getStatus() == LoyaltyCommandStatus.PENDING)
                            .map(OrderLoyaltyCommand::getNextAttemptAt).filter(at -> at.isAfter(now))).min(Comparator.naturalOrder());
            if (next.isEmpty() || !next.get().isAfter(clock.instant())) return;
            clock.advance(Duration.between(clock.instant(), next.get()));
        }
        throw new IllegalStateException("saga did not settle");
    }

    public Order order(UUID id) {
        return find(Order.class, id).orElseThrow();
    }

    public List<OrderLeg> legs(UUID orderId) {
        return legs.findByOrderIdOrderByCreatedAtAsc(orderId);
    }

    public OrderLeg leg(UUID orderId, LegType type) {
        return legs(orderId).stream().filter(l -> l.getLegType() == type)
                .reduce((first, second) -> second).orElseThrow();
    }

    public List<Refund> refunds(UUID orderId) {
        return byOrder(Refund.class, Refund::getOrderId, orderId);
    }

    public List<OrderPayment> payments(UUID orderId) {
        return byOrder(OrderPayment.class, OrderPayment::getOrderId, orderId);
    }

    public List<SagaOutboxEntry> outbox(UUID orderId) {
        return byOrder(SagaOutboxEntry.class, SagaOutboxEntry::getOrderId, orderId);
    }

    public List<OrderEventOutboxEntry> events() {
        return rows(OrderEventOutboxEntry.class).toList();
    }

    public List<OrderTransition> transitions(UUID orderId) {
        return rows(OrderTransition.class).filter(t -> t.getOrderId().equals(orderId)).toList();
    }

    public OrderPayment startPayment(UUID orderId) {
        UUID paymentId = paymentService.createVnPay(orderId, owner, "203.0.113.7").paymentId();
        return find(OrderPayment.class, paymentId).orElseThrow();
    }

    /** A VNPay query for the attempt, signed with the test secret unless {@code sign} is false. */
    public Map<String, String> vnpayQuery(OrderPayment payment, String responseCode, long amountVnd, String transactionNo, boolean sign) {
        Map<String, String> query = new TreeMap<>();
        query.put("vnp_TmnCode", TMN);
        query.put("vnp_TxnRef", payment.getTxnRef());
        query.put("vnp_Amount", Long.toString(amountVnd * 100));
        query.put("vnp_ResponseCode", responseCode);
        query.put("vnp_TransactionStatus", responseCode);
        query.put("vnp_TransactionNo", transactionNo);
        query.put("vnp_BankCode", "NCB");
        query.put("vnp_PayDate", "20270101071000");
        String hash = VnPayUtil.hmacSHA512(sign ? SECRET : "wrong-secret", VnPayUtil.buildQuery(query));
        Map<String, String> signed = new HashMap<>(query);
        signed.put("vnp_SecureHash", hash);
        return signed;
    }

    public Map<String, String> ipnSuccess(OrderPayment payment, String transactionNo) {
        return paymentController.vnpayIpn(vnpayQuery(payment, "00", payment.getAmount(), transactionNo, true));
    }

    /** Holds the saga at AWAITING_PAYMENT with every leg held. */
    public UUID awaitingPayment(Item... selected) {
        UUID orderId = checkout(selected);
        settle();
        if (order(orderId).getState() != OrderState.AWAITING_PAYMENT) {
            throw new IllegalStateException("expected AWAITING_PAYMENT but was " + order(orderId).getState());
        }
        return orderId;
    }

    public UUID paid(Item... selected) {
        UUID orderId = awaitingPayment(selected);
        OrderPayment payment = startPayment(orderId);
        ipnSuccess(payment, "14" + Math.abs(payment.getTxnRef().hashCode()));
        return orderId;
    }

    /** What the refund pipeline will do once a refund succeeds. */
    public void succeedRefunds(UUID orderId) {
        for (Refund refund : refunds(orderId)) {
            refund.setState(com.example.orderservice.domain.RefundState.SUCCEEDED);
            refund.setCompletedAt(clock.instant());
            if (refund.getAllocationId() != null) {
                Allocation allocation = find(Allocation.class, refund.getAllocationId()).orElseThrow();
                allocation.setReservedAmount(allocation.getReservedAmount() - refund.getAmount());
                allocation.setRefundedAmount(allocation.getRefundedAmount() + refund.getAmount());
            }
        }
        saga.refundSettled(orderId);
    }

    public List<ManualRefundRequest> manualRefunds() {
        return rows(ManualRefundRequest.class).toList();
    }

    /**
     * Records every provider call. {@code failNext} makes the next call throw before it reaches the provider;
     * {@code loseNext} lets it reach the provider and then throws, as if the instance died before recording the answer.
     */
    public static final class RecordingRefundProvider implements RefundProvider {
        public final List<String> calls = new ArrayList<>();
        public int failNext;
        public int loseNext;
        private final RefundProvider delegate;

        RecordingRefundProvider(RefundProvider delegate) {
            this.delegate = delegate;
        }

        @Override
        public Result execute(Command command) {
            calls.add("execute:" + command.providerCommandId());
            return call(() -> delegate.execute(command));
        }

        @Override
        public Result query(Command command) {
            calls.add("query:" + command.providerCommandId());
            return call(() -> delegate.query(command));
        }

        private Result call(java.util.function.Supplier<Result> call) {
            if (failNext > 0) {
                failNext--;
                throw new IllegalStateException("connection reset");
            }
            Result result = call.get();
            if (loseNext > 0) {
                loseNext--;
                throw new IllegalStateException("instance stopped");
            }
            return result;
        }

        public long count(String kind) {
            return calls.stream().filter(c -> c.startsWith(kind + ":")).count();
        }
    }

    public List<OrderLoyaltyCommand> loyaltyCommands(UUID orderId) {
        return byOrder(OrderLoyaltyCommand.class, OrderLoyaltyCommand::getOrderId, orderId);
    }

    /** An order holding points as if O6 had succeeded, with user-service holding the matching reservation. */
    public UUID holdPoints(UUID orderId, long points, long discount) {
        Order order = order(orderId);
        UUID reservationId = UUID.randomUUID();
        order.setPointsState(com.example.orderservice.domain.PointsState.HELD);
        order.setPointsReservationId(reservationId);
        order.setPointsUsed(points);
        order.setDiscountAmount(discount);
        FakeUserLoyalty.Reservation held = new FakeUserLoyalty.Reservation();
        held.orderId = orderId;
        held.points = points;
        held.discount = discount;
        held.state = "HELD";
        userLoyalty.reservations.put(reservationId, held);
        return reservationId;
    }

    public List<String> loyaltyKinds(UUID orderId) {
        return loyaltyCommands(orderId).stream().map(c -> c.getKind().name()).toList();
    }

    public static final class NoTransactions implements PlatformTransactionManager {
        @Override
        public TransactionStatus getTransaction(TransactionDefinition definition) {
            return new SimpleTransactionStatus();
        }

        @Override
        public void commit(TransactionStatus status) {
        }

        @Override
        public void rollback(TransactionStatus status) {
        }
    }
}
