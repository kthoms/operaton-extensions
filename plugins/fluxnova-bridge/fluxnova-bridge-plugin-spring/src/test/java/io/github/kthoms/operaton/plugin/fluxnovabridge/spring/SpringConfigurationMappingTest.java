/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.spring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Bridge;
import java.util.ArrayList;
import java.util.List;
import org.finos.fluxnova.bpm.engine.ProcessEngineConfiguration;
import org.finos.fluxnova.bpm.engine.impl.bpmn.parser.AbstractBpmnParseListener;
import org.finos.fluxnova.bpm.engine.impl.bpmn.parser.BpmnParseListener;
import org.finos.fluxnova.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.finos.fluxnova.bpm.engine.spring.SpringProcessEngineConfiguration;
import org.finos.fluxnova.bpm.engine.spring.bridge.SpringProcessEngineConfigurationFacade;
import org.junit.jupiter.api.Test;

/** The mapping this module registers: Operaton's Spring configuration and Fluxnova 7's. */
class SpringConfigurationMappingTest {

    @Test
    void operatonSpringConfigurationConvertsToTheSpringViewForEveryConfigurationSlot() {
        org.operaton.bpm.engine.spring.SpringProcessEngineConfiguration operaton =
                new org.operaton.bpm.engine.spring.SpringProcessEngineConfiguration();
        operaton.setProcessEngineName("spring-view");

        SpringProcessEngineConfiguration view = Bridge.toForeign(operaton, SpringProcessEngineConfiguration.class);

        assertThat(view).isInstanceOf(SpringProcessEngineConfigurationFacade.class);
        assertThat(Bridge.toForeign(operaton, ProcessEngineConfigurationImpl.class))
                .isSameAs(view);
        assertThat(Bridge.toForeign(operaton, ProcessEngineConfiguration.class)).isSameAs(view);
        assertThat(Bridge.toOperaton(view, org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl.class))
                .isSameAs(operaton);
        assertThat(ProcessEngineConfigurationImpl.operatonOf(view)).isSameAs(operaton);
    }

    @Test
    void theViewWorksOnTheOperatonConfigurationFromTheStart() {
        org.operaton.bpm.engine.spring.SpringProcessEngineConfiguration operaton =
                new org.operaton.bpm.engine.spring.SpringProcessEngineConfiguration();
        SpringProcessEngineConfiguration view = Bridge.toForeign(operaton, SpringProcessEngineConfiguration.class);
        BpmnParseListener listener = new AbstractBpmnParseListener() {};

        view.setProcessEngineName("set-through-the-view");
        List<BpmnParseListener> listeners = new ArrayList<>();
        view.setCustomPostBPMNParseListeners(listeners);
        view.getCustomPostBPMNParseListeners().add(listener);

        assertThat(operaton.getProcessEngineName()).isEqualTo("set-through-the-view");
        assertThat(view.getProcessEngineName()).isEqualTo("set-through-the-view");
        assertThat(operaton.getCustomPostBPMNParseListeners()).hasSize(1);
        assertThat(Bridge.toForeign(operaton.getCustomPostBPMNParseListeners().get(0), BpmnParseListener.class))
                .isSameAs(listener);
        assertThat(view.getCustomPostBPMNParseListeners()).containsExactly(listener);
    }

    @Test
    void theViewIsNotBuiltByTheBridge() {
        SpringProcessEngineConfiguration view = Bridge.toForeign(
                new org.operaton.bpm.engine.spring.SpringProcessEngineConfiguration(),
                SpringProcessEngineConfiguration.class);

        assertThatThrownBy(view::buildProcessEngine)
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessage(
                        "not implemented in the Fluxnova 7 bridge: ProcessEngineConfigurationImpl#buildProcessEngine");
    }

    @Test
    void anInstantiatedSpringConfigurationIsBackedByItsOwnOperatonHost() {
        SpringProcessEngineConfiguration configuration = new SpringProcessEngineConfiguration();
        configuration.setProcessEngineName("hosted");

        org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl host =
                ProcessEngineConfigurationImpl.operatonOf(configuration);

        assertThat(host).isInstanceOf(org.operaton.bpm.engine.spring.SpringProcessEngineConfiguration.class);
        assertThat(host.getProcessEngineName()).isEqualTo("hosted");
        assertThat(Bridge.toOperaton(
                        configuration, org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl.class))
                .isSameAs(host);
        assertThat(Bridge.toForeign(host, ProcessEngineConfigurationImpl.class)).isSameAs(configuration);
    }

    @Test
    void anUnbackedFieldWrittenAfterSuperInitFails() {
        SpringProcessEngineConfiguration configuration = runnable(
                new SpringProcessEngineConfiguration() {
                    @Override
                    protected void init() {
                        super.init();
                        mailServerHost = "smtp.example.org";
                    }
                },
                "cb-spring-unbacked-after");

        assertThatThrownBy(configuration::buildProcessEngine)
                .isExactlyInstanceOf(UnsupportedOperationException.class)
                .hasMessage("not implemented in the Fluxnova 7 bridge: ProcessEngineConfiguration#mailServerHost");
    }

    @Test
    void anUnbackedFieldWrittenBeforeSuperInitFails() {
        SpringProcessEngineConfiguration configuration = runnable(
                new SpringProcessEngineConfiguration() {
                    @Override
                    protected void init() {
                        mailServerHost = "smtp.example.org";
                        super.init();
                    }
                },
                "cb-spring-unbacked-before");

        assertThatThrownBy(configuration::buildProcessEngine)
                .isExactlyInstanceOf(UnsupportedOperationException.class)
                .hasMessage("not implemented in the Fluxnova 7 bridge: ProcessEngineConfiguration#mailServerHost");
    }

    @Test
    void aFreshSpringConfigurationBuildsItsEngine() {
        SpringProcessEngineConfiguration configuration =
                runnable(new SpringProcessEngineConfiguration(), "cb-spring-fresh");

        org.finos.fluxnova.bpm.engine.ProcessEngine engine = configuration.buildProcessEngine();
        try {
            assertThat(engine.getName()).isEqualTo("cb-spring-fresh");
        } finally {
            engine.close();
        }
    }

    @Test
    void aForeignExceptionOfASubclassInitReachesEachCallerInItsOwnType() {
        SubclassFailure failure = new SubclassFailure("subclass init failed");

        assertThatThrownBy(failingWith(failure)::buildProcessEngine).isSameAs(failure);
        SpringProcessEngineConfiguration operatonCaller = failingWith(failure);
        assertThatThrownBy(() -> ProcessEngineConfigurationImpl.operatonOf(operatonCaller)
                        .buildProcessEngine())
                .isExactlyInstanceOf(org.operaton.bpm.engine.ProcessEngineException.class)
                .hasMessage("subclass init failed")
                .hasCauseReference(failure);
    }

    private static SpringProcessEngineConfiguration failingWith(RuntimeException failure) {
        return new SpringProcessEngineConfiguration() {
            @Override
            protected void init() {
                throw failure;
            }
        };
    }

    /** A Spring configuration with what Operaton's Spring init needs: a data source, a transaction manager, a context. */
    private static SpringProcessEngineConfiguration runnable(
            SpringProcessEngineConfiguration configuration, String name) {
        javax.sql.DataSource dataSource = new org.springframework.jdbc.datasource.SimpleDriverDataSource(
                new org.h2.Driver(), "jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000", "sa", "");
        org.springframework.context.support.GenericApplicationContext context =
                new org.springframework.context.support.GenericApplicationContext();
        context.refresh();
        configuration.setProcessEngineName(name);
        configuration.setDataSource(dataSource);
        configuration.setTransactionManager(
                new org.springframework.jdbc.datasource.DataSourceTransactionManager(dataSource));
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setApplicationContext(context);
        return configuration;
    }

    /** A Fluxnova 7 engine exception of a class the bridge has no mapping of its own for. */
    static final class SubclassFailure extends org.finos.fluxnova.bpm.engine.ProcessEngineException {
        SubclassFailure(String message) {
            super(message);
        }
    }
}
