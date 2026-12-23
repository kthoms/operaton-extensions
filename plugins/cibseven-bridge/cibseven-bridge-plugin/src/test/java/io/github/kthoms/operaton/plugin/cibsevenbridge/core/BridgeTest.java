/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class BridgeTest {

    /** Operaton-side fixture object. */
    static final class OpThing {
        final String name;

        OpThing(String name) {
            this.name = name;
        }
    }

    /** Foreign-side fixture type; the facade over an {@link OpThing}. */
    interface ForeignThing {
        String name();
    }

    static final class ThingFacade implements ForeignThing, Adapter<OpThing> {
        private final OpThing target;

        ThingFacade(OpThing target) {
            this.target = target;
        }

        @Override
        public OpThing unwrap() {
            return target;
        }

        @Override
        public String name() {
            return target.name;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Adapter<?> a && unwrap().equals(a.unwrap());
        }

        @Override
        public int hashCode() {
            return unwrap().hashCode();
        }

        @Override
        public String toString() {
            return "ForeignThing[" + unwrap() + "]";
        }
    }

    /** A second pair, wrapping in the reverse direction (Operaton interface over a foreign object). */
    interface OpCallback {
        String call();
    }

    static final class ForeignCallback {
        final String value;

        ForeignCallback(String value) {
            this.value = value;
        }
    }

    static final class CallbackAdapter implements OpCallback, Adapter<ForeignCallback> {
        private final ForeignCallback target;

        CallbackAdapter(ForeignCallback target) {
            this.target = target;
        }

        @Override
        public ForeignCallback unwrap() {
            return target;
        }

        @Override
        public String call() {
            return target.value;
        }
    }

    /** Pair with value-equal targets: equals/hashCode follow the target, identity does not. */
    static final class EqualOp {
        final int id;

        EqualOp(int id) {
            this.id = id;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof EqualOp e && e.id == id;
        }

        @Override
        public int hashCode() {
            return Integer.hashCode(id);
        }
    }

    interface EqualForeign {}

    static final class EqualFacade implements EqualForeign, Adapter<EqualOp> {
        private final EqualOp target;

        EqualFacade(EqualOp target) {
            this.target = target;
        }

        @Override
        public EqualOp unwrap() {
            return target;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Adapter<?> a && unwrap().equals(a.unwrap());
        }

        @Override
        public int hashCode() {
            return unwrap().hashCode();
        }

        @Override
        public String toString() {
            return "EqualForeign[" + unwrap() + "]";
        }
    }

    interface UnregisteredForeign {}

    /** Not a JDK class and not registered: an element that must not pass through. */
    static final class Unmapped {}

    @BeforeAll
    static void registerFixtures() {
        Bridge.register(
                ForeignThing.class, OpThing.class, o -> new ThingFacade((OpThing) o), f -> ((ThingFacade) f).unwrap());
        Bridge.register(ForeignCallback.class, OpCallback.class, f -> f, f -> new CallbackAdapter((ForeignCallback) f));
        Bridge.register(
                EqualForeign.class, EqualOp.class, o -> new EqualFacade((EqualOp) o), f -> ((EqualFacade) f).unwrap());
    }

    @Test
    void sameObjectYieldsSameFacadeWhileHeld() {
        OpThing thing = new OpThing("a");

        ForeignThing first = Bridge.toForeign(thing, ForeignThing.class);
        ForeignThing second = Bridge.toForeign(thing, ForeignThing.class);

        assertThat(first).isSameAs(second);
        assertThat(first.name()).isEqualTo("a");
        assertThat(Bridge.toForeign(new OpThing("a"), ForeignThing.class)).isNotSameAs(first);
    }

    @Test
    void facadeEqualsHashCodeFollowTarget() {
        EqualOp one = new EqualOp(7);
        EqualOp twin = new EqualOp(7);

        EqualForeign f1 = Bridge.toForeign(one, EqualForeign.class);
        EqualForeign f2 = Bridge.toForeign(twin, EqualForeign.class);

        assertThat(f1).isNotSameAs(f2); // two engine objects, two facades ...
        assertThat(f1).isEqualTo(f2); // ... equal because their targets are
        assertThat(f1.hashCode()).isEqualTo(f2.hashCode()).isEqualTo(one.hashCode());
        assertThat(f1).isNotEqualTo(Bridge.toForeign(new EqualOp(8), EqualForeign.class));
        assertThat(f1.toString()).isEqualTo("EqualForeign[" + one + "]");
    }

    @Test
    void unwrapsInsteadOfDoubleWrapping() {
        OpThing thing = new OpThing("b");
        ForeignThing facade = Bridge.toForeign(thing, ForeignThing.class);

        assertThat(Bridge.toForeign(facade, ForeignThing.class)).isSameAs(facade);
        assertThat(Bridge.toOperaton(facade, OpThing.class)).isSameAs(thing);

        ForeignCallback callback = new ForeignCallback("c");
        OpCallback adapter = Bridge.toOperaton(callback, OpCallback.class);
        assertThat(adapter.call()).isEqualTo("c");
        assertThat(Bridge.toOperaton(adapter, OpCallback.class)).isSameAs(adapter);
        assertThat(Bridge.toForeign(adapter, ForeignCallback.class)).isSameAs(callback);
    }

    @Test
    void nullMapsToNull() {
        assertThat(Bridge.toForeign(null, ForeignThing.class)).isNull();
        assertThat(Bridge.toOperaton(null, OpThing.class)).isNull();
        assertThat(Bridge.toForeign(null, UnregisteredForeign.class)).isNull();
    }

    @Test
    void collectionsConvertElementWise() {
        OpThing a = new OpThing("a");
        OpThing b = new OpThing("b");

        @SuppressWarnings("unchecked")
        List<Object> list = Bridge.toForeign(List.of(a, b), List.class);
        @SuppressWarnings("unchecked")
        Set<Object> set = Bridge.toForeign(Set.of(a), Set.class);
        @SuppressWarnings("unchecked")
        Map<Object, Object> map = Bridge.toForeign(Map.of("k", a), Map.class);

        assertThat(list)
                .containsExactly(Bridge.toForeign(a, ForeignThing.class), Bridge.toForeign(b, ForeignThing.class));
        assertThat(set).containsExactly(Bridge.toForeign(a, ForeignThing.class));
        assertThat(map).containsEntry("k", Bridge.toForeign(a, ForeignThing.class));

        @SuppressWarnings("unchecked")
        List<Object> back = Bridge.toOperaton(list, List.class);
        assertThat(back).containsExactly(a, b);
        // null elements and plain JDK values pass through
        List<Object> mixed = new ArrayList<>();
        mixed.add(a);
        mixed.add(null);
        mixed.add("text");
        @SuppressWarnings("unchecked")
        List<Object> convertedMixed = Bridge.toForeign(mixed, List.class);
        assertThat(convertedMixed).containsExactly(Bridge.toForeign(a, ForeignThing.class), null, "text");
    }

    @Test
    void unknownPairFails() {
        assertThatThrownBy(() -> Bridge.toForeign(new Object(), UnregisteredForeign.class))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("no bridge mapping for " + UnregisteredForeign.class.getName());
        assertThatThrownBy(() -> Bridge.toOperaton(new Object(), UnregisteredForeign.class))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("no bridge mapping for " + UnregisteredForeign.class.getName());
        assertThatThrownBy(() -> Bridge.toForeign(List.of(new Unmapped()), List.class))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageStartingWith("no bridge mapping for ");
    }

    @Test
    void registerTwiceFails() {
        assertThatThrownBy(() -> Bridge.register(ForeignThing.class, OpThing.class, o -> o, f -> f))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("bridge mapping registered twice for " + ForeignThing.class.getName());
    }

    @Test
    void bridgeIsThreadSafeUnderConcurrentWrapping() throws Exception {
        int threads = 32;
        OpThing shared = new OpThing("shared");
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        Object[] results = new Object[threads];
        AtomicReference<Throwable> failure = new AtomicReference<>();
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            for (int i = 0; i < threads; i++) {
                int index = i;
                pool.execute(() -> {
                    try {
                        start.await();
                        results[index] = Bridge.toForeign(shared, ForeignThing.class);
                    } catch (Throwable t) {
                        failure.compareAndSet(null, t);
                    } finally {
                        done.countDown();
                    }
                });
            }
            start.countDown();
            assertThat(done.await(10, TimeUnit.SECONDS))
                    .as("all threads finished within 10 s")
                    .isTrue();
        } finally {
            pool.shutdownNow();
        }

        assertThat(failure.get()).isNull();
        assertThat(results).doesNotContainNull();
        for (Object result : results) {
            assertThat(result).isSameAs(results[0]);
        }
    }

    @Test
    void targetCollectableWhenNothingHoldsIt() throws Exception {
        WeakReference<OpThing> target = createWrappedTarget();

        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (target.get() != null && System.nanoTime() < deadline) {
            System.gc();
            Thread.sleep(20);
        }

        assertThat(target.get()).as("target collected within 5 s").isNull();
    }

    private static WeakReference<OpThing> createWrappedTarget() {
        OpThing thing = new OpThing("gc");
        ForeignThing facade = Bridge.toForeign(thing, ForeignThing.class);
        assertThat(facade.name()).isEqualTo("gc");
        return new WeakReference<>(thing);
    }

    @Test
    void wrongSourceTypeFails() {
        assertThatThrownBy(() -> Bridge.toForeign("not an OpThing", ForeignThing.class))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(OpThing.class.getName());
        assertThatThrownBy(() -> Bridge.toOperaton("not a ForeignThing", OpThing.class))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(ForeignThing.class.getName());
    }

    @Test
    void heldFacadeStaysTheSameAcrossGc() throws Exception {
        OpThing thing = new OpThing("held");
        ForeignThing facade = Bridge.toForeign(thing, ForeignThing.class);

        for (int i = 0; i < 5; i++) {
            System.gc();
            Thread.sleep(20);
        }

        assertThat(Bridge.toForeign(thing, ForeignThing.class)).isSameAs(facade);
    }

    @Test
    void elementAlreadyOfTheRequestedSidePassesThrough() {
        OpThing thing = new OpThing("e");
        ForeignThing facade = Bridge.toForeign(thing, ForeignThing.class);

        @SuppressWarnings("unchecked")
        List<Object> converted = Bridge.toForeign(List.of(facade), List.class);

        assertThat(converted).containsExactly(facade);
    }

    @Test
    void objectTargetConvertsMappedValuesByRuntimeClass() {
        OpThing thing = new OpThing("o");
        ForeignThing facade = Bridge.toForeign(thing, ForeignThing.class);

        // a mapped value converts; the same object yields the same facade
        assertThat(Bridge.toForeign(thing, Object.class)).isSameAs(facade);
        assertThat(Bridge.toOperaton(facade, Object.class)).isSameAs(thing);
        // a reverse adapter unwraps to its foreign target
        ForeignCallback callback = new ForeignCallback("cb");
        Object adapter = Bridge.toOperaton(callback, Object.class);
        assertThat(adapter).isInstanceOf(OpCallback.class);
        assertThat(Bridge.toForeign(adapter, Object.class)).isSameAs(callback);
        // already of the requested side: unchanged
        assertThat(Bridge.toForeign(facade, Object.class)).isSameAs(facade);
        assertThat(Bridge.toOperaton(thing, Object.class)).isSameAs(thing);
        assertThat(Bridge.toForeign(null, Object.class)).isNull();
    }

    @Test
    void objectTargetPassesUnmappedValuesThrough() {
        Unmapped unmapped = new Unmapped();
        int[] array = {1};
        assertThat(Bridge.toForeign(unmapped, Object.class)).isSameAs(unmapped);
        assertThat(Bridge.toOperaton(unmapped, Object.class)).isSameAs(unmapped);
        assertThat(Bridge.toForeign("text", Object.class)).isEqualTo("text");
        assertThat(Bridge.toForeign(42, Object.class)).isEqualTo(42);
        assertThat(Bridge.toForeign(array, Object.class)).isSameAs(array);
    }

    @Test
    @SuppressWarnings("unchecked")
    void objectTargetConvertsCollectionsElementWiseAndNested() {
        OpThing a = new OpThing("a");
        OpThing b = new OpThing("b");
        Unmapped unmapped = new Unmapped();
        Map<String, Object> variables = new java.util.LinkedHashMap<>();
        variables.put("thing", a);
        variables.put("list", List.of(b, "x"));
        variables.put("set", Set.of(a));
        variables.put("plain", 7);
        variables.put("unmapped", unmapped);
        variables.put("none", null);

        @SuppressWarnings("unchecked")
        Map<String, Object> converted = (Map<String, Object>) Bridge.toForeign(variables, Object.class);

        assertThat(converted).isNotSameAs(variables).containsOnlyKeys(variables.keySet());
        assertThat(converted.get("thing")).isSameAs(Bridge.toForeign(a, ForeignThing.class));
        assertThat((List<Object>) converted.get("list")).containsExactly(Bridge.toForeign(b, ForeignThing.class), "x");
        assertThat((Set<Object>) converted.get("set")).containsExactly(Bridge.toForeign(a, ForeignThing.class));
        assertThat(converted.get("plain")).isEqualTo(7);
        assertThat(converted.get("unmapped")).isSameAs(unmapped);
        assertThat(converted).containsEntry("none", null);
        // and back
        @SuppressWarnings("unchecked")
        Map<String, Object> back = (Map<String, Object>) Bridge.toOperaton(converted, Object.class);
        assertThat(back.get("thing")).isSameAs(a);
        assertThat((List<Object>) back.get("list")).containsExactly(b, "x");
    }

    @Test
    void objectTargetKeepsAnUnchangedCollectionAndRefusesCycles() {
        List<Object> plain = List.of("a", 1, List.of("b"));
        assertThat(Bridge.toForeign(plain, Object.class)).isSameAs(plain);
        Map<String, Object> noThings = Map.of("k", "v");
        assertThat(Bridge.toOperaton(noThings, Object.class)).isSameAs(noThings);

        List<Object> cyclic = new ArrayList<>();
        cyclic.add(cyclic);
        assertThatThrownBy(() -> Bridge.toForeign(cyclic, Object.class))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("cannot convert a collection that contains itself: java.util.ArrayList");
    }

    @Test
    void objectTargetConvertsMapKeysAndRefusesOtherCollectionsThatWouldChange() {
        OpThing key = new OpThing("key");
        OpThing value = new OpThing("value");
        @SuppressWarnings("unchecked")
        Map<Object, Object> converted = (Map<Object, Object>) Bridge.toForeign(Map.of(key, value), Object.class);
        assertThat(converted)
                .containsExactly(Map.entry(
                        Bridge.toForeign(key, ForeignThing.class), Bridge.toForeign(value, ForeignThing.class)));

        // a Collection that is neither a List nor a Set: unchanged is fine, a change cannot be rebuilt
        java.util.ArrayDeque<Object> plain = new java.util.ArrayDeque<>(List.of("a", 1));
        assertThat(Bridge.toForeign(plain, Object.class)).isSameAs(plain);
        java.util.ArrayDeque<Object> withThing = new java.util.ArrayDeque<>(List.of(key));
        assertThatThrownBy(() -> Bridge.toForeign(withThing, Object.class))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("cannot convert the elements of a java.util.ArrayDeque in an Object slot:"
                        + " only List, Set and Map are rebuilt");
    }

    /** Registered only inside {@link #anUnmappedClassIsMappedOnceItsPairIsRegistered}. */
    static final class LateOp {}

    interface LateForeign {}

    @Test
    void anUnmappedClassIsMappedOnceItsPairIsRegistered() {
        LateOp late = new LateOp();
        // the miss is cached ...
        assertThat(Bridge.toForeign(late, Object.class)).isSameAs(late);
        assertThat(Bridge.toForeign(late, Object.class)).isSameAs(late);
        LateForeign facade = new LateForeign() {};
        Bridge.register(LateForeign.class, LateOp.class, op -> facade, f -> late);
        // ... and dropped by the registration
        assertThat(Bridge.toForeign(late, Object.class)).isSameAs(facade);
    }

    /** Value pairs for {@link #aValueMappingConvertsAgainEveryTime}. */
    static final class OpValue {
        final StringBuilder text = new StringBuilder();
    }

    static final class ForeignValue {
        final String text;

        ForeignValue(String text) {
            this.text = text;
        }
    }

    @Test
    void aValueMappingConvertsAgainEveryTime() {
        Bridge.registerValue(
                ForeignValue.class, OpValue.class, op -> new ForeignValue(((OpValue) op).text.toString()), f -> {
                    OpValue op = new OpValue();
                    op.text.append(((ForeignValue) f).text);
                    return op;
                });
        OpValue mutable = new OpValue();
        mutable.text.append("one");
        ForeignValue first = Bridge.toForeign(mutable, ForeignValue.class);
        mutable.text.append(", two");
        ForeignValue second = Bridge.toForeign(mutable, ForeignValue.class);
        // nothing is cached: the second conversion sees the change
        assertThat(first.text).isEqualTo("one");
        assertThat(second.text).isEqualTo("one, two");
        assertThat(second).isNotSameAs(first);
        assertThat(Bridge.toForeign(mutable, Object.class)).isInstanceOf(ForeignValue.class);
        assertThat(Bridge.toOperaton(second, OpValue.class).text.toString()).isEqualTo("one, two");
    }

    /** An interface pair with a generic facade, and an enum pair implementing those interfaces. */
    interface OpLevel {
        String level();
    }

    interface ForeignLevel {
        String level();
    }

    enum OpLevels implements OpLevel {
        LOW,
        HIGH;

        @Override
        public String level() {
            return name();
        }
    }

    enum ForeignLevels implements ForeignLevel {
        LOW,
        HIGH;

        @Override
        public String level() {
            return name();
        }
    }

    @Test
    void anInterfaceSlotUsesTheMoreSpecificMappingOfTheRuntimeClass() {
        Bridge.register(
                ForeignLevel.class,
                OpLevel.class,
                op -> (ForeignLevel) () -> "facade of " + ((OpLevel) op).level(),
                f -> {
                    throw new IllegalStateException("only callbacks may be implemented by a foreign class");
                });
        Bridge.register(
                ForeignLevels.class,
                OpLevels.class,
                op -> ForeignLevels.valueOf(((OpLevels) op).name()),
                f -> OpLevels.valueOf(((ForeignLevels) f).name()));
        // the enum constant in an interface-typed slot converts by its own mapping, both ways
        assertThat(Bridge.toOperaton(ForeignLevels.HIGH, OpLevel.class)).isSameAs(OpLevels.HIGH);
        assertThat(Bridge.toForeign(OpLevels.LOW, ForeignLevel.class)).isSameAs(ForeignLevels.LOW);
        // another implementation of the interface still gets the interface's facade
        OpLevel custom = () -> "custom";
        assertThat(Bridge.toForeign(custom, ForeignLevel.class).level()).isEqualTo("facade of custom");
    }

    /** An Operaton object implementing two mapped interfaces, like an execution entity. */
    interface OpExecution {}

    interface OpInstance {}

    interface ForeignExecution {}

    interface ForeignInstance {}

    static final class OpEntity implements OpExecution, OpInstance {}

    record ForeignInstanceFacade(Object target) implements ForeignInstance {}

    @Test
    void anElementTypedCollectionConvertsEachElementToTheNamedType() {
        Bridge.register(ForeignExecution.class, OpExecution.class, op -> new ForeignExecution() {}, f -> {
            throw new IllegalStateException("not used");
        });
        Bridge.register(ForeignInstance.class, OpInstance.class, ForeignInstanceFacade::new, f -> {
            throw new IllegalStateException("not used");
        });
        OpEntity entity = new OpEntity();
        // by runtime class the element is ambiguous ...
        assertThatThrownBy(() -> Bridge.toForeign(List.of(entity), List.class))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ambiguous bridge mapping");
        // ... the element type of the signature decides
        List<?> converted = Bridge.toForeign(new ArrayList<>(List.of(entity)), List.class, ForeignInstance.class);
        assertThat(converted).singleElement().isInstanceOf(ForeignInstanceFacade.class);
        assertThat(((ForeignInstanceFacade) converted.get(0)).target()).isSameAs(entity);
        Set<?> set = Bridge.toForeign(Set.of(entity), Set.class, ForeignInstance.class);
        assertThat(set).singleElement().isInstanceOf(ForeignInstanceFacade.class);
        Map<?, ?> map = Bridge.toForeign(Map.of("k", entity), Map.class, ForeignInstance.class);
        assertThat(map.get("k")).isInstanceOf(ForeignInstanceFacade.class);
        List<Object> withNull = new ArrayList<>();
        withNull.add(null);
        List<?> nulls = Bridge.toForeign(withNull, List.class, ForeignInstance.class);
        assertThat(nulls).hasSize(1).containsOnlyNulls();
        assertThat((Object) Bridge.toForeign(null, List.class, ForeignInstance.class))
                .isNull();
        assertThatThrownBy(() -> Bridge.toForeign(Set.of(entity), List.class, ForeignInstance.class))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("is not a java.util.List");
    }

    /**
     * A lattice of mapped interfaces, loaded once per registration order by its own class loader (the registry has no
     * unregister): Root, A and B below it, D below A only, C below A and B; the foreign side mirrors it.
     */
    public static final class Lattice {
        private Lattice() {}

        public interface OpRoot {}

        public interface OpA extends OpRoot {}

        public interface OpB extends OpRoot {}

        public interface OpD extends OpA {}

        public interface OpC extends OpA, OpB {}

        public interface FRoot {}

        public interface FA extends FRoot {}

        public interface FB extends FRoot {}

        public interface FD extends FA {}

        public interface FC extends FA, FB {}
    }

    /** Loads the {@link Lattice} types anew; everything else from the test's loader. */
    private static final class LatticeLoader extends ClassLoader {
        LatticeLoader() {
            super(BridgeTest.class.getClassLoader());
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (!name.startsWith(Lattice.class.getName() + "$")) {
                return super.loadClass(name, resolve);
            }
            synchronized (getClassLoadingLock(name)) {
                Class<?> loaded = findLoadedClass(name);
                if (loaded != null) {
                    return loaded;
                }
                try (java.io.InputStream in = getParent().getResourceAsStream(name.replace('.', '/') + ".class")) {
                    if (in == null) {
                        throw new ClassNotFoundException(name);
                    }
                    byte[] bytes = in.readAllBytes();
                    return defineClass(name, bytes, 0, bytes.length);
                } catch (java.io.IOException e) {
                    throw new ClassNotFoundException(name, e);
                }
            }
        }
    }

    /** Registers the named pairs of a fresh lattice in the given order and converts {@code runtime} to FRoot. */
    private static String convertInOrder(List<String> order, String... runtimeInterfaces) throws Exception {
        ClassLoader loader = new LatticeLoader();
        String prefix = Lattice.class.getName() + "$";
        for (String name : order) {
            Class<?> foreign = loader.loadClass(prefix + "F" + name);
            Class<?> operaton = loader.loadClass(prefix + "Op" + name);
            Bridge.register(
                    foreign,
                    operaton,
                    o -> java.lang.reflect.Proxy.newProxyInstance(
                            loader, new Class<?>[] {foreign}, (proxy, method, args) -> switch (method.getName()) {
                                case "toString" -> name;
                                case "hashCode" -> System.identityHashCode(proxy);
                                case "equals" -> proxy == args[0];
                                default -> throw new UnsupportedOperationException(method.getName());
                            }),
                    f -> {
                        throw new IllegalStateException("not used");
                    });
        }
        Class<?>[] interfaces = new Class<?>[runtimeInterfaces.length];
        for (int i = 0; i < interfaces.length; i++) {
            interfaces[i] = loader.loadClass(prefix + "Op" + runtimeInterfaces[i]);
        }
        Object runtime = java.lang.reflect.Proxy.newProxyInstance(loader, interfaces, (proxy, method, args) -> {
            throw new UnsupportedOperationException(method.getName());
        });
        return Bridge.toForeign(runtime, loader.loadClass(prefix + "FRoot")).toString();
    }

    private static List<List<String>> permutations(List<String> items) {
        if (items.isEmpty()) {
            return List.of(List.of());
        }
        List<List<String>> out = new ArrayList<>();
        for (String first : items) {
            List<String> rest = new ArrayList<>(items);
            rest.remove(first);
            for (List<String> tail : permutations(rest)) {
                List<String> order = new ArrayList<>();
                order.add(first);
                order.addAll(tail);
                out.add(order);
            }
        }
        return out;
    }

    @Test
    void theTypedMappingDoesNotDependOnTheRegistrationOrder() throws Exception {
        // a value that is a D (below A) and a B: D and B are unrelated maximal mappings, so the requested type's
        // mapping is used, whatever order A, B and D were registered in
        // (the registry iterates in hash order, which follows the classes' identity hashes: each order is repeated with
        // freshly loaded classes so the iteration order varies too)
        for (int round = 0; round < 10; round++) {
            for (List<String> order : permutations(List.of("A", "B", "D"))) {
                List<String> all = new ArrayList<>(List.of("Root"));
                all.addAll(order);
                assertThat(convertInOrder(all, "D", "B")).as("order %s", order).isEqualTo("Root");
            }
            // a value that is a C (below A and B): C is the single maximal mapping in every order
            for (List<String> order : permutations(List.of("A", "B", "C"))) {
                List<String> all = new ArrayList<>(List.of("Root"));
                all.addAll(order);
                assertThat(convertInOrder(all, "C")).as("order %s", order).isEqualTo("C");
            }
        }
    }
}
