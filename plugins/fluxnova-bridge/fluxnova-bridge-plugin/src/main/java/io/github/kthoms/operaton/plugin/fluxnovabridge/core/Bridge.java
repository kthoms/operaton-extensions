/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.core;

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
 * Converts between foreign (Fluxnova 7) objects and Operaton objects.
 *
 * <p>A pair is registered with {@link #register}: the foreign type, the Operaton type, and the two conversion
 * functions. Facades and reverse adapters are cached per target object (identity, weakly) so the same engine object
 * seen twice yields the same facade while that facade is held.
 *
 * <p><b>Registration.</b> The generated class {@code io.github.kthoms.operaton.plugin.fluxnovabridge.core.Registrations} (Tasks 3 and 4) registers every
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
 * {@code java.*} elements and pass through as they are. When the signature names a bridged element type, generated code
 * calls {@link #toForeign(Object, Class, Class)} / {@link #toOperaton(Object, Class, Class)} instead: each element
 * converts to that type, so an engine object implementing several mapped interfaces is not ambiguous.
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
 * <p><b>Arrays.</b> A target of an array of a bridged type ({@code ActivityInstance[]}) converts each element to the
 * component type into a new array: a copy, like a converted collection.
 *
 * <p><b>A converted collection is a copy.</b> When an element changes, the callee gets a new collection: an
 * {@code Object}-slot argument that the callee fills or changes (an in/out parameter) is not reflected in the caller's
 * collection, and changes to a returned copy do not reach the engine's collection. Only an unchanged collection is
 * passed as the same instance.
 *
 * <p><b>Values.</b> {@link #registerValue} registers a pair with value semantics (typed values, variable maps,
 * models): each conversion builds a new object and nothing is cached, so a mutable value changed after one conversion
 * is converted again with its changes instead of returning a stale earlier copy.
 *
 * <p><b>The most specific mapping.</b> A typed conversion uses the mapping of the requested type, unless the value's
 * runtime class has a more specific mapping whose target is still of the requested type: a foreign enum constant in a
 * slot typed with the interface it implements ({@code Permissions.READ} as a {@code Permission}) converts to the
 * Operaton constant, not to an interface facade. When two such mappings are unrelated, the requested type's mapping
 * is used.
 *
 * <p><b>Lock order.</b> {@code Registrations.registerAll()} (with {@code HandwrittenRegistrations.registerAll()} at
 * its end) runs while the registry lock is held. It must only call {@link #register}, {@link #registerValue},
 * {@link Exceptions#register} and {@link Exceptions#addStateCopier} (taking the registry lock, then the cache lock, then
 * {@code Exceptions}' own lock, always in this order; {@code Exceptions} never takes a {@code Bridge} lock while holding
 * its own, and the state copiers are a lock-free list), never a conversion from another thread; a
 * conversion on the loading thread is a no-op for the load. Classes it initializes on the way ({@code Values}, whose
 * static initializer reads the value type constants and checks for Spin with {@code Class.forName(name, false, ...)},
 * {@code Models}, {@code SpinConversions}, the hand-written foreign types) must not convert or wait for another thread
 * either. The static initializer of {@code Registrations} must not wait for another thread that converts, or the two
 * deadlock.
 */
public final class Bridge {

    private static final String REGISTRATIONS_CLASS =
            "io.github.kthoms.operaton.plugin.fluxnovabridge.core.Registrations";

    private static final Object LOCK = new Object();
    private static final ConcurrentHashMap<Class<?>, Mapping> BY_FOREIGN = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Class<?>, Mapping> BY_OPERATON = new ConcurrentHashMap<>();
    /**
     * The caches keyed by runtime class, per direction. All keys are weak, so a class loader whose classes passed the
     * bridge can still go away; all are cleared on every registration and guarded by {@link #CACHE_LOCK}, together
     * with {@link #registrationGeneration}.
     *
     * <ul>
     *   <li>runtime class → the mapping of its most specific registered type (hits only);
     *   <li>runtime class → requested type → the mapping a typed conversion uses;
     *   <li>runtime classes with no mapping.
     * </ul>
     */
    private static final Object CACHE_LOCK = new Object();

    private static final Map<Class<?>, Mapping> FOREIGN_BY_RUNTIME_CLASS = new WeakHashMap<>();
    private static final Map<Class<?>, Mapping> OPERATON_BY_RUNTIME_CLASS = new WeakHashMap<>();
    private static final Map<Class<?>, Map<Class<?>, Mapping>> TYPED_TO_FOREIGN = new WeakHashMap<>();
    private static final Map<Class<?>, Map<Class<?>, Mapping>> TYPED_TO_OPERATON = new WeakHashMap<>();
    private static final Map<Class<?>, Boolean> UNMAPPED_TO_FOREIGN = new WeakHashMap<>();
    private static final Map<Class<?>, Boolean> UNMAPPED_TO_OPERATON = new WeakHashMap<>();
    /** Bumped by every registration: a lookup computed before it is not cached after it. */
    private static long registrationGeneration;

    private static volatile boolean registrationsLoaded;
    private static IllegalStateException registrationsFailure;
    private static Thread loadingThread;
    /** Registrations classes whose {@code registerAll()} completed: never run twice, not even after a test reset. */
    private static final Set<String> COMPLETED_REGISTRATIONS = new java.util.HashSet<>();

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
        register(foreignType, operatonType, toForeign, toOperaton, true, false);
    }

    /**
     * Registers the placeholder of a hand-written engine type that has no facade yet: converting to or from exactly
     * {@code foreignType} fails with {@link NotImplemented}, but the placeholder never takes over the conversion of an
     * engine object to an interface slot ({@code ProcessDefinition}) that has its own mapping, which an engine entity
     * would otherwise reach through it.
     *
     * @throws IllegalStateException if either type is already registered
     */
    public static void registerPlaceholder(
            Class<?> foreignType,
            Class<?> operatonType,
            Function<Object, Object> toForeign,
            Function<Object, Object> toOperaton) {
        register(foreignType, operatonType, toForeign, toOperaton, true, true);
    }

    /**
     * Registers the facade of a hand-written engine entity that backs only what the extensions call on the entity
     * type itself ({@code ExecutionEntity}, {@code EventSubscriptionEntity}): like a placeholder, it serves a request
     * for its own type (or an unmapped supertype of it), never an interface slot the entity implements that has its
     * own mapping ({@code ProcessInstance}, {@code EventSubscription}), so those keep their full facades. Cached like
     * {@link #register}.
     *
     * @throws IllegalStateException if either type is already registered
     */
    public static void registerOwnTypeOnly(
            Class<?> foreignType,
            Class<?> operatonType,
            Function<Object, Object> toForeign,
            Function<Object, Object> toOperaton) {
        register(foreignType, operatonType, toForeign, toOperaton, true, true);
    }

    /**
     * Registers a mapping pair with value semantics: every conversion calls the function again, nothing is cached (see
     * the class comment).
     *
     * @throws IllegalStateException if either type is already registered
     */
    public static void registerValue(
            Class<?> foreignType,
            Class<?> operatonType,
            Function<Object, Object> toForeign,
            Function<Object, Object> toOperaton) {
        register(foreignType, operatonType, toForeign, toOperaton, false, false);
    }

    private static void register(
            Class<?> foreignType,
            Class<?> operatonType,
            Function<Object, Object> toForeign,
            Function<Object, Object> toOperaton,
            boolean cached,
            boolean ownTypeOnly) {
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
            Mapping mapping = new Mapping(foreignType, operatonType, toForeign, toOperaton, cached, ownTypeOnly);
            BY_FOREIGN.put(foreignType, mapping);
            BY_OPERATON.put(operatonType, mapping);
            synchronized (CACHE_LOCK) {
                registrationGeneration++;
                FOREIGN_BY_RUNTIME_CLASS.clear();
                OPERATON_BY_RUNTIME_CLASS.clear();
                TYPED_TO_FOREIGN.clear();
                TYPED_TO_OPERATON.clear();
                UNMAPPED_TO_FOREIGN.clear();
                UNMAPPED_TO_OPERATON.clear();
            }
        }
    }

    /**
     * Whether a mapping is registered for exactly this foreign type (registration-time checks, and the engine wiring's
     * check whether a parameter of a foreign type can be converted). Does not load the registrations.
     */
    public static boolean isRegistered(Class<?> foreignType) {
        return BY_FOREIGN.containsKey(foreignType);
    }

    /**
     * Whether a slot of this foreign type can be served: a mapping is registered for the type itself or for a
     * subtype of it (a {@code ScopeImpl} slot is served by the {@code ActivityImpl} and the process definition
     * mappings). For the class-level checks over the bridged signatures; does not load the registrations.
     */
    static boolean isServed(Class<?> foreignType) {
        for (Class<?> registered : BY_FOREIGN.keySet()) {
            if (foreignType.isAssignableFrom(registered)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Converts an Operaton object to {@code foreignType}.
     *
     * @return {@code null} for {@code null}; an already-foreign object or a reverse adapter's foreign target unwrapped,
     *     never double-wrapped; otherwise the cached facade. An array of a bridged type ({@code ActivityInstance[]},
     *     an {@code Object[]} source) is converted element by element into a new array of {@code foreignType}'s
     *     component type: a copy, so a write to it does not reach the source array; a {@code null} element stays
     *     {@code null}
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
        if (foreignType.isArray() && operaton instanceof Object[] source) {
            return foreignType.cast(convertArray(source, foreignType.getComponentType(), true));
        }
        if (operaton instanceof Adapter<?> adapter && foreignType.isInstance(adapter.unwrap())) {
            return foreignType.cast(adapter.unwrap());
        }
        Mapping mapping = typedMapping(operaton.getClass(), foreignType, true);
        if (mapping == null) {
            throw new IllegalStateException("no bridge mapping for " + foreignType.getName());
        }
        if (!mapping.operatonType.isInstance(operaton)) {
            throw new IllegalArgumentException(operaton.getClass().getName() + " is not a "
                    + mapping.operatonType.getName() + ", cannot convert it to " + foreignType.getName());
        }
        return foreignType.cast(
                mapping.cached
                        ? mapping.foreignCache.computeIfAbsent(operaton, mapping.toForeign::apply)
                        : mapping.toForeign.apply(operaton));
    }

    /**
     * Converts a foreign object to {@code operatonType}.
     *
     * @return {@code null} for {@code null}; an already-Operaton object or a facade's Operaton target unwrapped,
     *     never double-wrapped; otherwise the cached reverse adapter. An array of a bridged type is converted element
     *     by element into a new array (a copy; a {@code null} element stays {@code null})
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
        if (operatonType.isArray() && foreign instanceof Object[] source) {
            return operatonType.cast(convertArray(source, operatonType.getComponentType(), false));
        }
        if (foreign instanceof Adapter<?> adapter && operatonType.isInstance(adapter.unwrap())) {
            return operatonType.cast(adapter.unwrap());
        }
        Mapping mapping = typedMapping(foreign.getClass(), operatonType, false);
        if (mapping == null) {
            throw new IllegalStateException("no bridge mapping for " + operatonType.getName());
        }
        if (!mapping.foreignType.isInstance(foreign)) {
            throw new IllegalArgumentException(foreign.getClass().getName() + " is not a "
                    + mapping.foreignType.getName() + ", cannot convert it to " + operatonType.getName());
        }
        return operatonType.cast(
                mapping.cached
                        ? mapping.operatonCache.computeIfAbsent(foreign, mapping.toOperaton::apply)
                        : mapping.toOperaton.apply(foreign));
    }

    /**
     * Converts an Operaton {@code List} or {@code Set} (each element) or {@code Map} (each value) into a new mutable
     * copy whose elements are converted to {@code foreignElementType} with {@link #toForeign(Object, Class)}. Generated
     * code uses it when the signature names a bridged element type ({@code List<ProcessInstance>}): an engine object
     * that implements several mapped interfaces (an execution entity is a {@code DelegateExecution} and a
     * {@code ProcessInstance}) converts to the one the signature names instead of failing as ambiguous.
     *
     * @return {@code null} for {@code null}
     * @throws IllegalArgumentException if {@code operaton} is not of {@code kind}, or {@code kind} is not {@code List},
     *     {@code Set} or {@code Map}
     */
    public static <C> C toForeign(Object operaton, Class<C> kind, Class<?> foreignElementType) {
        Objects.requireNonNull(foreignElementType, "foreignElementType");
        return kind.cast(typedCollection(operaton, kind, e -> toForeign(e, foreignElementType)));
    }

    /** The reverse of {@link #toForeign(Object, Class, Class)}: elements convert to {@code operatonElementType}. */
    public static <C> C toOperaton(Object foreign, Class<C> kind, Class<?> operatonElementType) {
        Objects.requireNonNull(operatonElementType, "operatonElementType");
        return kind.cast(typedCollection(foreign, kind, e -> toOperaton(e, operatonElementType)));
    }

    private static Object typedCollection(Object value, Class<?> kind, Function<Object, Object> convert) {
        Objects.requireNonNull(kind, "kind");
        if (value == null) {
            return null;
        }
        if (kind == List.class && value instanceof List<?> list) {
            List<Object> out = new ArrayList<>(list.size());
            for (Object element : list) {
                out.add(convert.apply(element));
            }
            return out;
        }
        if (kind == Set.class && value instanceof Set<?> set) {
            Set<Object> out = new LinkedHashSet<>();
            for (Object element : set) {
                out.add(convert.apply(element));
            }
            return out;
        }
        if (kind == Map.class && value instanceof Map<?, ?> map) {
            Map<Object, Object> out = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                out.put(entry.getKey(), convert.apply(entry.getValue()));
            }
            return out;
        }
        throw new IllegalArgumentException(value.getClass().getName() + " is not a " + kind.getName()
                + " (element-typed conversion takes List, Set or Map)");
    }

    /**
     * Loads the generated registrations once, thread-safe and idempotent. Also called by {@link Exceptions}, and by the
     * engine plugin at {@code preInit}, so a broken registration fails the engine startup instead of the first
     * conversion.
     *
     * @throws IllegalStateException if the generated class is present and its {@code registerAll()} failed (now or on
     *     an earlier call)
     */
    public static void ensureRegistered() {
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
            if (COMPLETED_REGISTRATIONS.contains(className)) {
                // registered before a test reset: its mappings are still in place, a second run would fail
                registrationsLoaded = true;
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
            COMPLETED_REGISTRATIONS.add(className);
            registrationsLoaded = true;
        }
    }

    private static IllegalStateException rethrowFailure() {
        return new IllegalStateException(registrationsFailure.getMessage(), registrationsFailure.getCause());
    }

    /** Test seam: forgets the load state (not the registered mappings, nor which classes completed). */
    static void resetRegistrationsForTests() {
        synchronized (LOCK) {
            registrationsLoaded = false;
            registrationsFailure = null;
            loadingThread = null;
        }
    }

    /**
     * Converts the elements of an array to {@code componentType} into a new array of that type: an array of a bridged
     * type ({@code ActivityInstance[]}) crosses like a list of them, as a copy.
     */
    private static Object convertArray(Object[] source, Class<?> componentType, boolean toForeign) {
        Object[] out = (Object[]) java.lang.reflect.Array.newInstance(componentType, source.length);
        for (int i = 0; i < source.length; i++) {
            out[i] = toForeign ? toForeign(source[i], componentType) : toOperaton(source[i], componentType);
        }
        return out;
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

    /**
     * The mapping a typed conversion of a {@code runtimeClass} value to {@code requested} uses: the requested type's
     * mapping, or a more specific one of the runtime class whose target is a subtype of {@code requested} (see the class
     * comment); {@code null} when there is none.
     *
     * <p>Every applicable mapping is collected (its source is a supertype of the runtime class, its target a subtype of
     * the requested type); the maximal ones are those no other applicable mapping is more specific than. A single
     * maximal mapping that is at least as specific as the requested type's is used; otherwise (none, or several
     * unrelated ones) the requested type's mapping. The result does not depend on the registry's iteration order.
     */
    private static Mapping typedMapping(Class<?> runtimeClass, Class<?> requested, boolean toForeign) {
        Map<Class<?>, Map<Class<?>, Mapping>> cache = toForeign ? TYPED_TO_FOREIGN : TYPED_TO_OPERATON;
        long generation;
        synchronized (CACHE_LOCK) {
            Map<Class<?>, Mapping> known = cache.get(runtimeClass);
            Mapping hit = known == null ? null : known.get(requested);
            if (hit != null) {
                return hit;
            }
            generation = registrationGeneration;
        }
        Mapping best = (toForeign ? BY_FOREIGN : BY_OPERATON).get(requested);
        List<Mapping> applicable = new ArrayList<>();
        for (Mapping candidate : (toForeign ? BY_OPERATON : BY_FOREIGN).values()) {
            Class<?> source = source(candidate, toForeign);
            Class<?> target = toForeign ? candidate.foreignType : candidate.operatonType;
            // a placeholder or own-type-only facade serves only a request for its own type, never an interface slot
            // that is mapped otherwise
            if (candidate != best
                    && !(candidate.ownTypeOnly && best != null)
                    && source.isAssignableFrom(runtimeClass)
                    && requested.isAssignableFrom(target)) {
                applicable.add(candidate);
            }
        }
        List<Mapping> maximal = maximal(applicable, toForeign);
        if (maximal.size() == 1) {
            Class<?> specificSource = source(maximal.get(0), toForeign);
            if (best == null || source(best, toForeign).isAssignableFrom(specificSource)) {
                best = maximal.get(0);
            }
        }
        if (best != null) {
            synchronized (CACHE_LOCK) {
                if (generation == registrationGeneration) { // no registration since the scan began
                    cache.computeIfAbsent(runtimeClass, c -> new WeakHashMap<>())
                            .put(requested, best);
                }
            }
        }
        return best;
    }

    /** The mappings of {@code applicable} no other one is more specific than (by source type); order independent. */
    private static List<Mapping> maximal(List<Mapping> applicable, boolean toForeign) {
        List<Mapping> maximal = new ArrayList<>();
        for (Mapping candidate : applicable) {
            Class<?> source = source(candidate, toForeign);
            boolean dominated = false;
            for (Mapping other : applicable) {
                Class<?> otherSource = source(other, toForeign);
                if (otherSource != source && source.isAssignableFrom(otherSource)) {
                    dominated = true; // other is more specific
                    break;
                }
            }
            if (!dominated) {
                maximal.add(candidate);
            }
        }
        return maximal;
    }

    private static Class<?> source(Mapping mapping, boolean toForeign) {
        return toForeign ? mapping.operatonType : mapping.foreignType;
    }

    /** The mapping whose type (Operaton side when {@code toForeign}, else foreign side) is the most specific supertype. */
    private static Mapping resolveByRuntimeClass(Class<?> runtimeClass, boolean toForeign) {
        Map<Class<?>, Mapping> resolved = toForeign ? OPERATON_BY_RUNTIME_CLASS : FOREIGN_BY_RUNTIME_CLASS;
        Map<Class<?>, Boolean> unmapped = toForeign ? UNMAPPED_TO_FOREIGN : UNMAPPED_TO_OPERATON;
        long generation;
        synchronized (CACHE_LOCK) {
            Mapping known = resolved.get(runtimeClass);
            if (known != null) {
                return known;
            }
            if (unmapped.containsKey(runtimeClass)) {
                return null;
            }
            generation = registrationGeneration;
        }
        List<Mapping> applicable = new ArrayList<>();
        for (Mapping candidate : (toForeign ? BY_OPERATON : BY_FOREIGN).values()) {
            if (source(candidate, toForeign).isAssignableFrom(runtimeClass)) {
                applicable.add(candidate);
            }
        }
        // unlike typedMapping, an own-type-only facade does serve an untyped slot: it is the only unambiguous choice
        // (an Operaton ExecutionEntity is both a DelegateExecution and a ProcessInstance), see NotYetMappedTest
        List<Mapping> maximal = maximal(applicable, toForeign);
        if (maximal.size() > 1) {
            List<String> names = new ArrayList<>();
            for (Mapping m : maximal) {
                names.add(source(m, toForeign).getName());
            }
            names.sort(null);
            throw new IllegalStateException(
                    "ambiguous bridge mapping for " + runtimeClass.getName() + ": " + String.join(" and ", names));
        }
        Mapping best = maximal.isEmpty() ? null : maximal.get(0);
        synchronized (CACHE_LOCK) {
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
        /** {@code false} for {@link #registerValue}: every conversion builds a new object. */
        final boolean cached;
        /**
         * A {@link #registerPlaceholder} or {@link #registerOwnTypeOnly} mapping: serves only a request for its own
         * type.
         */
        final boolean ownTypeOnly;

        Mapping(
                Class<?> foreignType,
                Class<?> operatonType,
                Function<Object, Object> toForeign,
                Function<Object, Object> toOperaton,
                boolean cached,
                boolean ownTypeOnly) {
            this.cached = cached;
            this.ownTypeOnly = ownTypeOnly;
            this.foreignType = foreignType;
            this.operatonType = operatonType;
            this.toForeign = toForeign;
            this.toOperaton = toOperaton;
        }
    }
}
