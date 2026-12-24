/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package fixture.core;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Test stand-in for the bridge runtime core's {@code Bridge}: the same public API ({@code register},
 * {@code toForeign}, {@code toOperaton}, {@code Object.class} meaning by runtime class), a strong identity cache,
 * element-wise collection conversion, and a
 * {@link #reset()} for tests.
 */
public final class Bridge {
    private static final Map<Class<?>, Mapping> BY_FOREIGN = new LinkedHashMap<>();
    private static final Map<Class<?>, Mapping> BY_OPERATON = new LinkedHashMap<>();

    private Bridge() {}

    public static synchronized void reset() {
        BY_FOREIGN.clear();
        BY_OPERATON.clear();
        Exceptions.reset();
    }

    public static synchronized void register(
            Class<?> foreignType,
            Class<?> operatonType,
            Function<Object, Object> toForeign,
            Function<Object, Object> toOperaton) {
        if (BY_FOREIGN.containsKey(foreignType) || BY_OPERATON.containsKey(operatonType)) {
            throw new IllegalStateException("registered twice: " + foreignType.getName());
        }
        Mapping m = new Mapping(foreignType, operatonType, toForeign, toOperaton);
        BY_FOREIGN.put(foreignType, m);
        BY_OPERATON.put(operatonType, m);
    }

    public static synchronized boolean isRegistered(Class<?> foreignType) {
        return BY_FOREIGN.containsKey(foreignType);
    }

    public static synchronized <F> F toForeign(Object operaton, Class<F> foreignType) {
        if (operaton == null) {
            return null;
        }
        if (foreignType == Object.class) {
            return foreignType.cast(dynamic(operaton, true));
        }
        if (foreignType.isArray() && operaton instanceof Object[] array) {
            return foreignType.cast(convertArray(array, foreignType.getComponentType(), true));
        }
        Object c = convertCollection(operaton, foreignType, true);
        if (c != null) {
            return foreignType.cast(c);
        }
        if (foreignType.isInstance(operaton)) {
            return foreignType.cast(operaton);
        }
        if (operaton instanceof Adapter<?> a && foreignType.isInstance(a.unwrap())) {
            return foreignType.cast(a.unwrap());
        }
        Mapping m = BY_FOREIGN.get(foreignType);
        if (m == null) {
            throw new IllegalStateException("no bridge mapping for " + foreignType.getName());
        }
        return foreignType.cast(m.foreignCache.computeIfAbsent(operaton, m.toForeign));
    }

    public static synchronized <O> O toOperaton(Object foreign, Class<O> operatonType) {
        if (foreign == null) {
            return null;
        }
        if (operatonType == Object.class) {
            return operatonType.cast(dynamic(foreign, false));
        }
        if (operatonType.isArray() && foreign instanceof Object[] array) {
            return operatonType.cast(convertArray(array, operatonType.getComponentType(), false));
        }
        Object c = convertCollection(foreign, operatonType, false);
        if (c != null) {
            return operatonType.cast(c);
        }
        if (operatonType.isInstance(foreign)) {
            return operatonType.cast(foreign);
        }
        if (foreign instanceof Adapter<?> a && operatonType.isInstance(a.unwrap())) {
            return operatonType.cast(a.unwrap());
        }
        Mapping m = BY_OPERATON.get(operatonType);
        if (m == null) {
            throw new IllegalStateException("no bridge mapping for " + operatonType.getName());
        }
        return operatonType.cast(m.operatonCache.computeIfAbsent(foreign, m.toOperaton));
    }

    /** A {@code List}/{@code Set} (elements) or {@code Map} (values) whose elements convert to {@code elementType}. */
    public static synchronized <C> C toForeign(Object operaton, Class<C> kind, Class<?> elementType) {
        return kind.cast(typedCollection(operaton, kind, e -> toForeign(e, elementType)));
    }

    public static synchronized <C> C toOperaton(Object foreign, Class<C> kind, Class<?> elementType) {
        return kind.cast(typedCollection(foreign, kind, e -> toOperaton(e, elementType)));
    }

    private static Object typedCollection(Object value, Class<?> kind, Function<Object, Object> convert) {
        if (value == null) {
            return null;
        }
        if (kind == List.class && value instanceof List<?> list) {
            List<Object> out = new ArrayList<>();
            list.forEach(e -> out.add(convert.apply(e)));
            return out;
        }
        if (kind == Set.class && value instanceof Set<?> set) {
            Set<Object> out = new LinkedHashSet<>();
            set.forEach(e -> out.add(convert.apply(e)));
            return out;
        }
        if (kind == Map.class && value instanceof Map<?, ?> map) {
            Map<Object, Object> out = new LinkedHashMap<>();
            map.forEach((k, e) -> out.put(k, convert.apply(e)));
            return out;
        }
        throw new IllegalArgumentException(value.getClass().getName() + " is not a " + kind.getName());
    }

    private static Object convertArray(Object[] array, Class<?> component, boolean toForeign) {
        Object[] out = (Object[]) java.lang.reflect.Array.newInstance(component, array.length);
        for (int i = 0; i < array.length; i++) {
            out[i] = toForeign ? toForeign(array[i], component) : toOperaton(array[i], component);
        }
        return out;
    }

    private static Object convertCollection(Object value, Class<?> kind, boolean toForeign) {
        if (kind == List.class && value instanceof List<?> list) {
            List<Object> out = new ArrayList<>();
            for (Object e : list) {
                out.add(element(e, toForeign));
            }
            return out;
        }
        if (kind == Set.class && value instanceof Set<?> set) {
            Set<Object> out = new LinkedHashSet<>();
            for (Object e : set) {
                out.add(element(e, toForeign));
            }
            return out;
        }
        if (kind == Map.class && value instanceof Map<?, ?> map) {
            Map<Object, Object> out = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : map.entrySet()) {
                out.put(e.getKey(), element(e.getValue(), toForeign));
            }
            return out;
        }
        return null;
    }

    /** {@code Object.class}: convert by runtime class, List/Set/Map element-wise (keys too, nested), else pass through. */
    private static Object dynamic(Object v, boolean toForeign) {
        if (v == null) {
            return null;
        }
        for (Mapping m : BY_FOREIGN.values()) {
            if (toForeign && m.operatonType.isInstance(v)) {
                return toForeign(v, m.foreignType);
            }
            if (!toForeign && m.foreignType.isInstance(v)) {
                return toOperaton(v, m.operatonType);
            }
        }
        if (v instanceof Map<?, ?> map) {
            Map<Object, Object> out = new LinkedHashMap<>();
            map.forEach((k, e) -> out.put(dynamic(k, toForeign), dynamic(e, toForeign)));
            return out;
        }
        if (v instanceof List<?> list) {
            List<Object> out = new ArrayList<>();
            list.forEach(e -> out.add(dynamic(e, toForeign)));
            return out;
        }
        if (v instanceof Set<?> set) {
            Set<Object> out = new LinkedHashSet<>();
            set.forEach(e -> out.add(dynamic(e, toForeign)));
            return out;
        }
        if (v instanceof java.util.Collection<?>) {
            throw new IllegalStateException(
                    "cannot convert the elements of a " + v.getClass().getName());
        }
        return v;
    }

    private static Object element(Object e, boolean toForeign) {
        if (e == null || e.getClass().getName().startsWith("java.")) {
            return e;
        }
        for (Mapping m : BY_FOREIGN.values()) {
            if (toForeign && m.operatonType.isInstance(e)) {
                return toForeign(e, m.foreignType);
            }
            if (!toForeign && m.foreignType.isInstance(e)) {
                return toOperaton(e, m.operatonType);
            }
        }
        throw new IllegalStateException("no bridge mapping for " + e.getClass().getName());
    }

    private static final class Mapping {
        final Class<?> foreignType;
        final Class<?> operatonType;
        final Function<Object, Object> toForeign;
        final Function<Object, Object> toOperaton;
        final Map<Object, Object> foreignCache = new IdentityHashMap<>();
        final Map<Object, Object> operatonCache = new IdentityHashMap<>();

        Mapping(Class<?> f, Class<?> o, Function<Object, Object> tf, Function<Object, Object> to) {
            foreignType = f;
            operatonType = o;
            toForeign = tf;
            toOperaton = to;
        }
    }
}
