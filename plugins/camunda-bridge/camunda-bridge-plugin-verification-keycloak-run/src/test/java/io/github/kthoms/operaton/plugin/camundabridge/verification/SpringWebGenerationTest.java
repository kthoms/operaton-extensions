/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.camundabridge.verification;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URISyntaxException;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestTemplate;

/**
 * Install requirement: camunda-platform-7-keycloak declares spring-web 6.2 (Spring Boot 3.5), which fails on the
 * Spring 7 core of the Operaton engine with {@code NoClassDefFoundError:
 * org/springframework/util/MimeType$SpecificityComparator}.
 * An Operaton application must manage spring-web to its Spring 7 generation (README, Install requirement). This module
 * does, and this test fails the day it stops: without a container, so that it is not hidden behind another failure.
 */
class SpringWebGenerationTest {

    @Test
    void springWebIsTheSpring7Generation() throws URISyntaxException {
        Path source = Path.of(RestTemplate.class
                .getProtectionDomain()
                .getCodeSource()
                .getLocation()
                .toURI());

        assertThat(source.getFileName().toString()).matches("spring-web-7\\..*\\.jar");
    }
}
