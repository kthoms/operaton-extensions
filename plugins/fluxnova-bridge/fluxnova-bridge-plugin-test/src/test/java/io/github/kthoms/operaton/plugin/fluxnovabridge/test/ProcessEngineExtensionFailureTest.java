/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClass;

import java.util.Date;
import org.finos.fluxnova.bpm.engine.ProcessEngine;
import org.finos.fluxnova.bpm.engine.impl.util.ClockUtil;
import org.finos.fluxnova.bpm.engine.test.Deployment;
import org.finos.fluxnova.bpm.engine.test.junit5.ProcessEngineExtension;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.platform.testkit.engine.EngineTestKit;
import org.junit.platform.testkit.engine.Events;

/**
 * Tests that really fail, run by the JUnit Platform test kit: the extension still deletes the deployment and resets
 * the clock, and a failure of its own cleanup does not leave the clock set.
 */
class ProcessEngineExtensionFailureTest {

    private static final Date FIXED = new Date(1_773_000_000_000L);

    /** Fixture: sets the clock, deploys and fails. Not run by Surefire (a nested class). */
    @ExtendWith(ProcessEngineExtension.class)
    static class FailingTest {
        @Test
        @Deployment(resources = "extension-process.bpmn")
        void fails(ProcessEngine engine) {
            ClockUtil.setCurrentTime(FIXED);
            engine.getRuntimeService().startProcessInstanceByKey("extensionProcess");
            throw new AssertionError("the test fails on purpose");
        }
    }

    /** Fixture: leaves a deployment the extension does not manage, which its clean-up check rejects. */
    static class UncleanTest {
        @RegisterExtension
        ProcessEngineExtension extension =
                ProcessEngineExtension.builder().ensureCleanAfterTest(true).build();

        @Test
        void leavesADeploymentBehind() {
            ClockUtil.setCurrentTime(FIXED);
            extension
                    .getRepositoryService()
                    .createDeployment()
                    .addClasspathResource("extension-process.bpmn")
                    .deploy();
        }
    }

    /** Fixture: names a deployment resource that does not exist. Not run by Surefire (a nested class). */
    @ExtendWith(ProcessEngineExtension.class)
    static class MissingResourceTest {
        @Test
        @Deployment(resources = "no-such-process.bpmn")
        void neverRuns(ProcessEngine engine) {
            throw new AssertionError("the body must not run when the deployment fails");
        }
    }

    private static Events run(Class<?> fixture) {
        return EngineTestKit.engine("junit-jupiter")
                .selectors(selectClass(fixture))
                .execute()
                .testEvents();
    }

    private static long deployments() {
        return org.operaton.bpm.engine.ProcessEngines.getProcessEngine("fluxnova-bridge-test-support")
                .getRepositoryService()
                .createDeploymentQuery()
                .count();
    }

    @Test
    void aFailingTestStillDeletesItsDeploymentAndResetsTheClock() {
        Events events = run(FailingTest.class);

        events.assertStatistics(stats -> stats.started(1).failed(1).succeeded(0));
        assertThat(events.failed().stream()
                        .findFirst()
                        .orElseThrow()
                        .getRequiredPayload(org.junit.platform.engine.TestExecutionResult.class)
                        .getThrowable()
                        .orElseThrow())
                .isInstanceOf(AssertionError.class)
                .hasMessage("the test fails on purpose");
        assertThat(deployments()).isZero();
        assertThat(ClockUtil.getCurrentTime()).isCloseTo(new Date(), 5_000);
    }

    @Test
    void aFailingCleanUpStillResetsTheClock() {
        Events events = run(UncleanTest.class);

        events.assertStatistics(stats -> stats.started(1).failed(1).succeeded(0));
        assertThat(ClockUtil.getCurrentTime()).isCloseTo(new Date(), 5_000);
        // the unmanaged deployment was removed by the clean-up check itself
        assertThat(deployments()).isZero();
    }

    @Test
    void aMissingDeploymentResourceFailsTheTestLoudlyAndLeavesNoDeployment() {
        Events events = run(MissingResourceTest.class);

        events.assertStatistics(stats -> stats.started(1).failed(1).succeeded(0));
        Throwable failure = events.failed().stream()
                .findFirst()
                .orElseThrow()
                .getRequiredPayload(org.junit.platform.engine.TestExecutionResult.class)
                .getThrowable()
                .orElseThrow();
        assertThat(failure).isNotInstanceOf(AssertionError.class);
        assertThat(failure).hasStackTraceContaining("no-such-process.bpmn");
        assertThat(deployments()).isZero();
    }
}
