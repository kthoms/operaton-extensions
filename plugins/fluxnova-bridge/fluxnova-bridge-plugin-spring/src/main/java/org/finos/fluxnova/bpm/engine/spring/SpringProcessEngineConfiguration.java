// spotless:off
// Ported from https://github.com/finos/fluxnova-bpm-platform (Apache-2.0), tag v3.1.1, API signatures only.
// Ported from https://github.com/camunda/camunda-bpm-platform (Apache-2.0), tag 7.24.0, API signatures only.
// Copyright FINOS and Fluxnova contributors, derived from Camunda Services GmbH; modifications for Operaton by the operaton-extensions authors.
// HAND-WRITTEN
// spotless:on
package org.finos.fluxnova.bpm.engine.spring;

import io.github.kthoms.operaton.plugin.fluxnovabridge.core.ConfigurationHost;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Exceptions;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.FacadeConstruction;
import org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.springframework.beans.BeansException;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextAware;

/**
 * Fluxnova 7's Spring configuration, over Operaton's {@code SpringProcessEngineConfiguration}. Instantiated (or
 * subclassed, as Fluxnova 7's process-test-coverage does) it is built over a new Operaton Spring configuration (the
 * host): an {@code init()} the subclass overrides runs when Operaton initializes the engine, and
 * {@code buildProcessEngine()} builds the Operaton engine (see {@link ProcessEngineConfigurationImpl}). The bridge's
 * view of an Operaton Spring configuration (the one of Operaton's Spring Boot starter, as a Fluxnova 7 plugin's
 * {@code preInit} receives it) is a {@code SpringProcessEngineConfigurationFacade}. Fluxnova 7's protected
 * {@code applicationContext} field is not declared.
 */
public class SpringProcessEngineConfiguration extends SpringTransactionsProcessEngineConfiguration
        implements ApplicationContextAware {

    public SpringProcessEngineConfiguration() {
        super(FacadeConstruction.INSTANCE, new Host());
    }

    /** The constructor of the bridge's view of an Operaton Spring configuration. */
    protected SpringProcessEngineConfiguration(
            FacadeConstruction facadeConstruction,
            org.operaton.bpm.engine.spring.SpringProcessEngineConfiguration view) {
        super(facadeConstruction, view);
    }

    public void setApplicationContext(ApplicationContext applicationContext) throws BeansException {
        try {
            ((org.operaton.bpm.engine.spring.SpringProcessEngineConfiguration)
                            ProcessEngineConfigurationImpl.operatonOf(this))
                    .setApplicationContext(applicationContext);
        } catch (RuntimeException e) {
            throw Exceptions.toForeign(e);
        }
    }

    /** The Operaton configuration the engine is built from; its {@code init()} runs the Fluxnova 7 object's. */
    private static final class Host extends org.operaton.bpm.engine.spring.SpringProcessEngineConfiguration
            implements ConfigurationHost {

        private SpringProcessEngineConfiguration foreign;

        @Override
        public void bindForeign(ProcessEngineConfigurationImpl foreign) {
            if (this.foreign != null) {
                throw new IllegalStateException("the configuration host is bound already");
            }
            this.foreign = (SpringProcessEngineConfiguration) java.util.Objects.requireNonNull(foreign, "foreign");
        }

        @Override
        public ProcessEngineConfigurationImpl unwrap() {
            if (foreign == null) {
                throw new IllegalStateException("the configuration host is not bound yet");
            }
            return foreign;
        }

        @Override
        protected void init() {
            unwrap();
            try {
                foreign.init();
                // a subclass may write a field after its super.init() returned
                bridgeCheckUnbackedFields(foreign);
            } catch (RuntimeException e) {
                throw Exceptions.toOperaton(e);
            }
        }

        @Override
        public Class<SpringProcessEngineConfiguration> hostedClass() {
            return SpringProcessEngineConfiguration.class;
        }

        @Override
        public void initOperaton() {
            super.init();
        }
    }
}
