/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.camundabridge.verification;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.camunda.bpm.engine.impl.batch.BatchEntity;
import org.camunda.bpm.engine.impl.batch.BatchJobConfiguration;
import org.camunda.bpm.engine.impl.batch.BatchJobHandler;
import org.camunda.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.camunda.bpm.engine.impl.interceptor.CommandContext;
import org.camunda.bpm.engine.impl.jobexecutor.JobDeclaration;
import org.camunda.bpm.engine.impl.persistence.entity.ExecutionEntity;
import org.camunda.bpm.engine.impl.persistence.entity.JobEntity;
import org.camunda.bpm.engine.impl.persistence.entity.MessageEntity;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;

/**
 * The configuration members the released custom-batch plugin and builder read and write
 * ({@code get/setCustomBatchJobHandlers}, the batch size settings), against the Camunda 7 view of an Operaton
 * configuration. The handler is a minimal Camunda 7 {@link BatchJobHandler}, so this test reaches the configuration
 * members first.
 */
class BatchConfigurationMembersTest {

    /** A Camunda 7 batch handler that does nothing: the registration is what is tested. */
    static final class InertHandler implements BatchJobHandler<String> {
        @Override
        public String getType() {
            return "inert-type";
        }

        @Override
        public byte[] writeConfiguration(String configuration) {
            return configuration.getBytes();
        }

        @Override
        public String readConfiguration(byte[] serializedConfiguration) {
            return new String(serializedConfiguration);
        }

        @Override
        public JobDeclaration<?, MessageEntity> getJobDeclaration() {
            return null;
        }

        @Override
        public boolean createJobs(BatchEntity batch) {
            return true;
        }

        @Override
        public void deleteJobs(BatchEntity batch) {}

        @Override
        public int calculateInvocationsPerBatchJob(String batchType, String configuration) {
            return 1;
        }

        @Override
        public void execute(
                BatchJobConfiguration configuration,
                ExecutionEntity execution,
                CommandContext commandContext,
                String tenantId) {}

        @Override
        public BatchJobConfiguration newConfiguration(String canonicalString) {
            return null;
        }

        @Override
        public void onDelete(BatchJobConfiguration configuration, JobEntity jobEntity) {}
    }

    @Test
    void customBatchJobHandlersAreTheOperatonListAndKeepTheCamundaObjects() {
        org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl operaton =
                new org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration();
        ProcessEngineConfigurationImpl foreign = ProcessEngineConfigurationImpl.of(operaton);
        assertThat(foreign.getCustomBatchJobHandlers())
                .as("unset before init, as in Camunda 7")
                .isNull();

        InertHandler handler = new InertHandler();
        List<BatchJobHandler<?>> handlers = new ArrayList<>();
        foreign.setCustomBatchJobHandlers(handlers);
        handlers.add(handler);

        assertThat(operaton.getCustomBatchJobHandlers()).hasSize(1);
        assertThat(operaton.getCustomBatchJobHandlers().get(0).getType()).isEqualTo("inert-type");
        assertThat(foreign.getCustomBatchJobHandlers()).containsExactly(handler);
        assertThat(foreign.getCustomBatchJobHandlers().get(0)).isSameAs(handler);
    }

    @Test
    void batchSizeSettingsAreOperatonsAndDefaultsCarryOver() {
        ProcessEngine engine = BatchEngines.start("batch-config", null, false, null);
        try {
            ProcessEngineConfigurationImpl foreign = (ProcessEngineConfigurationImpl)
                    BatchEngines.foreign(engine).getProcessEngineConfiguration();
            org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl operaton =
                    (org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl)
                            engine.getProcessEngineConfiguration();
            assertThat(foreign.getBatchJobsPerSeed()).isEqualTo(operaton.getBatchJobsPerSeed());
            assertThat(foreign.getInvocationsPerBatchJob()).isEqualTo(operaton.getInvocationsPerBatchJob());
            Map<String, Integer> byType = foreign.getInvocationsPerBatchJobByBatchType();
            assertThat(byType).isEqualTo(operaton.getInvocationsPerBatchJobByBatchType());
            assertThat(foreign.getBatchJobsPerSeed()).isEqualTo(100);
            assertThat(foreign.getInvocationsPerBatchJob()).isEqualTo(1);
        } finally {
            engine.close();
        }
    }
}
