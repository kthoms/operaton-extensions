/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.healthprobes.spring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.mock.env.MockPropertySource;

class HealthGroupsEnvironmentPostProcessorTest {

    private static StandardEnvironment environment(String... properties) {
        StandardEnvironment environment = new StandardEnvironment();
        MockPropertySource source = new MockPropertySource("test");
        for (String property : properties) {
            int eq = property.indexOf('=');
            source.setProperty(property.substring(0, eq), property.substring(eq + 1));
        }
        environment.getPropertySources().addFirst(source);
        return environment;
    }

    private static StandardEnvironment process(String... properties) {
        StandardEnvironment environment = environment(properties);
        new HealthGroupsEnvironmentPostProcessor().postProcessEnvironment(environment, null);
        return environment;
    }

    @Test
    void addsTheDefaultChecksToBothGroupsAndEnablesTheProbes() {
        StandardEnvironment environment = process();

        assertThat(environment.getProperty("management.endpoint.health.probes.enabled"))
                .isEqualTo("true");
        assertThat(environment.getProperty("management.endpoint.health.group.liveness.include"))
                .isEqualTo("livenessState,operatonLiveness");
        assertThat(environment.getProperty("management.endpoint.health.group.readiness.include"))
                .isEqualTo("readinessState,operatonReadiness");
    }

    @Test
    void usesTheConfiguredChecks() {
        StandardEnvironment environment = process(
                "operaton.extensions.plugin.health-probes.liveness-checks=database,failedJobs",
                "operaton.extensions.plugin.health-probes.readiness-checks[0]=deployments");

        assertThat(environment.getProperty("management.endpoint.health.group.liveness.include"))
                .isEqualTo("livenessState,operatonLiveness");
        assertThat(environment.getProperty("management.endpoint.health.group.readiness.include"))
                .isEqualTo("readinessState,operatonReadiness");
    }

    @Test
    void anApplicationValueWins() {
        StandardEnvironment environment =
                process("management.endpoint.health.group.liveness.include=livenessState,custom");

        assertThat(environment.getProperty("management.endpoint.health.group.liveness.include"))
                .isEqualTo("livenessState,custom");
    }

    @Test
    void doesNothingWhenSwitchedOffOrWhenTheApplicationDisabledTheProbes() {
        for (String off : new String[] {
            "operaton.extensions.plugin.health-probes.enabled=false",
            "operaton.extensions.plugin.health-probes.configure-health-groups=false",
            "management.endpoint.health.probes.enabled=false"
        }) {
            assertThat(process(off).getPropertySources().contains(HealthGroupsEnvironmentPostProcessor.PROPERTY_SOURCE))
                    .as(off)
                    .isFalse();
        }
    }

    @Test
    void anUnknownCheckStopsTheApplicationNamingTheProperty() {
        assertThatThrownBy(() -> process("operaton.extensions.plugin.health-probes.readiness-checks=database,nope"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("operaton.extensions.plugin.health-probes.readiness-checks")
                .hasMessageContaining("'nope'");
    }

    @Test
    void anEmptyGroupListStopsTheApplicationNamingTheProperty() {
        assertThatThrownBy(() -> process("operaton.extensions.plugin.health-probes.liveness-checks="))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(
                        "operaton.extensions.plugin.health-probes.liveness-checks must name at least one check");
    }
}
