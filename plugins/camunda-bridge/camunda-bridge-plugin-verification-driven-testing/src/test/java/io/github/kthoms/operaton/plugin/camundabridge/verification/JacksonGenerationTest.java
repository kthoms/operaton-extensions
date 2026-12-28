/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.camundabridge.verification;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.core.Version;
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
    void jacksonDatabindIsTheGenerationTheEnginesFeelEngineRequires() throws Exception {
        // the FEEL engine's Scala module (shaded into feel-engine) requires the databind of its own minor (Scala module
        // 2.22.1 -> 2.22.x), and the minor follows the Operaton line: it is read from the module, not hard-coded
        Object scalaModule = Class.forName("com.fasterxml.jackson.module.scala.DefaultScalaModule$")
                .getField("MODULE$")
                .get(null);
        Version required = ((com.fasterxml.jackson.databind.Module) scalaModule).version();

        assertThat(PackageVersion.VERSION.getMajorVersion()).isEqualTo(required.getMajorVersion());
        assertThat(PackageVersion.VERSION.getMinorVersion()).isEqualTo(required.getMinorVersion());
        assertThat(jarOf(PackageVersion.class)).doesNotStartWith("jackson-databind-2.15.");
    }

    private static String jarOf(Class<?> type) throws URISyntaxException {
        return Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI())
                .getFileName()
                .toString();
    }
}
