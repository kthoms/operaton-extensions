/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyarchives3.internal;

import io.github.kthoms.operaton.plugin.historyarchives3.HistoryArchiveException;
import java.util.ArrayList;
import java.util.List;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.impl.batch.BatchEntity;
import org.operaton.bpm.engine.impl.batch.BatchJobConfiguration;
import org.operaton.bpm.engine.impl.batch.BatchJobContext;
import org.operaton.bpm.engine.impl.batch.BatchJobDeclaration;
import org.operaton.bpm.engine.impl.batch.BatchJobHandler;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.db.DbEntity;
import org.operaton.bpm.engine.impl.db.entitymanager.OptimisticLockingListener;
import org.operaton.bpm.engine.impl.db.entitymanager.OptimisticLockingResult;
import org.operaton.bpm.engine.impl.db.entitymanager.operation.DbEntityOperation;
import org.operaton.bpm.engine.impl.db.entitymanager.operation.DbOperation;
import org.operaton.bpm.engine.impl.interceptor.CommandContext;
import org.operaton.bpm.engine.impl.jobexecutor.JobDeclaration;
import org.operaton.bpm.engine.impl.persistence.entity.ByteArrayEntity;
import org.operaton.bpm.engine.impl.persistence.entity.ExecutionEntity;
import org.operaton.bpm.engine.impl.persistence.entity.JobEntity;
import org.operaton.bpm.engine.impl.persistence.entity.JobManager;
import org.operaton.bpm.engine.impl.persistence.entity.MessageEntity;
import org.operaton.bpm.engine.impl.util.ClockUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The engine {@link BatchJobHandler} of the archive batch: the seed job splits the process instance
 * ids of the batch into batch execution jobs of {@code instancesPerJob} ids each; each job archives
 * its ids (see {@link Archiver}). Uses the engine's internal batch SPI, which is not public API.
 *
 * <p>Called concurrently by the job executor; holds only immutable state and a thread-safe
 * {@link Archiver}. A job archives every id, collects the failures of single instances (S3, their
 * history) and then throws one exception, so the engine retries the job and finally raises an
 * incident; the retry is cheap because ids that are archived already are skipped. Any other failure
 * (database, engine) ends the job at once. The batch size is {@code instancesPerJob}; the engine's
 * {@code invocationsPerBatchJobByBatchType} does not apply to this batch type.
 */
public final class ArchiveBatchJobHandler
        implements BatchJobHandler<ArchiveBatchConfiguration>, OptimisticLockingListener {

    /** The batch type, also the job handler type of the batch execution jobs. */
    public static final String TYPE = "history-archive-s3";

    private static final Logger LOG = LoggerFactory.getLogger(ArchiveBatchJobHandler.class);
    private static final int MESSAGE_FAILURES = 5;
    private static final int MESSAGE_LENGTH = 200;

    private final Settings settings;
    private final Archiver archiver;
    private final BatchJobDeclaration jobDeclaration = new BatchJobDeclaration(TYPE);

    public ArchiveBatchJobHandler(Settings settings, Archiver archiver) {
        this.settings = settings;
        this.archiver = archiver;
    }

    @Override
    public String getType() {
        return TYPE;
    }

    // ---- creating jobs -----------------------------------------------------------------------

    @Override
    public boolean createJobs(BatchEntity batch) {
        CommandContext commandContext = Context.getCommandContext();
        JobManager jobManager = commandContext.getJobManager();
        ArchiveBatchConfiguration configuration = readConfiguration(batch.getConfigurationBytes());

        List<String> remaining = configuration.processInstanceIds();
        int perJob = batch.getInvocationsPerBatchJob();
        if (perJob < 1) {
            throw new ProcessEngineException(
                    "The archive batch " + batch.getId() + " has invocationsPerBatchJob " + perJob);
        }
        int toProcess = (int) Math.min((long) perJob * batch.getBatchJobsPerSeed(), remaining.size());

        List<String> window = remaining.subList(0, toProcess);
        int createdJobs = 0;
        while (!window.isEmpty()) {
            List<String> slice = window.subList(0, Math.min(perJob, window.size()));

            ByteArrayEntity stored = new ByteArrayEntity();
            stored.setBytes(new ArchiveBatchConfiguration(slice, batch.getId()).toBytes());
            commandContext.getByteArrayManager().insert(stored);

            JobEntity job = jobDeclaration.createJobInstance(new BatchJobContext(batch, stored));
            jobManager.insertAndHintJobExecutor(job);

            slice.clear();
            createdJobs++;
        }

        batch.setJobsCreated(batch.getJobsCreated() + createdJobs);
        batch.setConfigurationBytes(configuration.toBytes());
        LOG.debug("Archive batch {}: created {} jobs, {} ids left", batch.getId(), createdJobs, remaining.size());
        return remaining.isEmpty();
    }

    @Override
    public JobDeclaration<BatchJobContext, MessageEntity> getJobDeclaration() {
        return jobDeclaration;
    }

    @Override
    public void deleteJobs(BatchEntity batch) {
        for (JobEntity job : Context.getCommandContext()
                .getJobManager()
                .findJobsByJobDefinitionId(batch.getBatchJobDefinitionId())) {
            job.delete();
        }
    }

    // ---- executing a job ---------------------------------------------------------------------

    @Override
    public void execute(
            BatchJobConfiguration configuration,
            ExecutionEntity execution,
            CommandContext commandContext,
            String tenantId) {
        String byteArrayId = configuration.getConfigurationByteArrayId();
        ByteArrayEntity stored = commandContext.getDbEntityManager().selectById(ByteArrayEntity.class, byteArrayId);
        if (stored == null) {
            throw new ProcessEngineException("The configuration " + byteArrayId
                    + " of a job of the archive batch does not exist (the batch was deleted while the job ran?)");
        }
        ArchiveBatchConfiguration job = readConfiguration(stored.getBytes());
        markExecutionStarted(commandContext, job.batchId());

        List<String> failedIds = new ArrayList<>();
        List<RuntimeException> failures = new ArrayList<>();
        for (String id : job.processInstanceIds()) {
            try {
                archiver.archive(commandContext, id);
            } catch (HistoryArchiveException | IllegalArgumentException failure) {
                // a failure of this instance (S3, its history, an id): the other instances can still be archived
                LOG.warn("Archiving process instance {} failed: {}", id, failure.toString());
                failedIds.add(id);
                failures.add(failure);
            } catch (RuntimeException engineFailure) {
                // anything else (the database, the engine) may have spoilt the job's transaction: stop here,
                // rather than blaming the following instances for it
                failures.forEach(engineFailure::addSuppressed);
                throw engineFailure;
            }
        }
        if (!failures.isEmpty()) {
            throw failure(job, failedIds, failures);
        }
    }

    private static HistoryArchiveException failure(
            ArchiveBatchConfiguration job, List<String> failedIds, List<RuntimeException> failures) {
        StringBuilder message = new StringBuilder()
                .append("Archiving ")
                .append(failedIds.size())
                .append(" of ")
                .append(job.processInstanceIds().size())
                .append(" process instances failed. ");
        for (int i = 0; i < Math.min(MESSAGE_FAILURES, failedIds.size()); i++) {
            String reason = String.valueOf(failures.get(i).getMessage());
            message.append(failedIds.get(i))
                    .append(": ")
                    .append(
                            reason.length() <= MESSAGE_LENGTH
                                    ? reason
                                    : reason.substring(0, MESSAGE_LENGTH - 3) + "...")
                    .append(". ");
        }
        if (failedIds.size() > MESSAGE_FAILURES) {
            message.append("And ").append(failedIds.size() - MESSAGE_FAILURES).append(" more.");
        }
        HistoryArchiveException exception =
                new HistoryArchiveException(message.toString().trim(), failures.get(0));
        failures.stream().skip(1).forEach(exception::addSuppressed);
        return exception;
    }

    /** Sets the execution start time of the batch on its first job, as the engine's own batches do. */
    private void markExecutionStarted(CommandContext commandContext, String batchId) {
        if (batchId == null) {
            return;
        }
        BatchEntity batch = commandContext.getBatchManager().findBatchById(batchId);
        if (batch != null && batch.getExecutionStartTime() == null) {
            // several jobs may set it concurrently: the loser of the optimistic lock is ignored
            commandContext.getDbEntityManager().registerOptimisticLockingListener(this);
            batch.setExecutionStartTime(ClockUtil.now());
            batch.fireHistoricUpdateEvent();
        }
    }

    @Override
    public BatchJobConfiguration newConfiguration(String canonicalString) {
        return new BatchJobConfiguration(canonicalString);
    }

    @Override
    public void onDelete(BatchJobConfiguration configuration, JobEntity jobEntity) {
        String byteArrayId = configuration.getConfigurationByteArrayId();
        if (byteArrayId != null) {
            Context.getCommandContext().getByteArrayManager().deleteByteArrayById(byteArrayId);
        }
    }

    // ---- configuration -----------------------------------------------------------------------

    @Override
    public byte[] writeConfiguration(ArchiveBatchConfiguration configuration) {
        return configuration.toBytes();
    }

    @Override
    public ArchiveBatchConfiguration readConfiguration(byte[] serializedConfiguration) {
        return ArchiveBatchConfiguration.fromBytes(serializedConfiguration);
    }

    @Override
    public int calculateInvocationsPerBatchJob(String batchType, ArchiveBatchConfiguration configuration) {
        return settings.instancesPerJob();
    }

    // ---- OptimisticLockingListener -----------------------------------------------------------

    @Override
    public Class<? extends DbEntity> getEntityType() {
        return BatchEntity.class;
    }

    @Override
    public OptimisticLockingResult failedOperation(DbOperation operation) {
        if (operation instanceof DbEntityOperation) {
            return OptimisticLockingResult.IGNORE;
        }
        return OptimisticLockingResult.THROW;
    }
}
