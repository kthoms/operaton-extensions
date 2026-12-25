// Ported from https://github.com/camunda/camunda-bpm-platform (Apache-2.0), tag 7.24.0, API signatures only.
// Copyright Camunda Services GmbH; modifications for Operaton by the operaton-extensions authors.
// HAND-WRITTEN
package org.camunda.bpm.engine.spring.bridge;

import io.github.kthoms.operaton.plugin.camundabridge.core.Adapter;
import io.github.kthoms.operaton.plugin.camundabridge.core.FacadeConstruction;
import java.util.Objects;
import org.camunda.bpm.engine.spring.SpringProcessEngineConfiguration;

/**
 * The Camunda 7 view of an Operaton Spring configuration (the one of Operaton's Spring Boot starter), as a Camunda 7
 * plugin's {@code preInit} receives it: a Camunda 7 {@code SpringProcessEngineConfiguration} whose members the bridge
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
