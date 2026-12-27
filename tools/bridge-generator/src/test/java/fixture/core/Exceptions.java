/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package fixture.core;

import java.util.LinkedHashMap;
import java.util.Map;

/** Test stand-in for the bridge runtime core's {@code Exceptions} (same public API, exact-class lookup plus superclasses). */
public final class Exceptions {

    @FunctionalInterface
    public interface Factory<S extends RuntimeException, T extends RuntimeException> {
        T create(S source, String message, Throwable cause);
    }

    private static final Map<Class<?>, Factory<?, ?>> TO_FOREIGN = new LinkedHashMap<>();
    private static final Map<Class<?>, Factory<?, ?>> TO_OPERATON = new LinkedHashMap<>();

    private Exceptions() {}

    static synchronized void reset() {
        TO_FOREIGN.clear();
        TO_OPERATON.clear();
    }

    public static synchronized <F extends RuntimeException, O extends RuntimeException> void register(
            Class<F> foreignType, Class<O> operatonType, Factory<O, F> toForeign, Factory<F, O> toOperaton) {
        if (TO_OPERATON.containsKey(foreignType) || TO_FOREIGN.containsKey(operatonType)) {
            throw new IllegalStateException("registered twice: " + foreignType.getName());
        }
        TO_FOREIGN.put(operatonType, toForeign);
        TO_OPERATON.put(foreignType, toOperaton);
    }

    public static synchronized RuntimeException toForeign(RuntimeException e) {
        return translate(e, TO_FOREIGN);
    }

    public static synchronized Exception toOperaton(Exception e) {
        return e instanceof RuntimeException r ? translate(r, TO_OPERATON) : e;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static RuntimeException translate(RuntimeException e, Map<Class<?>, Factory<?, ?>> map) {
        for (Class<?> c = e.getClass(); c != null; c = c.getSuperclass()) {
            Factory f = map.get(c);
            if (f != null) {
                return (RuntimeException) f.create(e, e.getMessage(), e);
            }
        }
        return e;
    }
}
