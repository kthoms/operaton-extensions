/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.camundabridge.verification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClass;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.platform.engine.TestExecutionResult;
import org.junit.platform.testkit.engine.EngineTestKit;
import org.junit.platform.testkit.engine.Events;

/**
 * Install requirement of the extension's Spring test listener: Spring creates it and its configuration (Kotlin
 * classes) with kotlin-reflect on the class path, which the JUnit 5 artifact brings in transitively and the Spring
 * artifacts do not. Without it the extension's parse listener runs without its coverage collector ("Coverage state must
 * be initialized") and the Spring fixture fails. Observed on the bridge (Spring Boot 4, Operaton engine); not
 * reproduced on a native Camunda 7 engine.
 *
 * <p>The surefire execution {@code without-kotlin-reflect} runs this class with kotlin-reflect removed from the class
 * path; the other executions run it with kotlin-reflect, where the fixture succeeds (it is the fixture of
 * {@code springTestListenerReportsCoverage}).
 */
class KotlinReflectRequiredTest {

    private static final boolean ABSENT = "absent".equals(System.getProperty("kotlin-reflect"));

    @Test
    void theSpringFixtureNeedsKotlinReflect() {
        assertThat(kotlinReflectLoadable()).isEqualTo(!ABSENT);

        Events events = EngineTestKit.engine("junit-jupiter")
                .selectors(selectClass(ProcessTestCoverageVerificationTest.SpringFixture.class))
                .execute()
                .testEvents();
        if (!ABSENT) {
            events.assertStatistics(stats -> stats.succeeded(1).failed(0));
            return;
        }
        List<Throwable> failures = events.failed().stream()
                .map(event -> event.getPayload(TestExecutionResult.class)
                        .flatMap(TestExecutionResult::getThrowable)
                        .orElseThrow())
                .toList();
        assertThat(failures).hasSize(1);
        assertThat(failures.get(0)).isExactlyInstanceOf(IllegalArgumentException.class);
        assertThat(failures.get(0)).hasMessage("Coverage state must be initialized");
        // thrown by the extension's parse listener, whose collector the engine adapter did not wire in
        assertThat(failures.get(0).getStackTrace()[0].getClassName())
                .isEqualTo("org.camunda.community.process_test_coverage.engine.platform7.ElementCoverageParseListener");
    }

    private static boolean kotlinReflectLoadable() {
        try {
            Class.forName("kotlin.reflect.full.KClasses");
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }
}
