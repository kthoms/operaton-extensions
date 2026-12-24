// Ported from https://github.com/camunda/camunda-bpm-platform (Apache-2.0), tag 7.24.0, API signatures only.
// Copyright Camunda Services GmbH; modifications for Operaton by the operaton-extensions authors.
// HAND-WRITTEN
package org.camunda.bpm.engine.impl.core.variable.mapping.bridge;

import io.github.kthoms.operaton.plugin.camundabridge.core.Adapter;
import io.github.kthoms.operaton.plugin.camundabridge.core.FacadeConstruction;
import java.util.Objects;
import org.camunda.bpm.engine.impl.core.variable.mapping.IoMapping;

/**
 * The Camunda 7 view of an Operaton input/output mapping: identity and value semantics over it (the bridged
 * {@code IoMapping} declares no member).
 */
@SuppressWarnings({"unchecked", "rawtypes"})
public final class IoMappingFacade extends IoMapping
        implements Adapter<org.operaton.bpm.engine.impl.core.variable.mapping.IoMapping> {

    private final org.operaton.bpm.engine.impl.core.variable.mapping.IoMapping delegate;

    public IoMappingFacade(org.operaton.bpm.engine.impl.core.variable.mapping.IoMapping delegate) {
        super(FacadeConstruction.INSTANCE);
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public org.operaton.bpm.engine.impl.core.variable.mapping.IoMapping unwrap() {
        return delegate;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Adapter<?> adapter && delegate.equals(adapter.unwrap());
    }

    @Override
    public int hashCode() {
        return delegate.hashCode();
    }

    @Override
    public String toString() {
        return delegate.toString();
    }
}
