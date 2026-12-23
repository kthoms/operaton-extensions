// Derived from https://github.com/cibseven/cibseven (Apache-2.0), tag v2.2.0, API signatures only.
// Copyright Camunda Services GmbH and CIB seven contributors; modifications for Operaton by the operaton-extensions
// authors.
// HAND-WRITTEN
package org.cibseven.bpm.engine.spring.bridge;

import io.github.kthoms.operaton.plugin.cibsevenbridge.core.Adapter;
import io.github.kthoms.operaton.plugin.cibsevenbridge.core.FacadeConstruction;
import java.util.Objects;
import org.cibseven.bpm.engine.spring.SpringProcessEngineConfiguration;

/**
 * The CIB seven view of an Operaton Spring configuration (the one of Operaton's Spring Boot starter), as a CIB seven
 * plugin's {@code preInit} receives it: a CIB seven {@code SpringProcessEngineConfiguration} whose members the bridge
 * backs work on the Operaton configuration (the members of the bridge's {@code ProcessEngineConfigurationImpl}
 * facade, the data source, transaction manager and auto-deployment settings, the application context); every other
 * member throws {@code NotImplemented}.
 */
public final class SpringProcessEngineConfigurationFacade extends SpringProcessEngineConfiguration
        implements Adapter<org.operaton.bpm.engine.spring.SpringProcessEngineConfiguration> {

    private final org.operaton.bpm.engine.spring.SpringProcessEngineConfiguration delegate;

    public SpringProcessEngineConfigurationFacade(
            org.operaton.bpm.engine.spring.SpringProcessEngineConfiguration delegate) {
        super(FacadeConstruction.INSTANCE, Objects.requireNonNull(delegate, "delegate"));
        this.delegate = delegate;
    }

    @Override
    public org.operaton.bpm.engine.spring.SpringProcessEngineConfiguration unwrap() {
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
        return "SpringProcessEngineConfiguration[" + delegate + "]";
    }
}
