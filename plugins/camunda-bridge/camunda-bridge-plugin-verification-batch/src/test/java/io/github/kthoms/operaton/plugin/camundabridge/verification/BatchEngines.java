/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.camundabridge.verification;

import io.github.kthoms.operaton.plugin.camundabridge.CamundaBridgePlugin;
import io.github.kthoms.operaton.plugin.camundabridge.core.Bridge;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.camunda.community.batch.plugin.CustomBatchHandlerPlugin;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.impl.jobexecutor.DefaultJobExecutor;

/**
 * The engine of every custom-batch test: a real H2 engine, history level full, one retry, a job executor with three
 * threads, and the released {@link CustomBatchHandlerPlugin} installed through the bridge.
 */
final class BatchEngines {

    private BatchEngines() {}

    /**
     * @param jdbcUrl the H2 URL, or {@code null} for a private in-memory database
     * @param jobExecutorActivate whether the job executor starts with the engine
     * @param probe an Operaton plugin run after the bridge (its {@code postInit} sees the finished configuration), or
     *     {@code null}
     */
    static ProcessEngine start(
            String prefix,
            String jdbcUrl,
            boolean jobExecutorActivate,
            ProcessEnginePlugin probe,
            org.camunda.community.batch.CustomBatchJobHandler<?>... handlers) {
        String name = prefix + "-" + UUID.randomUUID();
        List<org.camunda.bpm.engine.impl.batch.BatchJobHandler<?>> foreignHandlers = new ArrayList<>(List.of(handlers));
        CamundaBridgePlugin bridge = new CamundaBridgePlugin();
        bridge.setForeignPlugins(List.of(CustomBatchHandlerPlugin.of(foreignHandlers)));

        DefaultJobExecutor jobExecutor = new DefaultJobExecutor();
        jobExecutor.setCorePoolSize(3);
        jobExecutor.setMaxPoolSize(3);
        jobExecutor.setWaitTimeInMillis(100);
        jobExecutor.setMaxWait(500);

        StandaloneInMemProcessEngineConfiguration cfg = new StandaloneInMemProcessEngineConfiguration();
        cfg.setProcessEngineName(name);
        cfg.setJdbcUrl(jdbcUrl != null ? jdbcUrl : "jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        cfg.setDatabaseSchemaUpdate("true");
        cfg.setHistory("full");
        cfg.setEnforceHistoryTimeToLive(false);
        cfg.setDefaultNumberOfRetries(1);
        cfg.setBatchPollTime(1);
        cfg.setJobExecutor(jobExecutor);
        cfg.setJobExecutorActivate(jobExecutorActivate);
        List<ProcessEnginePlugin> plugins = new ArrayList<>();
        plugins.add(bridge);
        if (probe != null) {
            plugins.add(probe);
        }
        cfg.setProcessEnginePlugins(plugins);
        return cfg.buildProcessEngine();
    }

    /** The Camunda 7 view of an engine: what an extension's code sees. */
    static org.camunda.bpm.engine.ProcessEngine foreign(ProcessEngine engine) {
        return Bridge.toForeign(engine, org.camunda.bpm.engine.ProcessEngine.class);
    }
}
