/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.camundabridge.verification;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.cfg.PackageVersion;
import java.net.URISyntaxException;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/**
 * Install requirement: bpmn-driven-testing-impl 1.6.0 declares {@code camunda-spin-dataformat-json-jackson} 7.24.0
 * (through {@code camunda-parent}), which brings Jackson 2.15.2 and wins over the Jackson of the Operaton engine: its
 * FEEL engine (Scala module 2.22.1) then fails at engine build with "Scala module 2.22.1 requires Jackson Databind
 * version >= 2.22.0 and &lt; 2.23.0 - Found jackson-databind version 2.15.2". An Operaton application must keep
 * Jackson on the engine's generation (README, Install requirement); this module excludes that artifact, and this test
 * fails the day Jackson is back on 2.15: without an engine, so that it is not hidden behind another failure.
 */
class JacksonGenerationTest {

    @Test
    void jacksonDatabindIsTheGenerationTheEnginesFeelEngineRequires() throws URISyntaxException {
        assertThat(PackageVersion.VERSION.getMajorVersion()).isEqualTo(2);
        assertThat(PackageVersion.VERSION.getMinorVersion()).isEqualTo(22);
        Path source = Path.of(PackageVersion.class
                .getProtectionDomain()
                .getCodeSource()
                .getLocation()
                .toURI());
        assertThat(source.getFileName().toString()).matches("jackson-databind-2\\.22\\..*\\.jar");
    }
}
