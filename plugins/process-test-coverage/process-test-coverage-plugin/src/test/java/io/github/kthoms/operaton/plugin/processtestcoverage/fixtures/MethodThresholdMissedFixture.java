/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.processtestcoverage.fixtures;

import io.github.kthoms.operaton.plugin.processtestcoverage.ProcessTestCoverageExtension;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.test.Deployment;

/** Run by ExtensionBehaviourTest through the JUnit platform; not a test of its own. */
class MethodThresholdMissedFixture {

    @RegisterExtension
    static ProcessTestCoverageExtension coverage = ProcessTestCoverageExtension.newBuilder()
            .reportDirectory(Path.of(System.getProperty("ptc.fixture.dir")))
            .withMinimumMethodCoverage("small", 0.9)
            .build();

    RuntimeService runtimeService;

    @Test
    @Deployment(resources = "processes/ptc-gateway.bpmn")
    void small() {
        runtimeService.startProcessInstanceByKey("ptc-gateway", Map.of("big", false));
    }
}
