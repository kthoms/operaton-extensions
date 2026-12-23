/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.core;

import java.util.List;
import java.util.Objects;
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
 * <p>An engine exception is a registered class, or a subclass declared in the platform's engine root package
 * ({@code org.operaton.bpm.engine} resp. {@code org.cibseven.bpm.engine}) or below it; an unregistered engine
 * subclass maps to the nearest registered superclass, wherever in the engine tree that superclass lives. Every other
 * exception (a user's own exception, even one extending an engine exception, a plain {@code RuntimeException}, a
 * checked exception) passes through unchanged and identical.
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

    private static volatile String operatonEngineRoot = "org.operaton.bpm.engine";
    private static volatile String foreignEngineRoot = "org.cibseven.bpm.engine";

    private Exceptions() {}

    /** Test seam: sets the engine root packages, so fixtures can live outside the real engine packages. */
    static void setEngineRoots(String foreignRoot, String operatonRoot) {
        foreignEngineRoot = Objects.requireNonNull(foreignRoot, "foreignRoot");
        operatonEngineRoot = Objects.requireNonNull(operatonRoot, "operatonRoot");
    }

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
        Pair<?, ?> pair = nearest(BY_OPERATON, exception.getClass(), operatonEngineRoot);
        return pair == null ? exception : translate(exception, pair.toForeign);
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
        Pair<?, ?> pair = nearest(BY_FOREIGN, exception.getClass(), foreignEngineRoot);
        return pair == null ? exception : translate(exception, pair.toOperaton);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static RuntimeException translate(RuntimeException source, Factory factory) {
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
        return result;
    }

    /**
     * The pair of the nearest registered class in {@code type}'s hierarchy; a class that is not itself registered
     * must be declared in the engine root package or below, or it is not an engine exception ({@code null}).
     */
    private static Pair<?, ?> nearest(ConcurrentHashMap<Class<?>, Pair<?, ?>> map, Class<?> type, String root) {
        Pair<?, ?> exact = map.get(type);
        if (exact != null) {
            return exact;
        }
        String pkg = type.getPackageName();
        if (!pkg.equals(root) && !pkg.startsWith(root + ".")) {
            return null;
        }
        for (Class<?> c = type.getSuperclass(); c != null && c != Object.class; c = c.getSuperclass()) {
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
