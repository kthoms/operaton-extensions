/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.processtestcoverage.fixtures;

import io.github.kthoms.operaton.plugin.processtestcoverage.ProcessTestCoverageExtension;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/** Run by ExtensionBehaviourTest through the JUnit platform; not a test of its own. */
class NoProcessFixture {

    @RegisterExtension
    static ProcessTestCoverageExtension coverage = ProcessTestCoverageExtension.newBuilder()
            .reportDirectory(Path.of(System.getProperty("ptc.fixture.dir")))
            .withMinimumCoverage(0.1)
            .build();

    @Test
    void doesNothing() {}
}
