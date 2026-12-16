/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.sladeadlines.metrics;

import io.github.kthoms.operaton.plugin.sladeadlines.SlaBreach;
import io.github.kthoms.operaton.plugin.sladeadlines.SlaBreachListener;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Objects;

/**
 * Counts SLA breaches in a Micrometer registry: the counter {@value #BREACHES} with the tags {@code engine},
 * {@code process_definition_key}, {@code scope} ({@code PROCESS} or {@code TASK}) and {@code sla} (the SLA name).
 * Prometheus renders it as {@code operaton_sla_breaches_total}. The tags come from the deployed models, never from
 * business data, so their number is bounded by the models.
 *
 * <p>Use the registry that the {@code micrometer-metrics} plugin of this repository binds to: its meters and this
 * counter then appear side by side, with the same {@code engine} and {@code process_definition_key} tag keys. The
 * class is the only one that needs Micrometer; register it with {@code SlaDeadlinesPlugin#addBreachListener}. Thread
 * safe; Micrometer returns the same counter for the same name and tags.
 */
public final class MicrometerSlaBreachListener implements SlaBreachListener {

    /** Name of the counter. */
    public static final String BREACHES = "operaton.sla.breaches";

    /** Tag key: the process engine name. */
    public static final String TAG_ENGINE = "engine";

    /** Tag key: the process definition key. */
    public static final String TAG_PROCESS_DEFINITION_KEY = "process_definition_key";

    /** Tag key: {@code PROCESS} or {@code TASK}. */
    public static final String TAG_SCOPE = "scope";

    /** Tag key: the SLA name. */
    public static final String TAG_SLA = "sla";

    private final MeterRegistry registry;

    /** @param registry the registry the counter is registered in */
    public MicrometerSlaBreachListener(MeterRegistry registry) {
        this.registry = Objects.requireNonNull(registry, "registry");
    }

    @Override
    public void onBreach(SlaBreach breach) {
        Counter.builder(BREACHES)
                .description("SLA breaches detected, by process definition, scope and SLA name")
                .tag(TAG_ENGINE, breach.engineName())
                .tag(TAG_PROCESS_DEFINITION_KEY, breach.processDefinitionKey())
                .tag(TAG_SCOPE, breach.scope().name())
                .tag(TAG_SLA, breach.slaName())
                .register(registry)
                .increment();
    }
}
