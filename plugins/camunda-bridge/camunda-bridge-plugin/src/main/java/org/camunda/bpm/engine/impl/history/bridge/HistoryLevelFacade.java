// Ported from https://github.com/camunda/camunda-bpm-platform (Apache-2.0), tag 7.24.0, API signatures only.
// Copyright Camunda Services GmbH; modifications for Operaton by the operaton-extensions authors.
// HAND-WRITTEN
package org.camunda.bpm.engine.impl.history.bridge;

import io.github.kthoms.operaton.plugin.camundabridge.core.Adapter;
import java.util.Objects;
import org.camunda.bpm.engine.impl.history.HistoryLevel;

/** The Camunda 7 view of an Operaton history level: id and name are Operaton's. */
public final class HistoryLevelFacade
        implements HistoryLevel, Adapter<org.operaton.bpm.engine.impl.history.HistoryLevel> {

    private final org.operaton.bpm.engine.impl.history.HistoryLevel delegate;

    public HistoryLevelFacade(org.operaton.bpm.engine.impl.history.HistoryLevel delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public int getId() {
        return delegate.getId();
    }

    @Override
    public String getName() {
        return delegate.getName();
    }

    @Override
    public org.operaton.bpm.engine.impl.history.HistoryLevel unwrap() {
        return delegate;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Adapter<?> that && delegate.equals(that.unwrap());
    }

    @Override
    public int hashCode() {
        return delegate.hashCode();
    }

    @Override
    public String toString() {
        return "HistoryLevel[" + delegate + "]";
    }
}
