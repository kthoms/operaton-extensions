/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.kubernetesjob.internal;

import io.fabric8.kubernetes.api.model.batch.v1.Job;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientException;
import io.fabric8.kubernetes.client.informers.ResourceEventHandler;
import io.fabric8.kubernetes.client.informers.SharedIndexInformer;
import io.github.kthoms.operaton.connector.kubernetesjob.KubernetesJobConnectorException;
import io.github.kthoms.operaton.connector.kubernetesjob.KubernetesJobNames;
import io.github.kthoms.operaton.connector.kubernetesjob.KubernetesJobRefusedException;
import io.github.kthoms.operaton.connector.kubernetesjob.KubernetesJobSettings;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.operaton.bpm.engine.ExternalTaskService;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.externaltask.ExternalTask;
import org.operaton.bpm.engine.externaltask.LockedExternalTask;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.runtime.VariableInstance;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Runs the external tasks of one topic as Kubernetes Jobs.
 *
 * <p>The engine thread and the job executor are never held for the duration of a Job: the step is an external task
 * (the worker fetches and locks it from the engine), the worker creates the Job and then waits <em>event driven</em>:
 * one informer per allowed namespace watches the Jobs of the connector and re-lists them every {@code resync-period},
 * so a Job that finishes (or a missed event) re-evaluates the step. While a Job runs the worker extends the task's
 * lock. When the Job has finished the worker reads the log tail, completes the task (or throws the BPMN error, or
 * fails it) and deletes the Job.
 *
 * <p>All state that matters is in the engine and in the cluster: a node that dies loses only its in-memory index of
 * running Jobs. The lock of its tasks expires, another node fetches them again, finds the Job of the same name (the
 * name derives from the activity instance) and waits for it: no second Job is started.
 *
 * <p>Thread-safe; owns its threads and informers, released by {@link #close()} (idempotent). Not API.
 */
public final class KubernetesJobWorker implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(KubernetesJobWorker.class);
    private static final int MAX_LOGGED_MESSAGE = 500;

    /** A Job this node waits for. */
    private static final class Tracked {
        final String taskId;
        final String namespace;
        final String name;
        final JobRequest request;
        final AtomicBoolean busy = new AtomicBoolean();
        /** Failures to evaluate this Job; the state of one Job is never reset or hidden by another's. */
        final Outage outage =
                new Outage(Clock.systemUTC(), Duration.ofSeconds(1), Duration.ofSeconds(1), OUTAGE_REPORT_INTERVAL);

        volatile boolean done;

        Tracked(String taskId, String namespace, String name, JobRequest request) {
            this.taskId = taskId;
            this.namespace = namespace;
            this.name = name;
            this.request = request;
        }

        String key() {
            return namespace + "/" + name;
        }
    }

    private static final Duration MAX_OUTAGE_BACKOFF = Duration.ofMinutes(1);
    private static final Duration OUTAGE_REPORT_INTERVAL = Duration.ofMinutes(1);

    private final ExternalTaskService tasks;
    private final RuntimeService runtime;
    private final String engineId;
    private final Outage fetchOutage;
    private final Outage housekeepingOutage;
    private final ProcessEngineConfigurationImpl configuration;
    private final KubernetesJobSettings settings;
    private final KubernetesClient client;
    private final JobCluster cluster;
    private final String workerId;
    private final ScheduledExecutorService scheduler;
    private final ExecutorService pool;
    private final List<SharedIndexInformer<Job>> informers = new ArrayList<>();
    private final ConcurrentMap<String, Tracked> tracked = new ConcurrentHashMap<>();
    private final AtomicInteger starting = new AtomicInteger();
    private final AtomicBoolean started = new AtomicBoolean();
    private final AtomicBoolean closed = new AtomicBoolean();

    /**
     * @param engine the engine whose external tasks are served
     * @param client the Kubernetes client; owned by the caller
     * @param settings the validated settings
     */
    public KubernetesJobWorker(ProcessEngine engine, KubernetesClient client, KubernetesJobSettings settings) {
        this.tasks = engine.getExternalTaskService();
        this.runtime = engine.getRuntimeService();
        this.engineId = settings.engineId() != null ? settings.engineId() : installationId(engine);
        if (!KubernetesJobNames.isLabelValue(engineId)) {
            throw new KubernetesJobConnectorException("The engine identity '" + engineId
                    + "' is not a valid Kubernetes label value; set " + KubernetesJobSettings.PREFIX
                    + "engine-id (letters, digits, '-', '_' and '.', starting and ending with a letter or digit, at"
                    + " most 63 characters)");
        }
        if (!(engine.getProcessEngineConfiguration() instanceof ProcessEngineConfigurationImpl impl)) {
            throw new KubernetesJobConnectorException("The engine's configuration is a "
                    + engine.getProcessEngineConfiguration().getClass().getName()
                    + ", not a ProcessEngineConfigurationImpl: its variable serializers cannot be checked");
        }
        this.configuration = impl;
        this.settings = settings;
        this.client = client;
        this.workerId =
                settings.workerId() != null ? settings.workerId() : "operaton-kubernetes-job-" + UUID.randomUUID();
        this.scheduler = Executors.newScheduledThreadPool(2, daemon("operaton-kubernetes-job-scheduler"));
        this.pool = Executors.newFixedThreadPool(
                Math.min(settings.maxConcurrentJobs(), 8), daemon("operaton-kubernetes-job-worker"));
        this.cluster = new JobCluster(client, scheduler, settings.requestTimeout());
        Duration poll = settings.pollInterval();
        this.fetchOutage = new Outage(Clock.systemUTC(), poll, MAX_OUTAGE_BACKOFF, OUTAGE_REPORT_INTERVAL);
        // the lock must be extended every round, however long the engine was down: report only, never wait longer
        this.housekeepingOutage = Outage.reportingOnly(Clock.systemUTC(), OUTAGE_REPORT_INTERVAL);
    }

    /**
     * The identity of the engine's database: the installation id the engine itself stores in its database
     * (created under a database lock when the first engine of that database starts), so every node of one engine
     * shares it and engines on separate databases differ, however they are named.
     */
    private static String installationId(ProcessEngine engine) {
        String id = engine.getProcessEngineConfiguration().getInstallationId();
        if (id == null || id.isBlank()) {
            throw new KubernetesJobConnectorException("The engine has no installation id to identify it in the cluster;"
                    + " set " + KubernetesJobSettings.PREFIX + "engine-id");
        }
        // the configuration holds the id before the engine's start-up transaction commits: when two nodes boot a fresh
        // database at once, one of them can hold an id that was rolled back, and would label Jobs with a stranger's id
        String stored = engine.getManagementService().getProperties().get("operaton.installation.id");
        if (!id.equals(stored)) {
            throw new KubernetesJobConnectorException("The engine's installation id '" + id
                    + "' is not the one stored in its database (" + (stored == null ? "none" : "'" + stored + "'")
                    + "), which happens when several nodes start a new database at the same time: restart this node,"
                    + " or set " + KubernetesJobSettings.PREFIX + "engine-id explicitly");
        }
        return id;
    }

    /** The identity this worker labels its Jobs with and adopts Jobs of. */
    public String engineId() {
        return engineId;
    }

    /** The id this worker locks external tasks with. */
    public String workerId() {
        return workerId;
    }

    /** The number of Jobs this node waits for. */
    public int trackedJobs() {
        return tracked.size();
    }

    /** The cluster operations of this worker, for tests and diagnostics. */
    public JobCluster cluster() {
        return cluster;
    }

    /** Starts the informers and the fetch and housekeeping loops. */
    public void start() {
        if (!started.compareAndSet(false, true)) {
            throw new IllegalStateException("The Kubernetes Job worker was started already");
        }
        long resync = settings.resyncPeriod().toMillis();
        for (String namespace : settings.allowedNamespaces()) {
            try {
                // returns when the informer has listed the Jobs of the namespace, and fails when it cannot
                informers.add(client.batch()
                        .v1()
                        .jobs()
                        .inNamespace(namespace)
                        .withLabel(JobOrigin.MANAGED_BY_LABEL, JobOrigin.MANAGED_BY_VALUE)
                        .withLabel(JobOrigin.ENGINE_LABEL, engineId)
                        .inform(new JobEvents(), resync));
            } catch (KubernetesClientException e) {
                close();
                throw new KubernetesJobConnectorException(
                        "Cannot watch the Jobs of namespace '" + namespace
                                + "': is the cluster reachable, and may the credentials list and watch Jobs there? "
                                + e.getMessage(),
                        e);
            }
        }
        long lockMillis = settings.lockDuration().toMillis();
        scheduler.scheduleWithFixedDelay(this::fetch, 0, settings.pollInterval().toMillis(), TimeUnit.MILLISECONDS);
        scheduler.scheduleWithFixedDelay(this::housekeeping, lockMillis / 3, lockMillis / 3, TimeUnit.MILLISECONDS);
        LOG.info(
                "Kubernetes Job worker {} serves topic '{}' for namespaces {}",
                workerId,
                settings.topic(),
                settings.allowedNamespaces());
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        scheduler.shutdownNow();
        pool.shutdownNow();
        for (SharedIndexInformer<Job> informer : informers) {
            informer.close();
        }
        try {
            if (!pool.awaitTermination(5, TimeUnit.SECONDS)) {
                LOG.warn("Kubernetes Job worker {}: tasks still running after 5 s; they are abandoned", workerId);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ---- fetching and starting -------------------------------------------------------------------------------

    private void fetch() {
        if (closed.get() || !fetchOutage.mayAttempt()) {
            return;
        }
        try {
            int free = settings.maxConcurrentJobs() - tracked.size() - starting.get();
            if (free <= 0) {
                return;
            }
            List<LockedExternalTask> locked = tasks.fetchAndLock(free, workerId)
                    .topic(settings.topic(), settings.lockDuration().toMillis())
                    // only the parameters of a call: the other local variables of the task (the engine's own
                    // multi-instance variables, anything else) are neither read nor deserialized
                    .variables(List.copyOf(JobRequest.KNOWN))
                    .localVariables()
                    // the lists and maps of a call are Java values of the engine's process variables; so are only
                    // the values of these parameters deserialized, and every one is type-checked in JobRequest
                    .enableCustomObjectDeserialization()
                    .execute();
            int ended = fetchOutage.succeeded();
            if (ended > 0) {
                LOG.info(
                        "Kubernetes Job worker {}: fetching tasks of topic '{}' works again after {} failed attempts",
                        workerId,
                        settings.topic(),
                        ended);
            }
            for (LockedExternalTask task : locked) {
                starting.incrementAndGet();
                try {
                    pool.execute(() -> {
                        try {
                            start(task);
                        } finally {
                            starting.decrementAndGet();
                        }
                    });
                } catch (RejectedExecutionException e) {
                    starting.decrementAndGet();
                    if (!closed.get()) {
                        throw e;
                    }
                }
            }
        } catch (RuntimeException e) {
            if (!closed.get()) {
                reportFetchFailure(e);
            }
        }
    }

    private void reportFetchFailure(RuntimeException e) {
        switch (fetchOutage.failed()) {
            case FIRST ->
                LOG.error(
                        "Kubernetes Job worker {}: fetching tasks of topic '{}' failed; trying again with a growing"
                                + " wait of at most {}, and reporting at most once per {} until it works again",
                        workerId,
                        settings.topic(),
                        MAX_OUTAGE_BACKOFF,
                        OUTAGE_REPORT_INTERVAL,
                        e);
            case AGAIN ->
                LOG.warn(
                        "Kubernetes Job worker {}: fetching tasks of topic '{}' still fails ({} attempts in a row): {}",
                        workerId,
                        settings.topic(),
                        fetchOutage.failures(),
                        e.getMessage());
            case QUIET -> {
                // reported a moment ago
            }
        }
    }

    private void start(LockedExternalTask task) {
        try {
            // the names of every local variable of the task, read without deserializing a value: a misspelled
            // parameter is refused, the engine's own multi-instance variables are not
            JobRequest.requireKnownNames(localVariableNames(task));
            JobRequest request = JobRequest.parse(task.getVariables(), settings);
            if (request.logTailLines() > 0 && request.logTailChars() > settings.stringVariableLimit()) {
                LongText.requireStorable(
                        configuration,
                        "a log tail of up to " + request.logTailChars() + " characters (more than "
                                + settings.stringVariableLimit() + ", the string-variable-limit) may be requested");
            }
            JobOrigin origin =
                    new JobOrigin(engineId, task.getProcessInstanceId(), task.getActivityInstanceId(), task.getId());
            String name = KubernetesJobNames.jobName(settings.jobNamePrefix(), engineId, task.getActivityInstanceId());
            JobCluster.Created created = cluster.createOrAdopt(JobFactory.build(name, request, origin, settings));
            if (created.adopted()) {
                warnWhenDifferent(task, name, request, created.job());
            }
            Tracked job = new Tracked(task.getId(), request.namespace(), name, request);
            tracked.put(job.key(), job);
            LOG.info(
                    "Task {} (process instance {}): {} Job {}",
                    task.getId(),
                    task.getProcessInstanceId(),
                    created.adopted() ? "adopted the existing" : "created",
                    job.key());
            evaluate(job);
        } catch (KubernetesJobRefusedException e) {
            LOG.warn("Task {} refused: {}", task.getId(), e.getMessage());
            failTask(task, e.getMessage(), "", 0);
        } catch (RuntimeException e) {
            int retries = task.getRetries() == null ? settings.maxRetries() : Math.max(task.getRetries() - 1, 0);
            LOG.warn("Task {} could not be started, {} retries left: {}", task.getId(), retries, e.getMessage(), e);
            failTask(task, e.getMessage(), stackSummary(e), retries);
        }
    }

    /** The names of the local variables of the task's execution; their values are neither fetched nor deserialized. */
    private List<String> localVariableNames(LockedExternalTask task) {
        return runtime
                .createVariableInstanceQuery()
                .executionIdIn(task.getExecutionId())
                .disableCustomObjectDeserialization()
                .disableBinaryFetching()
                .list()
                .stream()
                .map(VariableInstance::getName)
                .toList();
    }

    /** A retried step that finds its Job does not start a new one: say so when the Job is not what the call asks. */
    private void warnWhenDifferent(LockedExternalTask task, String name, JobRequest request, Job existing) {
        String image = existing.getSpec().getTemplate().getSpec().getContainers().stream()
                .findFirst()
                .map(container -> container.getImage())
                .orElse(null);
        Long deadline = existing.getSpec().getActiveDeadlineSeconds();
        if (!request.image().equals(image) || deadline == null || deadline != request.activeDeadlineSeconds()) {
            LOG.warn(
                    "Task {}: the adopted Job {}/{} runs image '{}' with an active deadline of {} s, but the call now"
                            + " asks for '{}' and {} s; the Job keeps what it was created with",
                    task.getId(),
                    request.namespace(),
                    name,
                    image,
                    deadline,
                    request.image(),
                    request.activeDeadlineSeconds());
        }
    }

    private void failTask(LockedExternalTask task, String message, String details, int retries) {
        try {
            tasks.handleFailure(
                    task.getId(),
                    workerId,
                    message,
                    details,
                    retries,
                    settings.retryTimeout().toMillis());
        } catch (RuntimeException e) {
            // the lock expires and the engine hands the task out again: nothing is lost, but an operator must know
            LOG.error("Task {} could not be reported as failed ({}); its lock will expire", task.getId(), message, e);
        }
    }

    // ---- waiting: events, resync, housekeeping ----------------------------------------------------------------

    private final class JobEvents implements ResourceEventHandler<Job> {
        @Override
        public void onAdd(Job job) {
            changed(job);
        }

        @Override
        public void onUpdate(Job oldJob, Job newJob) {
            changed(newJob);
        }

        @Override
        public void onDelete(Job job, boolean deletedFinalStateUnknown) {
            changed(job);
        }
    }

    private void changed(Job job) {
        Tracked t = tracked.get(
                job.getMetadata().getNamespace() + "/" + job.getMetadata().getName());
        if (t != null) {
            evaluate(t);
        }
    }

    private void housekeeping() {
        if (closed.get()) {
            return;
        }
        try {
            for (Tracked t : tracked.values()) {
                if (t.done) {
                    continue;
                }
                try {
                    tasks.extendLock(t.taskId, workerId, settings.lockDuration().toMillis());
                } catch (RuntimeException e) {
                    lockLost(t, e);
                    continue;
                }
                evaluate(t);
            }
            int ended = housekeepingOutage.succeeded();
            if (ended > 0) {
                LOG.info("Kubernetes Job worker {}: housekeeping works again after {} failed rounds", workerId, ended);
            }
        } catch (RuntimeException e) {
            if (!closed.get()) {
                switch (housekeepingOutage.failed()) {
                    case FIRST ->
                        LOG.error(
                                "Kubernetes Job worker {}: housekeeping failed; trying again every {}, reporting at"
                                        + " most once per {} until it works again",
                                workerId,
                                settings.lockDuration().dividedBy(3),
                                OUTAGE_REPORT_INTERVAL,
                                e);
                    case AGAIN ->
                        LOG.warn(
                                "Kubernetes Job worker {}: housekeeping still fails ({} rounds in a row): {}",
                                workerId,
                                housekeepingOutage.failures(),
                                e.getMessage());
                    case QUIET -> {
                        // reported a moment ago
                    }
                }
            }
        }
    }

    /** The lock could not be extended: the task was removed (the Job is an orphan), taken over, or the engine hiccuped. */
    private void lockLost(Tracked t, RuntimeException cause) {
        if (t.done || t.busy.get()) {
            // the step is being finished right now: the task is gone because it was completed
            return;
        }
        ExternalTask task =
                tasks.createExternalTaskQuery().externalTaskId(t.taskId).singleResult();
        if (task == null) {
            LOG.warn(
                    "Task {} no longer exists (its process instance ended or was cancelled): deleting Job {}",
                    t.taskId,
                    t.key());
            forget(t);
            deleteQuietly(t);
        } else if (task.getWorkerId() != null && !workerId.equals(task.getWorkerId())) {
            LOG.warn(
                    "Task {} is locked by worker {} now: no longer waiting for Job {} here",
                    t.taskId,
                    task.getWorkerId(),
                    t.key());
            forget(t);
        } else {
            LOG.warn(
                    "The lock of task {} could not be extended; trying again: {}", t.taskId, cause.getMessage(), cause);
        }
    }

    private void forget(Tracked t) {
        t.done = true;
        tracked.remove(t.key(), t);
    }

    private void evaluate(Tracked t) {
        if (t.done || !t.busy.compareAndSet(false, true)) {
            return;
        }
        try {
            pool.execute(() -> {
                try {
                    finish(t);
                    int ended = t.outage.succeeded();
                    if (ended > 0) {
                        LOG.info(
                                "Job {} (task {}) can be evaluated again after {} failed attempts",
                                t.key(),
                                t.taskId,
                                ended);
                    }
                } catch (RuntimeException e) {
                    switch (t.outage.failed()) {
                        case FIRST ->
                            LOG.warn(
                                    "Job {} (task {}) could not be finished yet; trying again at the next event or"
                                            + " resync, reporting at most once per {} until it works again: {}",
                                    t.key(),
                                    t.taskId,
                                    OUTAGE_REPORT_INTERVAL,
                                    e.getMessage(),
                                    e);
                        case AGAIN ->
                            LOG.warn(
                                    "Job {} (task {}) still could not be finished ({} attempts in a row): {}",
                                    t.key(),
                                    t.taskId,
                                    t.outage.failures(),
                                    e.getMessage());
                        case QUIET -> {
                            // reported a moment ago
                        }
                    }
                } finally {
                    t.busy.set(false);
                }
            });
        } catch (RejectedExecutionException e) {
            t.busy.set(false);
            if (!closed.get()) {
                throw e;
            }
        }
    }

    // ---- finishing ---------------------------------------------------------------------------------------------

    private void finish(Tracked t) {
        if (t.done) {
            return;
        }
        Optional<Job> found = cluster.get(t.namespace, t.name);
        JobState state;
        boolean exists = found.isPresent();
        if (!exists) {
            state = new JobState(
                    JobState.Phase.FAILED,
                    "JobNotFound",
                    "Job " + t.key() + " does not exist any more: it was deleted outside of Operaton");
        } else {
            state = JobState.of(found.get());
            if (!state.finished()) {
                // the deadline the Job really has (an adopted Job keeps what it was created with)
                Long jobDeadline = found.get().getSpec().getActiveDeadlineSeconds();
                long activeDeadline = jobDeadline != null ? jobDeadline : t.request.activeDeadlineSeconds();
                Instant deadline = deadline(found.get(), activeDeadline, settings.waitGrace());
                if (Instant.now().isBefore(deadline)) {
                    return;
                }
                state = new JobState(
                        JobState.Phase.FAILED,
                        "Timeout",
                        "Job " + t.key() + " was still running at " + deadline + ", " + settings.waitGrace()
                                + " after its active deadline of " + activeDeadline + " seconds");
                LOG.warn("{}", state.message());
            }
        }

        String tail = exists ? logTail(t) : null;
        Map<String, Object> variables = variables(t, state, tail);
        report(t, state, tail, variables);
        forget(t);
        boolean succeeded = state.phase() == JobState.Phase.SUCCEEDED;
        boolean delete = exists
                && ("Timeout".equals(state.reason())
                        || t.request.cleanup() == JobRequest.Cleanup.ALWAYS
                        || (t.request.cleanup() == JobRequest.Cleanup.ON_SUCCESS && succeeded));
        if (delete) {
            deleteQuietly(t);
        }
    }

    /**
     * The moment after which a Job that still runs is given up: its creation, plus its active deadline (which
     * Kubernetes enforces), plus the grace.
     */
    static Instant deadline(Job job, long activeDeadlineSeconds, Duration grace) {
        String created = job.getMetadata().getCreationTimestamp();
        if (created == null) {
            throw new KubernetesJobConnectorException("Job " + job.getMetadata().getNamespace() + "/"
                    + job.getMetadata().getName() + " has no creation timestamp");
        }
        try {
            return Instant.parse(created).plusSeconds(activeDeadlineSeconds).plus(grace);
        } catch (DateTimeParseException e) {
            throw new KubernetesJobConnectorException(
                    "Job " + job.getMetadata().getNamespace() + "/"
                            + job.getMetadata().getName() + " has an unreadable creation timestamp ('" + created
                            + "')",
                    e);
        }
    }

    /** The log tail; after the Job ran a log that cannot be read leaves the variable unset (documented, ERR-9). */
    private String logTail(Tracked t) {
        if (t.request.logTailLines() == 0) {
            return null;
        }
        try {
            return cluster.logTail(t.namespace, t.name, t.request.logTailLines(), t.request.logTailChars())
                    .orElse(null);
        } catch (KubernetesJobConnectorException e) {
            LOG.warn(
                    "Job {} (task {}) finished, but its log tail could not be read; the variable stays unset: {}",
                    t.key(),
                    t.taskId,
                    e.getMessage(),
                    e);
            return null;
        }
    }

    private Map<String, Object> variables(Tracked t, JobState state, String tail) {
        String prefix = t.request.resultPrefix();
        Map<String, Object> variables = new HashMap<>();
        variables.put(prefix + "Name", t.name);
        variables.put(prefix + "Namespace", t.namespace);
        variables.put(prefix + "Status", state.phase().name());
        variables.put(prefix + "Reason", state.reason());
        storable(variables, prefix + "Message", state.message(), t);
        if (tail != null) {
            storable(variables, prefix + "LogTail", tail, t);
        }
        return variables;
    }

    private void storable(Map<String, Object> variables, String name, String text, Tracked t) {
        try {
            variables.put(name, LongText.textValue(text, settings.stringVariableLimit(), configuration));
        } catch (KubernetesJobConnectorException e) {
            LOG.warn(
                    "Job {} (task {}) finished, but the variable {} cannot be stored; it stays unset: {}",
                    t.key(),
                    t.taskId,
                    name,
                    e.getMessage(),
                    e);
        }
    }

    private void report(Tracked t, JobState state, String tail, Map<String, Object> variables) {
        switch (state.phase()) {
            case SUCCEEDED -> tasks.complete(t.taskId, workerId, variables);
            case FAILED -> {
                String message = "Job " + t.key() + " failed: " + state.reason()
                        + (state.message().isEmpty() ? "" : ": " + abbreviate(state.message()));
                if (t.request.onFailure() == JobRequest.OnFailure.BPMN_ERROR) {
                    tasks.handleBpmnError(t.taskId, workerId, t.request.errorCode(), message, variables);
                } else {
                    tasks.handleFailure(t.taskId, workerId, message, tail == null ? state.message() : tail, 0, 0);
                }
            }
            case RUNNING -> throw new IllegalStateException("a running Job is not reported: " + t.key());
        }
    }

    private void deleteQuietly(Tracked t) {
        try {
            cluster.delete(t.namespace, t.name);
        } catch (KubernetesJobConnectorException e) {
            // the outcome is reported already; ttl-after-finished removes what stays
            LOG.warn(
                    "Job {} could not be deleted; it stays until its ttl ({} s) removes it: {}",
                    t.key(),
                    settings.ttlAfterFinished(),
                    e.getMessage(),
                    e);
        }
    }

    private static String abbreviate(String text) {
        return text.length() <= MAX_LOGGED_MESSAGE ? text : text.substring(0, MAX_LOGGED_MESSAGE) + "...";
    }

    private static String stackSummary(Throwable e) {
        StringBuilder text = new StringBuilder();
        for (Throwable t = e; t != null && text.length() < 2000; t = t.getCause()) {
            if (text.length() > 0) {
                text.append("\ncaused by: ");
            }
            text.append(t.getClass().getName()).append(": ").append(t.getMessage());
            if (t.getCause() == t) {
                break;
            }
        }
        return text.toString();
    }

    private static ThreadFactory daemon(String name) {
        AtomicInteger counter = new AtomicInteger();
        return runnable -> {
            Thread thread = new Thread(runnable, name + "-" + counter.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
    }
}
