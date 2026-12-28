/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.verification;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;

/**
 * Canary of the compatibility matrix: every matrix entry runs on the Operaton minor it claims. The build passes the
 * requested version as the system property {@code operaton.version} (Surefire {@code systemPropertyVariables}); the
 * engine jar on the test class path must be that version, or a matrix entry would verify the wrong engine.
 */
class EngineVersionCanaryTest {

    @Test
    void engineIsTheRequestedVersion() {
        String requested = System.getProperty("operaton.version");
        assertThat(requested)
                .as("the build must pass the requested Operaton version as the system property operaton.version")
                .isNotBlank();

        String actual = ProcessEngine.class.getPackage().getImplementationVersion();
        System.out.printf("Operaton engine under test: %s (requested %s)%n", actual, requested);

        assertThat(actual)
                .as("the Operaton engine jar declares its Implementation-Version")
                .isNotBlank();
        assertThat(actual).as("engine version on the class path").isEqualTo(requested);
    }
}
