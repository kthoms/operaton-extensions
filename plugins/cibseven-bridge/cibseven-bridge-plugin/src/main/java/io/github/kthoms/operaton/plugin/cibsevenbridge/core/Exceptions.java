/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.core;

import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Translates engine exceptions at the boundary. Exceptions cross it only through this class.
 *
 * <p>Pairs are registered with {@link #register} (the generated {@code Registrations.registerAll()} does so, like for
 * {@link Bridge#register}). A translated exception keeps the message, has the original as its cause and copies the
 * original's stack trace.
 *
 * <p>An engine exception is a registered class, or a subclass declared in the package of the nearest registered
 * superclass or a subpackage of it; an unregistered engine subclass maps to the nearest registered superclass. Every
 * other exception (a user's own exception, even one extending an engine exception, a plain
 * {@code RuntimeException}, a checked exception) passes through unchanged and identical.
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

    /** Translates an Operaton engine exception to its foreign counterpart; any other exception is returned as is. */
    public static RuntimeException toForeign(RuntimeException exception) {
        Objects.requireNonNull(exception, "exception");
        Bridge.ensureRegistered();
        Pair<?, ?> pair = nearest(BY_OPERATON, exception.getClass());
        return pair == null ? exception : translate(exception, pair.toForeign);
    }

    /**
     * Translates a foreign engine exception to its Operaton counterpart; any other exception, checked ones included,
     * is returned as is.
     */
    public static Exception toOperaton(Exception exception) {
        Objects.requireNonNull(exception, "exception");
        if (!(exception instanceof RuntimeException)) {
            return exception;
        }
        Bridge.ensureRegistered();
        Pair<?, ?> pair = nearest(BY_FOREIGN, exception.getClass());
        return pair == null ? exception : translate((RuntimeException) exception, pair.toOperaton);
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
        return result;
    }

    /** The pair of the nearest registered superclass, if the class counts as an engine exception of it. */
    private static Pair<?, ?> nearest(ConcurrentHashMap<Class<?>, Pair<?, ?>> map, Class<?> type) {
        for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
            Pair<?, ?> pair = map.get(c);
            if (pair != null) {
                return c == type || inPackageTreeOf(type, c) ? pair : null;
            }
        }
        return null;
    }

    private static boolean inPackageTreeOf(Class<?> type, Class<?> mapped) {
        String root = mapped.getPackageName();
        String pkg = type.getPackageName();
        return pkg.equals(root) || pkg.startsWith(root + ".");
    }

    private record Pair<F extends RuntimeException, O extends RuntimeException>(
            Class<F> foreignType, Class<O> operatonType, Factory<O, F> toForeign, Factory<F, O> toOperaton) {}
}
