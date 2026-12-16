/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.healthprobes.spring;

import io.github.kthoms.operaton.plugin.healthprobes.HealthChecks;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.util.ClassUtils;

/**
 * Adds the configured checks to the Actuator health groups {@code liveness} and {@code readiness}: as
 * lowest-precedence defaults it enables the probes ({@code management.endpoint.health.probes.enabled}) and sets
 * {@code management.endpoint.health.group.liveness.include} and {@code ...readiness.include} to Spring Boot's own
 * availability state plus the group's indicator ({@code operatonLiveness}, {@code operatonReadiness}), which runs the
 * configured checks concurrently. Any value the application sets itself wins.
 * Does nothing when the plugin or the group configuration is switched off, when the Actuator health API is not on
 * the class path, or when the application disabled the probes.
 */
public class HealthGroupsEnvironmentPostProcessor implements EnvironmentPostProcessor {

    static final String PROPERTY_SOURCE = "operatonHealthProbesDefaults";

    private static final String PROBES = "management.endpoint.health.probes.enabled";
    private static final String LIVENESS_INCLUDE = "management.endpoint.health.group.liveness.include";
    private static final String READINESS_INCLUDE = "management.endpoint.health.group.readiness.include";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        if (!ClassUtils.isPresent(
                "org.springframework.boot.health.contributor.HealthIndicator",
                getClass().getClassLoader())) {
            return;
        }
        Binder binder = Binder.get(environment);
        String prefix = HealthProbesProperties.PREFIX;
        if (!binder.bind(prefix + ".enabled", Boolean.class).orElse(true)
                || !binder.bind(prefix + ".configure-health-groups", Boolean.class)
                        .orElse(true)
                || !binder.bind(PROBES, Boolean.class).orElse(true)) {
            return;
        }
        HealthProbesProperties defaults = new HealthProbesProperties();
        List<String> liveness = checks(binder, prefix + ".liveness-checks", defaults.getLivenessChecks());
        List<String> readiness = checks(binder, prefix + ".readiness-checks", defaults.getReadinessChecks());

        Map<String, Object> source = new LinkedHashMap<>();
        source.put(PROBES, "true");
        source.put(LIVENESS_INCLUDE, include("livenessState", "operatonLiveness"));
        source.put(READINESS_INCLUDE, include("readinessState", "operatonReadiness"));
        environment.getPropertySources().addLast(new MapPropertySource(PROPERTY_SOURCE, source));
    }

    private static List<String> checks(Binder binder, String property, List<String> defaultChecks) {
        List<String> checks =
                binder.bind(property, Bindable.listOf(String.class)).orElse(defaultChecks);
        if (checks.isEmpty()) {
            throw new IllegalArgumentException(property + " must name at least one check (" + HealthChecks.NAMES
                    + "); to leave the group to Spring Boot alone set "
                    + HealthProbesProperties.PREFIX + ".configure-health-groups=false");
        }
        for (String check : checks) {
            if (!HealthChecks.NAMES.contains(check)) {
                throw new IllegalArgumentException(
                        property + " contains the unknown check '" + check + "'; the checks are " + HealthChecks.NAMES);
            }
        }
        return checks;
    }

    private static String include(String availabilityState, String groupIndicator) {
        return availabilityState + "," + groupIndicator;
    }
}
