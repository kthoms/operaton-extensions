/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.core;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiConsumer;

/**
 * Translates engine exceptions at the boundary. Exceptions cross it only through this class.
 *
 * <p>Pairs are registered with {@link #register} (the generated {@code Registrations.registerAll()} does so, like for
 * {@link Bridge#register}). A translated exception keeps the message, has the original as its cause and copies the
 * original's stack trace.
 *
 * <p>An engine exception is a registered class or a subclass of one, wherever the subclass is declared: an unregistered
 * subclass maps to the nearest registered superclass, so an extension's own exception extending the engine's base
 * exception reaches the other side as the counterpart base exception with the original as its cause. Such a
 * <em>wrapper</em> is remembered (weakly, by identity): when it crosses back, the translation returns the identical
 * original, so the extension's own type survives a round trip. A plain exception that merely has the original as its
 * cause is not a wrapper made here and is translated like any other. Every other exception (a plain
 * {@code RuntimeException}, a checked exception, one with no registered superclass) passes through unchanged and
 * identical.
 *
 * <p>Suppressed exceptions of the source are not copied: the source itself is the cause and carries them.
 *
 * <p>State that every pair shares (the error code of the engine's base exception) is copied by the functions added
 * with {@link #addStateCopier}, after each translation, so the per-pair factories need not repeat it.
 */
public final class Exceptions {

    /**
     * Builds the translated exception.
     *
     * @param <S> the exception being translated
     * @param <T> the exception built
     */
    @FunctionalInterface
    public interface Factory<S extends RuntimeException, T extends RuntimeException> {
        /**
         * @param source the exception being translated, for extra state such as an error code
         * @param message the source's message
         * @param cause the source; the result must carry it as its cause (checked after the call)
         */
        T create(S source, String message, Throwable cause);
    }

    private static final ConcurrentHashMap<Class<?>, Pair<?, ?>> BY_FOREIGN = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Class<?>, Pair<?, ?>> BY_OPERATON = new ConcurrentHashMap<>();
    private static final Object LOCK = new Object();
    private static final List<BiConsumer<RuntimeException, RuntimeException>> STATE_COPIERS =
            new CopyOnWriteArrayList<>();

    /** Wrappers made for an extension's own subclass, by wrapper identity: the original they stand for. */
    private static final Map<RuntimeException, RuntimeException> OPERATON_WRAPPERS =
            Collections.synchronizedMap(new WeakHashMap<>());

    private static final Map<RuntimeException, RuntimeException> FOREIGN_WRAPPERS =
            Collections.synchronizedMap(new WeakHashMap<>());

    private Exceptions() {}

    /**
     * Registers an exception pair.
     *
     * @param foreignType the foreign engine exception
     * @param operatonType the Operaton engine exception
     * @param toForeign builds the foreign exception from an Operaton one
     * @param toOperaton builds the Operaton exception from a foreign one
     * @throws IllegalStateException if either type is already registered
     */
    public static <F extends RuntimeException, O extends RuntimeException> void register(
            Class<F> foreignType, Class<O> operatonType, Factory<O, F> toForeign, Factory<F, O> toOperaton) {
        Objects.requireNonNull(foreignType, "foreignType");
        Objects.requireNonNull(operatonType, "operatonType");
        Objects.requireNonNull(toForeign, "toForeign");
        Objects.requireNonNull(toOperaton, "toOperaton");
        synchronized (LOCK) {
            if (BY_FOREIGN.containsKey(foreignType)) {
                throw new IllegalStateException("exception mapping registered twice for " + foreignType.getName());
            }
            if (BY_OPERATON.containsKey(operatonType)) {
                throw new IllegalStateException("exception mapping registered twice for " + operatonType.getName());
            }
            Pair<F, O> pair = new Pair<>(foreignType, operatonType, toForeign, toOperaton);
            BY_FOREIGN.put(foreignType, pair);
            BY_OPERATON.put(operatonType, pair);
        }
    }

    /**
     * Adds a function called after every translation with the source and the translated exception, in both directions,
     * to copy state every pair shares; it decides by type which pairs it applies to.
     */
    public static void addStateCopier(BiConsumer<RuntimeException, RuntimeException> copier) {
        STATE_COPIERS.add(Objects.requireNonNull(copier, "copier"));
    }

    /** Translates an Operaton engine exception to its foreign counterpart; any other exception is returned as is. */
    public static RuntimeException toForeign(RuntimeException exception) {
        Objects.requireNonNull(exception, "exception");
        Bridge.ensureRegistered();
        RuntimeException original = OPERATON_WRAPPERS.get(exception);
        if (original != null) {
            return original;
        }
        Pair<?, ?> pair = nearest(BY_OPERATON, exception.getClass());
        return pair == null ? exception : translate(exception, pair, FOREIGN_WRAPPERS, pair.toForeign);
    }

    /**
     * Translates a foreign engine exception to its Operaton counterpart; any other exception, checked ones included,
     * is returned as is.
     */
    public static Exception toOperaton(Exception exception) {
        Objects.requireNonNull(exception, "exception");
        if (!(exception instanceof RuntimeException runtime)) {
            return exception;
        }
        return toOperaton(runtime);
    }

    /** {@link #toOperaton(Exception)} for an unchecked exception: the result is unchecked too, so it can be thrown as is. */
    public static RuntimeException toOperaton(RuntimeException exception) {
        Objects.requireNonNull(exception, "exception");
        Bridge.ensureRegistered();
        RuntimeException original = FOREIGN_WRAPPERS.get(exception);
        if (original != null) {
            return original;
        }
        Pair<?, ?> pair = nearest(BY_FOREIGN, exception.getClass());
        return pair == null ? exception : translate(exception, pair, OPERATON_WRAPPERS, pair.toOperaton);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static RuntimeException translate(
            RuntimeException source,
            Pair<?, ?> pair,
            Map<RuntimeException, RuntimeException> wrappers,
            Factory factory) {
        RuntimeException result = (RuntimeException) factory.create(source, source.getMessage(), source);
        if (result == null) {
            throw new IllegalStateException(
                    "exception factory returned null for " + source.getClass().getName());
        }
        if (result.getCause() != source) {
            throw new IllegalStateException(
                    "exception factory for " + source.getClass().getName() + " must pass the original as the cause of "
                            + result.getClass().getName());
        }
        result.setStackTrace(source.getStackTrace());
        for (BiConsumer<RuntimeException, RuntimeException> copier : STATE_COPIERS) {
            copier.accept(source, result);
        }
        boolean registeredClass = source.getClass() == pair.foreignType || source.getClass() == pair.operatonType;
        if (!registeredClass) {
            wrappers.put(result, source);
        }
        return result;
    }

    /** The pair of the nearest registered class in {@code type}'s hierarchy (itself included); {@code null} if none. */
    private static Pair<?, ?> nearest(ConcurrentHashMap<Class<?>, Pair<?, ?>> map, Class<?> type) {
        for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
            Pair<?, ?> pair = map.get(c);
            if (pair != null) {
                return pair;
            }
        }
        return null;
    }

    private record Pair<F extends RuntimeException, O extends RuntimeException>(
            Class<F> foreignType, Class<O> operatonType, Factory<O, F> toForeign, Factory<F, O> toOperaton) {}
}
