/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyarchives3.internal;

import java.util.List;
import org.operaton.bpm.engine.authorization.Permissions;
import org.operaton.bpm.engine.batch.Batch;
import org.operaton.bpm.engine.impl.batch.BatchEntity;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.operaton.bpm.engine.impl.util.ClockUtil;

/** Creates archive batches inside a running engine command. Stateless. */
public final class ArchiveBatches {

    private final ArchiveBatchJobHandler handler;
    private final Settings settings;

    public ArchiveBatches(ArchiveBatchJobHandler handler, Settings settings) {
        this.handler = handler;
        this.settings = settings;
    }

    /**
     * Creates a batch for the process instance ids, with its seed job, in the running transaction.
     *
     * @param commandContext the running command
     * @param processInstanceIds the ids, not empty
     * @return the batch
     */
    public Batch create(CommandContext commandContext, List<String> processInstanceIds) {
        if (processInstanceIds.isEmpty()) {
            throw new IllegalArgumentException("An archive batch needs at least one process instance id");
        }
        ProcessEngineConfigurationImpl engine = commandContext.getProcessEngineConfiguration();
        if (engine.getBatchHandlers().get(ArchiveBatchJobHandler.TYPE) != handler) {
            throw new IllegalStateException("The archive batch handler of this plugin is not registered in the engine '"
                    + engine.getProcessEngineName() + "'");
        }
        engine.getCommandCheckers().forEach(checker -> checker.checkCreateBatch(Permissions.CREATE));

        int perJob = settings.instancesPerJob();
        BatchEntity batch = new BatchEntity();
        batch.setType(ArchiveBatchJobHandler.TYPE);
        batch.setStartTime(ClockUtil.getCurrentTime());
        batch.setInvocationsPerBatchJob(perJob);
        batch.setBatchJobsPerSeed(settings.jobsPerSeed() > 0 ? settings.jobsPerSeed() : engine.getBatchJobsPerSeed());
        batch.setTotalJobs(Math.toIntExact((processInstanceIds.size() + (long) perJob - 1) / perJob));
        batch.setConfigurationBytes(new ArchiveBatchConfiguration(processInstanceIds, null).toBytes());
        commandContext.getBatchManager().insertBatch(batch);

        batch.createSeedJobDefinition(null);
        batch.createBatchJobDefinition();
        batch.createMonitorJobDefinition();
        batch.fireHistoricStartEvent();
        batch.createSeedJob();
        return batch;
    }
}
