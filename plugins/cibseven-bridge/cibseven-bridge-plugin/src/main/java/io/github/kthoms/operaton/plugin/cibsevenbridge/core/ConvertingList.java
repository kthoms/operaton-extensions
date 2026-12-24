/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.core;

import java.util.AbstractList;
import java.util.List;
import java.util.Objects;
import java.util.RandomAccess;
import java.util.function.Function;

/**
 * A live view of a list of the other side: every read converts the backing element, every write ({@code add},
 * {@code set}, {@code remove}) converts the new element and writes it to the backing list. Used where the foreign API
 * hands out an engine list that the caller changes in place (a plugin adding a parse listener in {@code preInit}).
 *
 * @param <V> the element type of the view
 * @param <B> the element type of the backing list
 */
public final class ConvertingList<V, B> extends AbstractList<V> implements RandomAccess {

    private final List<B> backing;
    private final Function<? super B, ? extends V> read;
    private final Function<? super V, ? extends B> write;

    /**
     * @param backing the list the view reads and writes
     * @param read converts a backing element to the view's side
     * @param write converts a view element to the backing side
     */
    public ConvertingList(
            List<B> backing, Function<? super B, ? extends V> read, Function<? super V, ? extends B> write) {
        this.backing = Objects.requireNonNull(backing, "backing");
        this.read = Objects.requireNonNull(read, "read");
        this.write = Objects.requireNonNull(write, "write");
    }

    /** The list this view reads and writes. */
    public List<B> backing() {
        return backing;
    }

    @Override
    public V get(int index) {
        return read.apply(backing.get(index));
    }

    @Override
    public V set(int index, V element) {
        return read.apply(backing.set(index, write.apply(element)));
    }

    @Override
    public void add(int index, V element) {
        backing.add(index, write.apply(element));
        modCount++;
    }

    @Override
    public V remove(int index) {
        V removed = read.apply(backing.remove(index));
        modCount++;
        return removed;
    }

    @Override
    public int size() {
        return backing.size();
    }
}
