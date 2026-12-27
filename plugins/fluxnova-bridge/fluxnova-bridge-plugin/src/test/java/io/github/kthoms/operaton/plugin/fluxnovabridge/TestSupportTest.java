/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.kthoms.operaton.plugin.fluxnovabridge.core.TestSupport;
import java.util.Date;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.RepositoryService;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.db.DbIdGenerator;
import org.operaton.bpm.engine.impl.util.ClockUtil;

/** {@code TestSupport.finish}: the clock is reset also when the clean-up itself fails. */
class TestSupportTest {

    private static final Date FIXED = new Date(1_773_000_000_000L);

    private ProcessEngine engine;

    @BeforeEach
    void startEngine() {
        engine = BridgeEngines.withBridge("support", Map.of());
    }

    @AfterEach
    void closeEngine() {
        ClockUtil.reset();
        engine.close();
    }

    @Test
    void cleanUpFailurePropagatesAfterTheClockIsReset() {
        ClockUtil.setCurrentTime(FIXED);
        // a deployment nobody manages: the clean-up check rejects it
        BridgeEngines.deploy(engine, "left-over.bpmn", BridgeEngines.bpmn("""
                <process id="leftOver" isExecutable="true">
                  <startEvent id="start"/>
                </process>
                """));

        assertThatThrownBy(() -> TestSupport.finish(engine, null, List.of(), true))
                .isInstanceOf(AssertionError.class)
                .hasMessageStartingWith("Deployment cache is not clean");

        assertThat(ClockUtil.getCurrentTime()).isCloseTo(new Date(), 5_000);
    }

    @Test
    void failureOfDeletingTheDeploymentPropagatesAndTheFailedResetIsSuppressed() {
        ProcessEngine mockEngine = mock(ProcessEngine.class);
        RepositoryService repository = mock(RepositoryService.class);
        ProcessEngineConfigurationImpl configuration = mock(ProcessEngineConfigurationImpl.class);
        DbIdGenerator idGenerator = mock(DbIdGenerator.class);
        when(mockEngine.getRepositoryService()).thenReturn(repository);
        when(mockEngine.getProcessEngineConfiguration()).thenReturn(configuration);
        when(configuration.getIdGenerator()).thenReturn(idGenerator);
        doThrow(new IllegalStateException("deletion fails")).when(repository).deleteDeployment("d1", true, true, true);
        doThrow(new IllegalStateException("reset fails")).when(idGenerator).reset();
        ClockUtil.setCurrentTime(FIXED);

        Throwable thrown = catchThrowable(() -> TestSupport.finish(mockEngine, "d1", List.of(), false));

        assertThat(thrown).isExactlyInstanceOf(IllegalStateException.class).hasMessage("deletion fails");
        assertThat(thrown.getSuppressed()).hasSize(1);
        assertThat(thrown.getSuppressed()[0]).hasMessage("reset fails");
        // the id generator reset failed, the clock was reset all the same
        assertThat(ClockUtil.getCurrentTime()).isCloseTo(new Date(), 5_000);
    }

    @Test
    void cleanFinishResetsTheClock() {
        ClockUtil.setCurrentTime(FIXED);

        TestSupport.finish(engine, null, List.of(), true);

        assertThat(ClockUtil.getCurrentTime()).isCloseTo(new Date(), 5_000);
    }

    /** The engine of a configuration resource is built once: the same resource gives the same engine. */
    @Test
    void theSameConfigurationResourceGivesTheSameEngine() {
        ProcessEngine first = TestSupport.engine("hosted/plugins.cfg.xml");
        ProcessEngine second = TestSupport.engine("hosted/plugins.cfg.xml");

        assertThat(first.getName()).isEqualTo("cb-hosted-xml-plugins");
        assertThat(second).isSameAs(first);
    }
}
