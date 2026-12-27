/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.bigquery;

import com.google.cloud.bigquery.StandardSQLTypeName;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.history.HistoricVariableInstance;
import org.operaton.bpm.engine.repository.Deployment;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/**
 * Base of the engine tests: an embedded engine (H2) with the Connect plugin and the BigQuery plugin pointing at the
 * emulator, see {@code operaton.cfg.xml}. The dataset has the table {@code orders} (three rows) and an empty table
 * {@code audit}.
 */
abstract class AbstractEngineTest {

    static final String DATASET;

    static {
        DATASET = EmulatorSupport.newDataset();
        System.setProperty("bigquery.test.dataset", DATASET);
        EmulatorSupport.newTable(
                DATASET,
                "orders",
                "id",
                StandardSQLTypeName.INT64,
                "customer",
                StandardSQLTypeName.STRING,
                "amount",
                StandardSQLTypeName.NUMERIC,
                "created",
                StandardSQLTypeName.TIMESTAMP);
        EmulatorSupport.newTable(
                DATASET,
                "audit",
                "month",
                StandardSQLTypeName.STRING,
                "total",
                StandardSQLTypeName.NUMERIC,
                "orders",
                StandardSQLTypeName.INT64);
        EmulatorSupport.seed(
                DATASET,
                "orders",
                List.of(
                        Map.of("id", 1, "customer", "acme", "amount", "10.50", "created", "2026-01-05T10:00:00Z"),
                        Map.of("id", 2, "customer", "acme", "amount", "99.99", "created", "2026-01-06T11:30:00Z"),
                        Map.of("id", 3, "customer", "globex", "amount", "5.00", "created", "2026-01-07T12:00:00Z")));
    }

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder().build();

    static void deploy(String... resources) {
        var deployment = engine.getRepositoryService().createDeployment().name("bigquery-test");
        for (String resource : resources) {
            deployment.addClasspathResource("bpmn/" + resource + ".bpmn");
        }
        Deployment deployed = deployment.deploy();
        engine.manageDeployment(deployed);
    }

    static ProcessInstance start(String processKey, Map<String, Object> variables) {
        return engine.getRuntimeService().startProcessInstanceByKey(processKey, variables);
    }

    /** Executes the job of the instance once, as the job executor would; returns the job that was run. */
    static Job executeJob(ProcessInstance instance) {
        Job job = engine.getManagementService()
                .createJobQuery()
                .processInstanceId(instance.getId())
                .singleResult();
        engine.getManagementService().executeJob(job.getId());
        return job;
    }

    static Object historic(ProcessInstance instance, String variable) {
        HistoricVariableInstance value = engine.getHistoryService()
                .createHistoricVariableInstanceQuery()
                .processInstanceId(instance.getId())
                .variableName(variable)
                .singleResult();
        return value == null ? null : value.getValue();
    }
}
