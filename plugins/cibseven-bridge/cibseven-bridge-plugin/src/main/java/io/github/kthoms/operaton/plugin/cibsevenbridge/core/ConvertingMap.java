/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.core;

import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

/**
 * A live view of a map of the other side, keys unchanged: every read converts the backing value, every write
 * ({@code put}, {@code remove}, an entry's {@code setValue}, removal through the iterators) converts the new value and
 * writes it to the backing map. Used where the foreign API hands out an engine map that the caller reads and changes in
 * place (a parse listener reordering a task definition's listeners).
 *
 * @param <K> the key type of both maps
 * @param <V> the value type of the view
 * @param <B> the value type of the backing map
 */
public final class ConvertingMap<K, V, B> extends AbstractMap<K, V> {

    private final Map<K, B> backing;
    private final Function<? super B, ? extends V> read;
    private final Function<? super V, ? extends B> write;

    /**
     * @param backing the map the view reads and writes
     * @param read converts a backing value to the view's side
     * @param write converts a view value to the backing side
     */
    public ConvertingMap(
            Map<K, B> backing, Function<? super B, ? extends V> read, Function<? super V, ? extends B> write) {
        this.backing = Objects.requireNonNull(backing, "backing");
        this.read = Objects.requireNonNull(read, "read");
        this.write = Objects.requireNonNull(write, "write");
    }

    /** The map this view reads and writes. */
    public Map<K, B> backing() {
        return backing;
    }

    @Override
    public int size() {
        return backing.size();
    }

    @Override
    public boolean containsKey(Object key) {
        return backing.containsKey(key);
    }

    @Override
    public V get(Object key) {
        B value = backing.get(key);
        return value == null ? null : read.apply(value);
    }

    @Override
    public V put(K key, V value) {
        B previous = backing.put(key, value == null ? null : write.apply(value));
        return previous == null ? null : read.apply(previous);
    }

    @Override
    public V remove(Object key) {
        B previous = backing.remove(key);
        return previous == null ? null : read.apply(previous);
    }

    @Override
    public void clear() {
        backing.clear();
    }

    @Override
    public Set<Entry<K, V>> entrySet() {
        return new AbstractSet<>() {
            @Override
            public Iterator<Entry<K, V>> iterator() {
                Iterator<Entry<K, B>> entries = backing.entrySet().iterator();
                return new Iterator<>() {
                    @Override
                    public boolean hasNext() {
                        return entries.hasNext();
                    }

                    @Override
                    public Entry<K, V> next() {
                        Entry<K, B> entry = entries.next();
                        return new SimpleEntry<>(
                                entry.getKey(), entry.getValue() == null ? null : read.apply(entry.getValue())) {
                            @Override
                            public V setValue(V value) {
                                super.setValue(value);
                                B previous = entry.setValue(value == null ? null : write.apply(value));
                                return previous == null ? null : read.apply(previous);
                            }
                        };
                    }

                    @Override
                    public void remove() {
                        entries.remove();
                    }
                };
            }

            @Override
            public int size() {
                return backing.size();
            }
        };
    }
}
