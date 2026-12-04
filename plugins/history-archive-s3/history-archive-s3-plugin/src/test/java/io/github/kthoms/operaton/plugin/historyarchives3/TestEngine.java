/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyarchives3;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.operaton.bpm.engine.ManagementService;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.batch.Batch;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.repository.DeploymentBuilder;
import org.operaton.bpm.engine.runtime.Job;
import org.operaton.bpm.engine.task.Task;
import org.operaton.bpm.engine.variable.VariableMap;
import org.operaton.bpm.engine.variable.Variables;

/**
 * An embedded engine (own in-memory H2 database, job executor off) with the plugin under test and a
 * fixture process that touches every part of the archive document. Closing it closes the engine.
 */
final class TestEngine implements AutoCloseable {

    /** Fails once when armed: lets the fixture process produce a job failure and an incident. */
    public static final class Flaky {
        final AtomicBoolean failNext = new AtomicBoolean();

        public void run() {
            if (failNext.getAndSet(false)) {
                throw new IllegalStateException("charge failed");
            }
        }
    }

    final ProcessEngine engine;
    final HistoryArchiveS3Plugin plugin;
    final Flaky flaky;

    private TestEngine(ProcessEngine engine, HistoryArchiveS3Plugin plugin, Flaky flaky) {
        this.engine = engine;
        this.plugin = plugin;
        this.flaky = flaky;
    }

    static TestEngine start(HistoryArchiveS3Plugin plugin) {
        return start(plugin, configuration -> {});
    }

    static TestEngine start(HistoryArchiveS3Plugin plugin, Consumer<StandaloneInMemProcessEngineConfiguration> custom) {
        Flaky flaky = new Flaky();
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName("archive-" + UUID.randomUUID());
        configuration.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setHistory("full");
        configuration.setJobExecutorActivate(false);
        configuration.setBeans(Map.of("flaky", flaky));
        configuration.getProcessEnginePlugins().add(plugin);
        custom.accept(configuration);
        TestEngine result = new TestEngine(configuration.buildProcessEngine(), plugin, flaky);
        result.deploy(null);
        return result;
    }

    /** A plugin that needs no S3: the bucket is not checked at start and the endpoint is never called. */
    static HistoryArchiveS3Plugin offlinePlugin() {
        HistoryArchiveS3Plugin plugin = new HistoryArchiveS3Plugin();
        plugin.setBucket("unused");
        plugin.setEndpoint("http://localhost:1");
        plugin.setAccessKey("test");
        plugin.setSecretKey("test");
        plugin.setVerifyBucketOnStart(false);
        return plugin;
    }

    void deploy(String tenantId) {
        DeploymentBuilder builder = engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/archive-fixture.bpmn")
                .addClasspathResource("bpmn/fixture-rule.dmn");
        if (tenantId != null) {
            builder.tenantId(tenantId);
        }
        builder.deploy();
    }

    /** Variables of every kind the archive has to represent. */
    static VariableMap sampleVariables() {
        return Variables.createVariables()
                .putValue("orderId", "A-17")
                .putValue("amount", 250L)
                .putValue("quantity", 3)
                .putValue("ratio", 0.25d)
                .putValue("express", true)
                .putValue("placedAt", new Date(1_700_000_000_123L))
                .putValueTyped("blob", Variables.byteArrayValue(new byte[] {1, 2, 3}))
                .putValueTyped(
                        "attachment",
                        Variables.fileValue("note.txt")
                                .file("hello".getBytes(java.nio.charset.StandardCharsets.UTF_8))
                                .mimeType("text/plain")
                                .encoding("UTF-8")
                                .create())
                .putValueTyped(
                        "payload",
                        Variables.objectValue(new ArrayList<>(List.of("a", "b")))
                                .create())
                .putValueTyped("nothing", Variables.untypedNullValue());
    }

    /**
     * Runs the fixture process to its end: the async job fails once (an incident is raised and
     * resolved), a decision is evaluated, the task gets an assignee (user operation log) and a comment.
     *
     * @return the process instance id
     */
    String finishedInstance(VariableMap variables) {
        return finishedInstance(null, variables);
    }

    /** Like {@link #finishedInstance(VariableMap)} for the process definition of a tenant. */
    String finishedInstance(String tenantId, VariableMap variables) {
        var starter = engine.getRuntimeService()
                .createProcessInstanceByKey("archive-fixture")
                .businessKey("bk-" + UUID.randomUUID())
                .setVariables(variables);
        if (tenantId != null) {
            starter.processDefinitionTenantId(tenantId);
        } else {
            starter.processDefinitionWithoutTenantId();
        }
        String id = starter.execute().getId();
        ManagementService management = engine.getManagementService();
        Job charge = management.createJobQuery().processInstanceId(id).singleResult();
        flaky.failNext.set(true);
        try {
            management.executeJob(charge.getId());
            throw new AssertionError("the charge job should have failed");
        } catch (IllegalStateException | org.operaton.bpm.engine.ProcessEngineException expected) {
            // the fixture's armed failure
        }
        management.setJobRetries(charge.getId(), 0); // raises an incident
        management.setJobRetries(charge.getId(), 1); // resolves it
        management.executeJob(charge.getId());

        // the user operation log needs an authenticated user; tenant checks need its tenants
        engine.getIdentityService().setAuthentication("admin", List.of(), tenantId == null ? null : List.of(tenantId));
        try {
            Task task = engine.getTaskService()
                    .createTaskQuery()
                    .processInstanceId(id)
                    .singleResult();
            engine.getTaskService().setAssignee(task.getId(), "bob");
            engine.getTaskService().createComment(task.getId(), id, "looks fine");
            engine.getTaskService().complete(task.getId());
        } finally {
            engine.getIdentityService().clearAuthentication();
        }
        return id;
    }

    /** Runs seed, execution and monitor jobs of a batch by hand until the batch is gone. */
    void runBatchToEnd(Batch batch) {
        ManagementService management = engine.getManagementService();
        for (List<Job> seed = jobs(batch.getSeedJobDefinitionId());
                !seed.isEmpty();
                seed = jobs(batch.getSeedJobDefinitionId())) {
            management.executeJob(seed.get(0).getId());
        }
        for (Job job : jobs(batch.getBatchJobDefinitionId())) {
            management.executeJob(job.getId());
        }
        for (Job job : jobs(batch.getMonitorJobDefinitionId())) {
            management.executeJob(job.getId());
        }
    }

    /** The process instance ids a batch (created by the plugin) was created for. */
    List<String> idsOf(Batch batch) {
        var configuration = (org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl)
                engine.getProcessEngineConfiguration();
        byte[] bytes = configuration
                .getCommandExecutorTxRequired()
                .execute(commandContext -> commandContext
                        .getBatchManager()
                        .findBatchById(batch.getId())
                        .getConfigurationBytes());
        return io.github.kthoms.operaton.plugin.historyarchives3.internal.ArchiveBatchConfiguration.fromBytes(bytes)
                .processInstanceIds();
    }

    List<Job> jobs(String jobDefinitionId) {
        return engine.getManagementService()
                .createJobQuery()
                .jobDefinitionId(jobDefinitionId)
                .list();
    }

    /** All timer jobs of the sweep, whatever their state. */
    List<Job> sweepTimers() {
        return engine.getManagementService().createJobQuery().timers().list().stream()
                .filter(job -> "history-archive-s3-sweep"
                        .equals(((org.operaton.bpm.engine.impl.persistence.entity.JobEntity) job).getJobHandlerType()))
                .toList();
    }

    @Override
    public void close() {
        engine.close();
    }
}
