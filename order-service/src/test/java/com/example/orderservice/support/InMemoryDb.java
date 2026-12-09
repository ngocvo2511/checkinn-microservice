package com.example.orderservice.support;

import com.example.orderservice.domain.AuditedEntity;
import com.example.orderservice.domain.VersionedEntity;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;

/**
 * A tiny stand-in for the database in Docker-free saga tests: Spring Data repository interfaces backed by
 * insertion-ordered maps. Generic CRUD is handled here; finder/lock queries are supplied per repository. Entities are
 * shared instances, like a single persistence context that never rolls back.
 */
public final class InMemoryDb {

    private final Clock clock;
    private final Map<Class<?>, LinkedHashMap<Object, Object>> tables = new HashMap<>();
    private final AtomicLong identity = new AtomicLong();
    /** Names of the row groups locked by the "for update" queries, in call order. */
    public final List<String> lockLog = Collections.synchronizedList(new ArrayList<>());

    public InMemoryDb(Clock clock) {
        this.clock = clock;
    }

    @SuppressWarnings("unchecked")
    public <T> List<T> all(Class<T> type) {
        return new ArrayList<>((java.util.Collection<T>) table(type).values());
    }

    private LinkedHashMap<Object, Object> table(Class<?> type) {
        return tables.computeIfAbsent(type, t -> new LinkedHashMap<>());
    }

    public synchronized <T> T store(T entity) {
        Object id = idOf(entity);
        if (id == null) {
            id = identity.incrementAndGet();
            set(entity, "id", id);
        }
        if (entity instanceof VersionedEntity versioned) {
            set(entity, "version", versioned.getVersion() == null ? 0L : versioned.getVersion() + 1);
        }
        if (entity instanceof AuditedEntity audited) {
            if (audited.getCreatedAt() == null) audited.setCreatedAt(clock.instant());
            audited.setUpdatedAt(clock.instant());
        }
        table(entity.getClass()).put(id, entity);
        return entity;
    }

    private static Object idOf(Object entity) {
        try {
            return entity.getClass().getMethod("getId").invoke(entity);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void set(Object target, String name, Object value) {
        for (Class<?> c = target.getClass(); c != null; c = c.getSuperclass()) {
            try {
                Field field = c.getDeclaredField(name);
                field.setAccessible(true);
                field.set(target, value);
                return;
            } catch (NoSuchFieldException next) {
                // keep looking in the superclass
            } catch (IllegalAccessException e) {
                throw new IllegalStateException(e);
            }
        }
        throw new IllegalStateException("No field " + name + " on " + target.getClass());
    }

    @SuppressWarnings("unchecked")
    public <R> R repository(Class<R> type, Class<?> entity, Map<String, Function<Object[], Object>> custom) {
        return (R) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) -> {
            Object[] a = args == null ? new Object[0] : args;
            Function<Object[], Object> handler = custom.get(method.getName());
            if (handler != null) return handler.apply(a);
            return generic(entity, method, a);
        });
    }

    private Object generic(Class<?> entity, Method method, Object[] args) {
        LinkedHashMap<Object, Object> rows = table(entity);
        return switch (method.getName()) {
            case "save", "saveAndFlush" -> store(args[0]);
            case "saveAll", "saveAllAndFlush" -> {
                List<Object> saved = new ArrayList<>();
                ((Iterable<?>) args[0]).forEach(e -> saved.add(store(e)));
                yield saved;
            }
            case "findById" -> Optional.ofNullable(rows.get(args[0]));
            case "findAllById" -> {
                List<Object> found = new ArrayList<>();
                ((Iterable<?>) args[0]).forEach(id -> {
                    if (rows.containsKey(id)) found.add(rows.get(id));
                });
                yield found;
            }
            case "existsById" -> rows.containsKey(args[0]);
            case "findAll" -> new ArrayList<>(rows.values());
            case "count" -> (long) rows.size();
            case "delete" -> {
                rows.remove(idOf(args[0]));
                yield null;
            }
            case "deleteById" -> {
                rows.remove(args[0]);
                yield null;
            }
            case "flush" -> null;
            case "toString" -> "InMemory" + entity.getSimpleName() + "Repository";
            case "hashCode" -> System.identityHashCode(this);
            case "equals" -> false;
            default -> throw new UnsupportedOperationException(entity.getSimpleName() + "." + method.getName());
        };
    }
}
