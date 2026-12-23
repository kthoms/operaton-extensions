/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClass;

import java.util.Date;
import org.cibseven.bpm.engine.ProcessEngine;
import org.cibseven.bpm.engine.impl.util.ClockUtil;
import org.cibseven.bpm.engine.test.Deployment;
import org.cibseven.bpm.engine.test.junit5.ProcessEngineExtension;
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

    private static Events run(Class<?> fixture) {
        return EngineTestKit.engine("junit-jupiter")
                .selectors(selectClass(fixture))
                .execute()
                .testEvents();
    }

    private static long deployments() {
        return org.operaton.bpm.engine.ProcessEngines.getProcessEngine("cibseven-bridge-test-support")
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
}
