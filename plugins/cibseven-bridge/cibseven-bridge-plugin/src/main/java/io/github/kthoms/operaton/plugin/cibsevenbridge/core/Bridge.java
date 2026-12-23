/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.core;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * Converts between foreign (CIB seven) objects and Operaton objects.
 *
 * <p>A pair is registered with {@link #register}: the foreign type, the Operaton type, and the two conversion
 * functions. Facades and reverse adapters are cached per target object (identity, weakly) so the same engine object
 * seen twice yields the same facade while that facade is held.
 *
 * <p><b>Registration.</b> The generated class {@code io.github.kthoms.operaton.plugin.cibsevenbridge.core.Registrations} (Tasks 3 and 4) registers every
 * generated pair in its static {@code registerAll()}. It is loaded reflectively, once, on the first conversion.
 * If the class is absent (the generator has not run, or a test) only explicit {@link #register} calls count. If it is
 * present and {@code registerAll()} throws, every conversion fails with an {@link IllegalStateException} carrying the
 * cause: a half-registered bridge is never used.
 *
 * <p><b>Collections.</b> {@code List}, {@code Set} and {@code Map} (values) convert element-wise into new mutable
 * copies; the element's mapping is found by its runtime class (most specific registered type). {@code null}
 * elements and elements of JDK classes ({@code java.*}) with no mapping pass through; any other unmapped element
 * fails with {@code no bridge mapping for <type>}. An element that is already of the requested side (a facade or an
 * adapter's target) passes through like the scalar path does. Nested collections are not converted: they are
 * {@code java.*} elements and pass through as they are.
 *
 * <p><b>{@code Object} slots.</b> A target of {@code Object.class} (generated code passes it for {@code Object}, an
 * unbounded type variable, or a {@code List}/{@code Set}/{@code Map} of those, whose static type cannot tell the
 * side) converts by the value's runtime class: a value whose class is mapped (or an adapter) is converted like the
 * scalar path; a {@code List}, {@code Set} or {@code Map} is converted element by element (map keys and values,
 * nested collections included) into a new mutable copy ({@code ArrayList}, {@code LinkedHashSet},
 * {@code LinkedHashMap}), or returned as it is when no element changed; any other value (JDK values, unmapped classes)
 * passes through unchanged. Another {@code Collection} ({@code Queue}, {@code Deque}, ...) is returned as it is when
 * no element would change and fails with an {@link IllegalStateException} naming its class otherwise, as does a
 * collection that contains itself.
 *
 * <p><b>A converted collection is a copy.</b> When an element changes, the callee gets a new collection: an
 * {@code Object}-slot argument that the callee fills or changes (an in/out parameter) is not reflected in the caller's
 * collection, and changes to a returned copy do not reach the engine's collection. Only an unchanged collection is
 * passed as the same instance.
 *
 * <p><b>Lock order.</b> {@code Registrations.registerAll()} runs while the registry lock is held and must only call
 * {@link #register} and {@link Exceptions#register}, never a conversion from another thread; a conversion on the
 * loading thread is a no-op for the load. The static initializer of {@code Registrations} must not wait for another
 * thread that converts, or the two deadlock.
 */
public final class Bridge {

    private static final String REGISTRATIONS_CLASS =
            "io.github.kthoms.operaton.plugin.cibsevenbridge.core.Registrations";

    private static final Object LOCK = new Object();
    private static final ConcurrentHashMap<Class<?>, Mapping> BY_FOREIGN = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Class<?>, Mapping> BY_OPERATON = new ConcurrentHashMap<>();
    /** Runtime class → mapping, filled on hits only, cleared on every registration. */
    private static final ConcurrentHashMap<Class<?>, Mapping> FOREIGN_BY_RUNTIME_CLASS = new ConcurrentHashMap<>();

    private static final ConcurrentHashMap<Class<?>, Mapping> OPERATON_BY_RUNTIME_CLASS = new ConcurrentHashMap<>();
    /**
     * Runtime classes with no mapping, per direction (weak keys, so a class loader can still go away), cleared on
     * every registration; guarded by itself, together with {@link #registrationGeneration}.
     */
    private static final Map<Class<?>, Boolean> UNMAPPED_TO_FOREIGN = new WeakHashMap<>();

    private static final Map<Class<?>, Boolean> UNMAPPED_TO_OPERATON = new WeakHashMap<>();
    /** Bumped by every registration: a lookup computed before it is not cached after it. */
    private static long registrationGeneration;

    private static volatile boolean registrationsLoaded;
    private static IllegalStateException registrationsFailure;
    private static Thread loadingThread;

    private Bridge() {}

    /**
     * Registers a mapping pair.
     *
     * @param foreignType the foreign type
     * @param operatonType the Operaton type
     * @param toForeign converts an Operaton object (an instance of {@code operatonType}) to the foreign side
     * @param toOperaton converts a foreign object (an instance of {@code foreignType}) to the Operaton side
     * @throws IllegalStateException if either type is already registered
     */
    public static void register(
            Class<?> foreignType,
            Class<?> operatonType,
            Function<Object, Object> toForeign,
            Function<Object, Object> toOperaton) {
        Objects.requireNonNull(foreignType, "foreignType");
        Objects.requireNonNull(operatonType, "operatonType");
        Objects.requireNonNull(toForeign, "toForeign");
        Objects.requireNonNull(toOperaton, "toOperaton");
        synchronized (LOCK) {
            if (BY_FOREIGN.containsKey(foreignType)) {
                throw new IllegalStateException("bridge mapping registered twice for " + foreignType.getName());
            }
            if (BY_OPERATON.containsKey(operatonType)) {
                throw new IllegalStateException("bridge mapping registered twice for " + operatonType.getName());
            }
            Mapping mapping = new Mapping(foreignType, operatonType, toForeign, toOperaton);
            BY_FOREIGN.put(foreignType, mapping);
            BY_OPERATON.put(operatonType, mapping);
            synchronized (UNMAPPED_TO_FOREIGN) {
                registrationGeneration++;
                FOREIGN_BY_RUNTIME_CLASS.clear();
                OPERATON_BY_RUNTIME_CLASS.clear();
                UNMAPPED_TO_FOREIGN.clear();
                UNMAPPED_TO_OPERATON.clear();
            }
        }
    }

    /**
     * Converts an Operaton object to {@code foreignType}.
     *
     * @return {@code null} for {@code null}; an already-foreign object or a reverse adapter's foreign target unwrapped,
     *     never double-wrapped; otherwise the cached facade
     * @throws IllegalStateException if no mapping is registered for {@code foreignType} ({@code Object.class}: see the
     *     class comment, never thrown for an unmapped value)
     */
    public static <F> F toForeign(Object operaton, Class<F> foreignType) {
        Objects.requireNonNull(foreignType, "foreignType");
        if (operaton == null) {
            return null;
        }
        ensureRegistered();
        if (foreignType == Object.class) {
            return foreignType.cast(convertDynamic(operaton, true, new IdentityHashMap<>()));
        }
        if (foreignType == List.class || foreignType == Set.class || foreignType == Map.class) {
            Object converted = convertCollection(operaton, foreignType, true);
            if (converted != null) {
                return foreignType.cast(converted);
            }
        }
        if (foreignType.isInstance(operaton)) {
            return foreignType.cast(operaton);
        }
        if (operaton instanceof Adapter<?> adapter && foreignType.isInstance(adapter.unwrap())) {
            return foreignType.cast(adapter.unwrap());
        }
        Mapping mapping = BY_FOREIGN.get(foreignType);
        if (mapping == null) {
            throw new IllegalStateException("no bridge mapping for " + foreignType.getName());
        }
        if (!mapping.operatonType.isInstance(operaton)) {
            throw new IllegalArgumentException(operaton.getClass().getName() + " is not a "
                    + mapping.operatonType.getName() + ", cannot convert it to " + foreignType.getName());
        }
        return foreignType.cast(mapping.foreignCache.computeIfAbsent(operaton, mapping.toForeign::apply));
    }

    /**
     * Converts a foreign object to {@code operatonType}.
     *
     * @return {@code null} for {@code null}; an already-Operaton object or a facade's Operaton target unwrapped,
     *     never double-wrapped; otherwise the cached reverse adapter
     * @throws IllegalStateException if no mapping is registered for {@code operatonType} ({@code Object.class}: see
     *     the class comment, never thrown for an unmapped value)
     */
    public static <O> O toOperaton(Object foreign, Class<O> operatonType) {
        Objects.requireNonNull(operatonType, "operatonType");
        if (foreign == null) {
            return null;
        }
        ensureRegistered();
        if (operatonType == Object.class) {
            return operatonType.cast(convertDynamic(foreign, false, new IdentityHashMap<>()));
        }
        if (operatonType == List.class || operatonType == Set.class || operatonType == Map.class) {
            Object converted = convertCollection(foreign, operatonType, false);
            if (converted != null) {
                return operatonType.cast(converted);
            }
        }
        if (operatonType.isInstance(foreign)) {
            return operatonType.cast(foreign);
        }
        if (foreign instanceof Adapter<?> adapter && operatonType.isInstance(adapter.unwrap())) {
            return operatonType.cast(adapter.unwrap());
        }
        Mapping mapping = BY_OPERATON.get(operatonType);
        if (mapping == null) {
            throw new IllegalStateException("no bridge mapping for " + operatonType.getName());
        }
        if (!mapping.foreignType.isInstance(foreign)) {
            throw new IllegalArgumentException(foreign.getClass().getName() + " is not a "
                    + mapping.foreignType.getName() + ", cannot convert it to " + operatonType.getName());
        }
        return operatonType.cast(mapping.operatonCache.computeIfAbsent(foreign, mapping.toOperaton::apply));
    }

    /**
     * Loads the generated registrations once, thread-safe and idempotent. Also called by {@link Exceptions}.
     *
     * @throws IllegalStateException if the generated class is present and its {@code registerAll()} failed (now or on
     *     an earlier call)
     */
    static void ensureRegistered() {
        if (registrationsLoaded) {
            return;
        }
        ensureRegistered(REGISTRATIONS_CLASS);
    }

    /** Test seam: {@link #ensureRegistered()} for another class name. */
    static void ensureRegistered(String className) {
        synchronized (LOCK) {
            if (registrationsFailure != null) {
                throw rethrowFailure();
            }
            if (registrationsLoaded || loadingThread == Thread.currentThread()) {
                // loaded, or a conversion called from inside registerAll() on the loading thread
                return;
            }
            ClassLoader loader = Bridge.class.getClassLoader();
            if (loader.getResource(className.replace('.', '/') + ".class") == null) {
                // not generated (yet): only explicit register() calls count
                registrationsLoaded = true;
                return;
            }
            loadingThread = Thread.currentThread();
            try {
                Class<?> registrations = Class.forName(className, true, loader);
                registrations.getMethod("registerAll").invoke(null);
            } catch (java.lang.reflect.InvocationTargetException e) {
                registrationsFailure = new IllegalStateException(
                        "registering the generated bridge mappings failed: " + e.getCause(), e.getCause());
                throw rethrowFailure();
            } catch (ReflectiveOperationException | LinkageError e) {
                // LinkageError covers ExceptionInInitializerError of the class's static initializer
                registrationsFailure = new IllegalStateException("cannot run " + className + ".registerAll(): " + e, e);
                throw rethrowFailure();
            } finally {
                loadingThread = null;
            }
            registrationsLoaded = true;
        }
    }

    private static IllegalStateException rethrowFailure() {
        return new IllegalStateException(registrationsFailure.getMessage(), registrationsFailure.getCause());
    }

    /** Test seam: forgets the load state (not the registered mappings). */
    static void resetRegistrationsForTests() {
        synchronized (LOCK) {
            registrationsLoaded = false;
            registrationsFailure = null;
            loadingThread = null;
        }
    }

    /** Returns the converted collection, or {@code null} when {@code value} is not of the requested collection kind. */
    private static Object convertCollection(Object value, Class<?> kind, boolean toForeign) {
        if (kind == List.class && value instanceof List<?> list) {
            List<Object> out = new ArrayList<>(list.size());
            for (Object element : list) {
                out.add(convertElement(element, toForeign));
            }
            return out;
        }
        if (kind == Set.class && value instanceof Set<?> set) {
            Set<Object> out = new LinkedHashSet<>();
            for (Object element : set) {
                out.add(convertElement(element, toForeign));
            }
            return out;
        }
        if (kind == Map.class && value instanceof Map<?, ?> map) {
            Map<Object, Object> out = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                out.put(entry.getKey(), convertElement(entry.getValue(), toForeign));
            }
            return out;
        }
        return null;
    }

    /** Converts a value of an {@code Object} slot by its runtime class (see the class comment). */
    private static Object convertDynamic(Object value, boolean toForeign, IdentityHashMap<Object, Boolean> inProgress) {
        if (value == null) {
            return null;
        }
        Mapping mapping = resolveByRuntimeClass(value.getClass(), toForeign);
        if (mapping != null) {
            return toForeign ? toForeign(value, mapping.foreignType) : toOperaton(value, mapping.operatonType);
        }
        if (!(value instanceof java.util.Collection<?>) && !(value instanceof Map<?, ?>)) {
            return value; // already of the requested side, a JDK value, or an unmapped class
        }
        if (inProgress.put(value, Boolean.TRUE) != null) {
            throw new IllegalStateException("cannot convert a collection that contains itself: "
                    + value.getClass().getName());
        }
        try {
            boolean changed = false;
            Object out;
            if (value instanceof Map<?, ?> map) {
                Map<Object, Object> copy = new LinkedHashMap<>();
                for (Map.Entry<?, ?> entry : map.entrySet()) {
                    Object key = convertDynamic(entry.getKey(), toForeign, inProgress);
                    Object converted = convertDynamic(entry.getValue(), toForeign, inProgress);
                    changed |= key != entry.getKey() || converted != entry.getValue();
                    if (copy.put(key, converted) != null) {
                        throw new IllegalStateException("map keys collide after conversion: " + key);
                    }
                }
                out = copy;
            } else {
                boolean rebuildable = value instanceof List<?> || value instanceof Set<?>;
                java.util.Collection<Object> copy =
                        value instanceof List<?> || !rebuildable ? new ArrayList<>() : new LinkedHashSet<>();
                for (Object element : (java.util.Collection<?>) value) {
                    Object converted = convertDynamic(element, toForeign, inProgress);
                    changed |= converted != element;
                    copy.add(converted);
                }
                if (changed && !rebuildable) {
                    throw new IllegalStateException("cannot convert the elements of a "
                            + value.getClass().getName() + " in an Object slot: only List, Set and Map are rebuilt");
                }
                out = copy;
            }
            return changed ? out : value;
        } finally {
            inProgress.remove(value);
        }
    }

    private static Object convertElement(Object element, boolean toForeign) {
        if (element == null) {
            return null;
        }
        Mapping mapping = resolveByRuntimeClass(element.getClass(), toForeign);
        if (mapping == null) {
            if (resolveByRuntimeClass(element.getClass(), !toForeign) != null) {
                return element; // already of the requested side
            }
            if (element.getClass().getName().startsWith("java.")) {
                return element;
            }
            throw new IllegalStateException(
                    "no bridge mapping for " + element.getClass().getName());
        }
        return toForeign ? toForeign(element, mapping.foreignType) : toOperaton(element, mapping.operatonType);
    }

    /** The mapping whose type (Operaton side when {@code toForeign}, else foreign side) is the most specific supertype. */
    private static Mapping resolveByRuntimeClass(Class<?> runtimeClass, boolean toForeign) {
        ConcurrentHashMap<Class<?>, Mapping> resolved =
                toForeign ? OPERATON_BY_RUNTIME_CLASS : FOREIGN_BY_RUNTIME_CLASS;
        Mapping known = resolved.get(runtimeClass);
        if (known != null) {
            return known;
        }
        Map<Class<?>, Boolean> unmapped = toForeign ? UNMAPPED_TO_FOREIGN : UNMAPPED_TO_OPERATON;
        long generation;
        synchronized (UNMAPPED_TO_FOREIGN) {
            if (unmapped.containsKey(runtimeClass)) {
                return null;
            }
            generation = registrationGeneration;
        }
        Mapping best = null;
        for (Mapping candidate : (toForeign ? BY_OPERATON : BY_FOREIGN).values()) {
            Class<?> candidateType = toForeign ? candidate.operatonType : candidate.foreignType;
            if (!candidateType.isAssignableFrom(runtimeClass)) {
                continue;
            }
            if (best == null) {
                best = candidate;
                continue;
            }
            Class<?> bestType = toForeign ? best.operatonType : best.foreignType;
            if (bestType.isAssignableFrom(candidateType)) {
                best = candidate;
            } else if (!candidateType.isAssignableFrom(bestType)) {
                throw new IllegalStateException("ambiguous bridge mapping for " + runtimeClass.getName() + ": "
                        + bestType.getName() + " and " + candidateType.getName());
            }
        }
        synchronized (UNMAPPED_TO_FOREIGN) {
            if (generation == registrationGeneration) { // no registration since the scan began
                if (best != null) {
                    resolved.put(runtimeClass, best);
                } else {
                    unmapped.put(runtimeClass, Boolean.TRUE);
                }
            }
        }
        return best;
    }

    private static final class Mapping {
        final Class<?> foreignType;
        final Class<?> operatonType;
        final Function<Object, Object> toForeign;
        final Function<Object, Object> toOperaton;
        final WeakIdentityCache<Object, Object> foreignCache = new WeakIdentityCache<>();
        final WeakIdentityCache<Object, Object> operatonCache = new WeakIdentityCache<>();

        Mapping(
                Class<?> foreignType,
                Class<?> operatonType,
                Function<Object, Object> toForeign,
                Function<Object, Object> toOperaton) {
            this.foreignType = foreignType;
            this.operatonType = operatonType;
            this.toForeign = toForeign;
            this.toOperaton = toOperaton;
        }
    }
}
