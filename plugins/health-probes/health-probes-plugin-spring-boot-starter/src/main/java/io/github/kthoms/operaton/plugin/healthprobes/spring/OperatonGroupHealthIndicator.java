/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.healthprobes.spring;

import io.github.kthoms.operaton.plugin.healthprobes.CheckResult;
import io.github.kthoms.operaton.plugin.healthprobes.HealthProbesPlugin;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;

/**
 * The checks of one Actuator health group (liveness or readiness) as one indicator: it runs them concurrently in one
 * call of the plugin, so the group takes as long as its slowest check, and reports one detail entry per check. It shares
 * nothing with other indicators or probes, so it behaves the same on the servlet and on the reactive health endpoint
 * (which evaluates indicators on other threads). DOWN when any check is DOWN.
 */
final class OperatonGroupHealthIndicator implements HealthIndicator {

    private final HealthProbesPlugin plugin;
    private final List<String> checks;

    OperatonGroupHealthIndicator(HealthProbesPlugin plugin, List<String> checks) {
        this.plugin = plugin;
        if (checks.isEmpty()) {
            throw new IllegalArgumentException("A health group needs at least one check");
        }
        this.checks = List.copyOf(checks);
    }

    @Override
    public Health health() {
        if (!plugin.isEngineStarted()) {
            return Health.down()
                    .withDetail("detail", "the process engine has not started yet")
                    .build();
        }
        List<CheckResult> results = plugin.getHealthChecks().check(checks);
        boolean up = results.stream().allMatch(CheckResult::isUp);
        Health.Builder builder = up ? Health.up() : Health.down();
        for (CheckResult result : results) {
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("status", result.status().name());
            detail.put("detail", result.detail());
            detail.put("durationMillis", result.duration().toMillis());
            builder.withDetail(result.name(), detail);
        }
        return builder.build();
    }
}
