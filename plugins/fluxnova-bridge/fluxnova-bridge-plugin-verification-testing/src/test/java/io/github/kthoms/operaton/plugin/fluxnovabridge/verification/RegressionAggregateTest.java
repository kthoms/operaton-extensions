/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.verification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import org.junit.jupiter.api.Test;

/**
 * The released {@code fluxnova-bpm-testing-regression:2.0.0} (the 1-class aggregate of {@code fluxnova-bpm-testing},
 * {@code -mockito} and {@code -process-coverage}) loads a representative class of each of the three without a
 * classpath conflict: the aggregate declares them as compile dependencies and this module excludes the same
 * transitive engine group from every one of the four testing-family artifacts, so no duplicate or shadowed class of
 * the engine, Spring Boot starters or webapp reaches this classpath.
 */
class RegressionAggregateTest {

    @Test
    void aggregateJarOnClasspath() throws ClassNotFoundException {
        Class<?> aggregateMarker = Class.forName("org.finos.fluxnova.bpm.test.ProcessTestApplication");
        assertThat(aggregateMarker
                        .getProtectionDomain()
                        .getCodeSource()
                        .getLocation()
                        .toString())
                .as("the marker class of the aggregate itself must come from fluxnova-bpm-testing-regression")
                .contains("fluxnova-bpm-testing-regression");
    }

    @Test
    void fluxnovaBpmTestingRegressionAggregateLoadsAllThree() {
        // one representative, directly used, class of each of the three aggregated artifacts loads without
        // NoClassDefFoundError or a LinkageError from a duplicate/shadowed definition
        assertThatCode(() -> Class.forName("org.finos.fluxnova.bpm.test.coverage.ProcessCoverage"))
                .as("fluxnova-bpm-testing")
                .doesNotThrowAnyException();
        assertThatCode(() -> Class.forName("org.finos.fluxnova.bpm.test.mockito.FluxnovaMockito"))
                .as("fluxnova-bpm-testing-mockito")
                .doesNotThrowAnyException();
        assertThatCode(() -> Class.forName(
                        "org.finos.fluxnova.bpm.test.engine.ProcessCoverageInMemProcessEngineConfiguration"))
                .as("fluxnova-bpm-testing-process-coverage")
                .doesNotThrowAnyException();
    }
}
