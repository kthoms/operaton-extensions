/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.bigquery;

import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.github.kthoms.operaton.connector.bigquery.RestStubs.JOBS;
import static io.github.kthoms.operaton.connector.bigquery.RestStubs.config;
import static io.github.kthoms.operaton.connector.bigquery.RestStubs.createJob;
import static io.github.kthoms.operaton.connector.bigquery.RestStubs.createdJob;
import static io.github.kthoms.operaton.connector.bigquery.RestStubs.error;
import static io.github.kthoms.operaton.connector.bigquery.RestStubs.foundJob;
import static io.github.kthoms.operaton.connector.bigquery.RestStubs.getJob;
import static io.github.kthoms.operaton.connector.bigquery.RestStubs.loadStatistics;
import static io.github.kthoms.operaton.connector.bigquery.RestStubs.startServer;
import static io.github.kthoms.operaton.connector.bigquery.RestStubs.verifyNoUnmatchedAndReset;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;

/**
 * A job that fails after BigQuery accepted the load job and is retried by the engine must not start a second load:
 * both runs carry the same job id, the second finds the first (HTTP 409) and reuses it (WireMock, TEST-6).
 */
class RestEngineRetryTest {

    static final WireMockServer wm = startServer();

    private ProcessEngine engine;
    private BigqueryPlugin plugin;

    @BeforeEach
    void startEngine() {
        BigqueryConnectionConfig config = config(wm);
        plugin = new BigqueryPlugin();
        plugin.setConnections(Map.of("main", config));
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("bigquery-retry-" + UUID.randomUUID());
        configuration.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID());
        configuration.setJobExecutorActivate(false);
        configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
        configuration.getProcessEnginePlugins().add(new SpinProcessEnginePlugin());
        configuration.getProcessEnginePlugins().add(plugin);
        engine = configuration.buildProcessEngine();
        engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/bigquery-load.bpmn")
                .deploy();
    }

    @AfterEach
    void stopEngine() {
        engine.close();
        plugin.close();
        verifyNoUnmatchedAndReset(wm);
    }

    @AfterAll
    static void stopServer() {
        wm.stop();
    }

    @Test
    void aRetriedEngineJobReusesTheLoadJobTheFirstRunStarted() {
        // the first run: the job is created and running, then asking for its state fails (HTTP 503)
        wm.stubFor(createJob()
                .inScenario("create")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(createdJob("RUNNING", "load", "{\"creationTime\":\"1\"}", null))
                .willSetStateTo("created"));
        // the second run: BigQuery knows the job id
        wm.stubFor(createJob()
                .inScenario("create")
                .whenScenarioStateIs("created")
                .willReturn(error(409, "duplicate", "Already Exists: Job x")));
        wm.stubFor(getJob().inScenario("get")
                .whenScenarioStateIs(Scenario.STARTED)
                .willReturn(error(503, "backendError", "Service unavailable"))
                .willSetStateTo("recovered"));
        wm.stubFor(getJob().inScenario("get")
                .whenScenarioStateIs("recovered")
                .willReturn(foundJob("DONE", "load", loadStatistics(), null)));

        ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("bigquery-load");
        Job job = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult();

        assertThatThrownBy(() -> engine.getManagementService().executeJob(job.getId()))
                .hasMessageContaining("HTTP 503");
        assertThat(engine.getManagementService()
                        .createJobQuery()
                        .jobId(job.getId())
                        .singleResult()
                        .getRetries())
                .isEqualTo(job.getRetries() - 1);

        engine.getManagementService().executeJob(job.getId());

        List<LoggedRequest> posts = wm.findAll(postRequestedFor(urlPathEqualTo(JOBS)));
        assertThat(posts).hasSize(2);
        String id = com.google.gson.JsonParser.parseString(posts.get(0).getBodyAsString())
                .getAsJsonObject()
                .getAsJsonObject("jobReference")
                .get("jobId")
                .getAsString();
        assertThat(posts.get(1).getBodyAsString()).contains("\"jobId\":\"" + id + "\"");
        assertThat(id).startsWith("operaton-l-");
        assertThat(variable(instance, "loadJobId")).isEqualTo(id);
        assertThat(variable(instance, "loadReused")).isEqualTo(true);
        assertThat(variable(instance, "loadedRows")).isEqualTo(7L);
        assertThat(engine.getHistoryService()
                        .createHistoricProcessInstanceQuery()
                        .processInstanceId(instance.getId())
                        .finished()
                        .count())
                .isEqualTo(1);
    }

    @Test
    void twoInstancesGetDifferentJobIds() {
        wm.stubFor(createJob().willReturn(createdJob("DONE", "load", loadStatistics(), null)));
        String[] ids = new String[2];
        for (int i = 0; i < 2; i++) {
            ProcessInstance instance = engine.getRuntimeService().startProcessInstanceByKey("bigquery-load");
            Job job = engine.getManagementService()
                    .createJobQuery()
                    .processInstanceId(instance.getId())
                    .singleResult();
            engine.getManagementService().executeJob(job.getId());
            ids[i] = (String) variable(instance, "loadJobId");
        }
        assertThat(ids[0]).isNotEqualTo(ids[1]);
    }

    private Object variable(ProcessInstance instance, String name) {
        HistoricVariableInstance value = engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName(name)
                .singleResult();
        return value == null ? null : value.getValue();
    }
}
