/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.verification;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URISyntaxException;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/** Canary: the verification module's test classes are compiled and run by this module's own build. */
class VerificationWiringTest {

    @Test
    void verificationClassesRun() throws URISyntaxException {
        Path testClasses = Path.of(VerificationWiringTest.class
                .getProtectionDomain()
                .getCodeSource()
                .getLocation()
                .toURI());

        assertThat(testClasses.endsWith(
                        Path.of("fluxnova-bridge-plugin-verification-testing", "target", "test-classes")))
                .as("test classes come from %s", testClasses)
                .isTrue();
    }
}
