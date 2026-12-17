/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.kubernetesjob;

import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.ProcessEngineConfiguration;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.runtime.Incident;
import org.operaton.bpm.engine.runtime.ProcessInstance;

/**
 * Base of the engine tests: an embedded engine (H2) with the plugin pointing at a real k3s cluster, see {@code
 * operaton.cfg.xml}. Every test starts without Jobs in the test namespace.
 */
abstract class AbstractClusterEngineTest {

    static final Duration WAIT = Duration.ofSeconds(120);

    /** One engine per test class, on its own in-memory database: the plugin and its worker belong to it. */
    static ProcessEngine engine;

    @BeforeAll
    static void startEngine() {
        ProcessEngineConfiguration configuration =
                ProcessEngineConfiguration.createProcessEngineConfigurationFromResource("operaton.cfg.xml");
        configuration.setJdbcUrl("jdbc:h2:mem:kubernetes-job-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=1000");
        engine = configuration.buildProcessEngine();
    }

    @BeforeEach
    void cleanCluster() {
        // a process instance (and so its external task) left by an earlier test must not be picked up by this one
        cancelRunningInstances();
        ClusterSupport.deleteAllJobs();
    }

    /** Deletes every running process instance of the engine, and with it its external tasks. */
    static void cancelRunningInstances() {
        engine.getRuntimeService()
                .createProcessInstanceQuery()
                .list()
                .forEach(i -> engine.getRuntimeService().deleteProcessInstance(i.getId(), "cleanup of the test"));
    }

    @AfterAll
    static void stopEngine() {
        plugin().close();
        engine.close();
    }

    static KubernetesJobConnectorPlugin plugin() {
        List<?> plugins =
                ((ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration()).getProcessEnginePlugins();
        return plugins.stream()
                .filter(KubernetesJobConnectorPlugin.class::isInstance)
                .map(KubernetesJobConnectorPlugin.class::cast)
                .findFirst()
                .orElseThrow();
    }

    static ProcessInstance start(String key) {
        return engine.getRuntimeService().startProcessInstanceByKey(key);
    }

    static Object historic(ProcessInstance instance, String variable) {
        HistoricVariableInstance value = historicInstance(instance, variable);
        return value == null ? null : value.getValue();
    }

    static HistoricVariableInstance historicInstance(ProcessInstance instance, String variable) {
        return engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName(variable)
                .singleResult();
    }

    /** Waits until the instance ended and returns the id of the end event it ended at. */
    static String awaitEnd(ProcessInstance instance) {
        return await().atMost(WAIT)
                .pollInterval(Duration.ofMillis(500))
                .until(() -> endActivity(instance), id -> id != null);
    }

    static String endActivity(ProcessInstance instance) {
        var historic = engine.getHistoryService()
                .createHistoricProcessInstanceQuery()
                .processInstanceId(instance.getId())
                .finished()
                .singleResult();
        return historic == null ? null : historic.getEndActivityId();
    }

    static Incident awaitIncident(ProcessInstance instance) {
        return await().atMost(WAIT)
                .pollInterval(Duration.ofMillis(500))
                .until(
                        () -> engine.getRuntimeService()
                                .createIncidentQuery()
                                .processInstanceId(instance.getId())
                                .singleResult(),
                        incident -> incident != null);
    }

    static String activityInstanceId(ProcessInstance instance, String activityId) {
        return engine.getHistoryService()
                .createHistoricActivityInstanceQuery()
                .processInstanceId(instance.getId())
                .activityId(activityId)
                .singleResult()
                .getId();
    }
}
