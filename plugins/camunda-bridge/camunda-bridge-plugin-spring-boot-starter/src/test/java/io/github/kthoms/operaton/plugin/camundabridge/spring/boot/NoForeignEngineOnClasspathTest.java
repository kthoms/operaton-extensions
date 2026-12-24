/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.camundabridge.spring.boot;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Repeats on every build what the Enforcer rule ban-foreign-engine guarantees: the foreign engine is not on the classpath. */
class NoForeignEngineOnClasspathTest {

    @Test
    void foreignEngineIsNotOnTheClasspath() {
        List<String> jars = Arrays.stream(System.getProperty("java.class.path").split(File.pathSeparator))
                .map(entry -> new File(entry).getName())
                .toList();

        // the property must really list the test classpath, or the assertion below proves nothing
        assertThat(jars).anyMatch(jar -> jar.startsWith("junit-jupiter-api"));
        assertThat(jars)
                .noneMatch(jar -> jar.startsWith("camunda-engine")
                        || jar.startsWith("camunda-bpm-junit5")
                        || jar.startsWith("camunda-bpm-assert")
                        || jar.startsWith("camunda-bpm-spring-boot-starter")
                        || jar.startsWith("camunda-engine-dmn")
                        || jar.startsWith("camunda-engine-feel"));
    }
}
