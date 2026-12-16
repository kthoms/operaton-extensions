/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.healthprobes.spring;

import io.github.kthoms.operaton.plugin.healthprobes.CheckResult;
import io.github.kthoms.operaton.plugin.healthprobes.HealthProbesPlugin;
import java.util.Set;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;

/**
 * Exposes one named check of the {@link HealthProbesPlugin} as an Actuator health indicator. The check is
 * time-bounded by the plugin, so the indicator never blocks the health endpoint for longer than the time-out. Until
 * the process engine is built the indicator is DOWN.
 */
final class OperatonHealthIndicator implements HealthIndicator {

    private final HealthProbesPlugin plugin;
    private final String checkName;
    private final Set<String> group;

    /** @param group the checks to start together with this one (includes this check) */
    OperatonHealthIndicator(HealthProbesPlugin plugin, String checkName, Set<String> group) {
        this.plugin = plugin;
        this.checkName = checkName;
        this.group = group;
    }

    @Override
    public Health health() {
        if (!plugin.isEngineStarted()) {
            return Health.down()
                    .withDetail("detail", "the process engine has not started yet")
                    .build();
        }
        plugin.getHealthChecks().prefetch(group);
        CheckResult result = plugin.getHealthChecks().check(checkName);
        return (result.isUp() ? Health.up() : Health.down())
                .withDetail("detail", result.detail())
                .withDetail("durationMillis", result.duration().toMillis())
                .build();
    }
}
