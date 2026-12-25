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
 * The extension's Spring test listener ({@code ProcessEngineCoverageTestExecutionListener}, a Kotlin class) needs
 * kotlin-reflect ({@code kotlin.reflect.full.KClasses}). Without it Spring skips the listener without a warning
 * (DEBUG: "Skipping candidate TestExecutionListener [...] due to a missing dependency ... Offending class:
 * kotlin/reflect/full/KClasses"), the extension's parse listener never gets its collector and the Spring fixture fails
 * with {@code IllegalArgumentException: Coverage state must be initialized}. The cause is class loading inside the
 * extension and Spring, with no bridge type involved (the listener class fails to load before any engine exists).
 *
 * <p>Who needs to add kotlin-reflect: only a consumer of the literal 3.0.1 jars. Maven resolves the 3.0.1
 * coordinates through relocation to {@code io.holunda.c7:*:2025.12.2}, whose parent POM declares kotlin-reflect as a
 * compile dependency of every artifact (so it arrives, also for a starter-only consumer); the 3.0.1 root POM declares
 * it only in the profile {@code activate-kotlin-support}, which a consumer does not activate.
 *
 * <p>The surefire execution {@code without-kotlin-reflect} runs this class with kotlin-reflect removed from the class
 * path; the other executions run it with kotlin-reflect, where the fixture succeeds (it is the fixture of
 * {@code springTestListenerReportsCoverage}). Not run on a native Camunda 7 engine.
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
        // root cause: the listener class cannot be loaded without kotlin-reflect (Spring skips it for that reason)
        java.util.Map<String, Throwable> skipped = new java.util.TreeMap<>();
        org.springframework.core.io.support.SpringFactoriesLoader.forDefaultResourceLocation(
                        KotlinReflectRequiredTest.class.getClassLoader())
                .load(
                        org.springframework.test.context.TestExecutionListener.class,
                        (type, name, failure) -> skipped.put(name, failure));
        assertThat(skipped)
                .containsKey("org.camunda.community.process_test_coverage.spring_test.platform7"
                        + ".ProcessEngineCoverageTestExecutionListener");
        Throwable cause = skipped.get("org.camunda.community.process_test_coverage.spring_test.platform7"
                + ".ProcessEngineCoverageTestExecutionListener");
        assertThat(cause)
                .isExactlyInstanceOf(NoClassDefFoundError.class)
                .hasMessageContaining("kotlin/reflect/full/KClasses");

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
