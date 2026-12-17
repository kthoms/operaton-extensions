/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.kubernetesjob;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * The configuration of the Kubernetes Job connector: the cluster, the policy every Job must satisfy and the timing of
 * the worker. It is a plain bean (the Spring Boot starter binds {@code
 * operaton.extensions.connector.kubernetes-job.*} onto it); {@link #resolve()} validates it and the plugin refuses to
 * start the engine when a value is invalid. Holds no credentials: the cluster credentials are in the kubeconfig file
 * or the in-cluster service account, never in this bean.
 */
public class KubernetesJobConfig {

    /** The default of {@link #getStringVariableLimit()}: the width of a string variable on Oracle. */
    public static final int DEFAULT_STRING_VARIABLE_LIMIT = 2000;

    /** The largest {@code string-variable-limit}: the width of a string variable on the other databases. */
    public static final int MAX_STRING_VARIABLE_LIMIT = 4000;

    private String kubeconfig;
    private String context;
    private String topic = "kubernetes-job";
    private List<String> allowedNamespaces = new ArrayList<>();
    private String defaultNamespace;
    private List<String> allowedImages = new ArrayList<>();
    private List<String> allowedEnvNames = new ArrayList<>();
    private List<String> allowedSecrets = new ArrayList<>();
    private String defaultCpuLimit = "500m";
    private String maxCpuLimit = "2";
    private String defaultMemoryLimit = "512Mi";
    private String maxMemoryLimit = "2Gi";
    private Duration defaultActiveDeadline = Duration.ofHours(1);
    private Duration maxActiveDeadline = Duration.ofHours(6);
    private int maxBackoffLimit = 3;
    private String jobNamePrefix = "operaton";
    private String engineId;
    private Duration ttlAfterFinished = Duration.ofHours(24);
    private Duration waitGrace = Duration.ofMinutes(2);
    private Duration lockDuration = Duration.ofMinutes(1);
    private Duration pollInterval = Duration.ofSeconds(2);
    private Duration resyncPeriod = Duration.ofSeconds(30);
    private int maxConcurrentJobs = 20;
    private int maxRetries = 3;
    private Duration retryTimeout = Duration.ofSeconds(30);
    private Duration requestTimeout = Duration.ofSeconds(30);
    private Duration connectTimeout = Duration.ofSeconds(10);
    private int stringVariableLimit = DEFAULT_STRING_VARIABLE_LIMIT;
    private int defaultLogTailLines = 100;
    private int maxLogTailLines = 1000;
    private int maxLogTailChars = 65_536;
    private String workerId;

    /** Path of a kubeconfig file; unset: in-cluster service account, else the client's own auto-configuration. */
    public String getKubeconfig() {
        return kubeconfig;
    }

    public void setKubeconfig(String kubeconfig) {
        this.kubeconfig = kubeconfig;
    }

    /** The kubeconfig context to use; unset: the kubeconfig's current context. */
    public String getContext() {
        return context;
    }

    public void setContext(String context) {
        this.context = context;
    }

    /** The external task topic the worker serves; a service task with {@code operaton:topic} equal to it runs a Job. */
    public String getTopic() {
        return topic;
    }

    public void setTopic(String topic) {
        this.topic = topic;
    }

    /** The namespaces a Job may be created in (required, at least one). */
    public List<String> getAllowedNamespaces() {
        return allowedNamespaces;
    }

    public void setAllowedNamespaces(List<String> allowedNamespaces) {
        this.allowedNamespaces = allowedNamespaces == null ? new ArrayList<>() : new ArrayList<>(allowedNamespaces);
    }

    /** The namespace of a call that names none; optional when exactly one namespace is allowed. */
    public String getDefaultNamespace() {
        return defaultNamespace;
    }

    public void setDefaultNamespace(String defaultNamespace) {
        this.defaultNamespace = defaultNamespace;
    }

    /** Regular expressions; an image must match one of them completely (required, at least one). */
    public List<String> getAllowedImages() {
        return allowedImages;
    }

    public void setAllowedImages(List<String> allowedImages) {
        this.allowedImages = allowedImages == null ? new ArrayList<>() : new ArrayList<>(allowedImages);
    }

    /** The names of the environment variables a call may set, literally or from a Secret (default: none). */
    public List<String> getAllowedEnvNames() {
        return allowedEnvNames;
    }

    public void setAllowedEnvNames(List<String> allowedEnvNames) {
        this.allowedEnvNames = allowedEnvNames == null ? new ArrayList<>() : new ArrayList<>(allowedEnvNames);
    }

    /** The names of the Secrets a call may reference with {@code secretEnv} (default: none). */
    public List<String> getAllowedSecrets() {
        return allowedSecrets;
    }

    public void setAllowedSecrets(List<String> allowedSecrets) {
        this.allowedSecrets = allowedSecrets == null ? new ArrayList<>() : new ArrayList<>(allowedSecrets);
    }

    /** The CPU limit of a Job whose call names none, a Kubernetes quantity. */
    public String getDefaultCpuLimit() {
        return defaultCpuLimit;
    }

    public void setDefaultCpuLimit(String defaultCpuLimit) {
        this.defaultCpuLimit = defaultCpuLimit;
    }

    /** The highest CPU limit a call may ask for, a Kubernetes quantity. */
    public String getMaxCpuLimit() {
        return maxCpuLimit;
    }

    public void setMaxCpuLimit(String maxCpuLimit) {
        this.maxCpuLimit = maxCpuLimit;
    }

    /** The memory limit of a Job whose call names none, a Kubernetes quantity. */
    public String getDefaultMemoryLimit() {
        return defaultMemoryLimit;
    }

    public void setDefaultMemoryLimit(String defaultMemoryLimit) {
        this.defaultMemoryLimit = defaultMemoryLimit;
    }

    /** The highest memory limit a call may ask for, a Kubernetes quantity. */
    public String getMaxMemoryLimit() {
        return maxMemoryLimit;
    }

    public void setMaxMemoryLimit(String maxMemoryLimit) {
        this.maxMemoryLimit = maxMemoryLimit;
    }

    /** The {@code activeDeadlineSeconds} of a Job whose call names none (whole seconds, at least one). */
    public Duration getDefaultActiveDeadline() {
        return defaultActiveDeadline;
    }

    public void setDefaultActiveDeadline(Duration defaultActiveDeadline) {
        this.defaultActiveDeadline = defaultActiveDeadline;
    }

    /** The highest {@code activeDeadlineSeconds} a call may ask for. */
    public Duration getMaxActiveDeadline() {
        return maxActiveDeadline;
    }

    public void setMaxActiveDeadline(Duration maxActiveDeadline) {
        this.maxActiveDeadline = maxActiveDeadline;
    }

    /** The highest {@code backoffLimit} (pod retries inside Kubernetes) a call may ask for; 0 to 100. */
    public int getMaxBackoffLimit() {
        return maxBackoffLimit;
    }

    public void setMaxBackoffLimit(int maxBackoffLimit) {
        this.maxBackoffLimit = maxBackoffLimit;
    }

    /** The prefix of the deterministic Job names (a DNS label of at most 20 characters). */
    public String getJobNamePrefix() {
        return jobNamePrefix;
    }

    public void setJobNamePrefix(String jobNamePrefix) {
        this.jobNamePrefix = jobNamePrefix;
    }

    /**
     * The identity of this engine (or engine cluster) in the cluster: every Job carries it as a label, is named from
     * it, and a Job that carries another identity is never adopted. Engines on separate databases that share a
     * namespace need different identities. Default: the installation id of the engine's database, which the engine
     * creates once per database: all nodes of one engine share it and engines on separate databases differ, whatever
     * they are named. A Kubernetes label value: letters, digits, {@code -}, {@code _} and {@code .}, starting and
     * ending with a letter or digit, at most 63 characters.
     */
    public String getEngineId() {
        return engineId;
    }

    public void setEngineId(String engineId) {
        this.engineId = engineId;
    }

    /**
     * {@code ttlSecondsAfterFinished} set on every Job that is not kept ({@code cleanup=never}): the safety net. It
     * must be at least twice the {@code lock-duration}, so that a Job whose lock holder died after it finished is still
     * there when another node takes the task over.
     */
    public Duration getTtlAfterFinished() {
        return ttlAfterFinished;
    }

    public void setTtlAfterFinished(Duration ttlAfterFinished) {
        this.ttlAfterFinished = ttlAfterFinished;
    }

    /** How long after its active deadline a Job may still run before the connector gives up and deletes it. */
    public Duration getWaitGrace() {
        return waitGrace;
    }

    public void setWaitGrace(Duration waitGrace) {
        this.waitGrace = waitGrace;
    }

    /** The lock the worker takes on an external task; it is extended while the Job runs. */
    public Duration getLockDuration() {
        return lockDuration;
    }

    public void setLockDuration(Duration lockDuration) {
        this.lockDuration = lockDuration;
    }

    /** How often the worker fetches new external tasks from the engine. */
    public Duration getPollInterval() {
        return pollInterval;
    }

    public void setPollInterval(Duration pollInterval) {
        this.pollInterval = pollInterval;
    }

    /** The resync period of the Job informers: every known Job is re-evaluated this often, event or not. */
    public Duration getResyncPeriod() {
        return resyncPeriod;
    }

    public void setResyncPeriod(Duration resyncPeriod) {
        this.resyncPeriod = resyncPeriod;
    }

    /** The most Jobs one engine node runs at the same time; further tasks stay unfetched. */
    public int getMaxConcurrentJobs() {
        return maxConcurrentJobs;
    }

    public void setMaxConcurrentJobs(int maxConcurrentJobs) {
        this.maxConcurrentJobs = maxConcurrentJobs;
    }

    /** The retries of an external task whose handling failed for a reason that may pass (a cluster call failed). */
    public int getMaxRetries() {
        return maxRetries;
    }

    public void setMaxRetries(int maxRetries) {
        this.maxRetries = maxRetries;
    }

    /** The wait before the engine hands a failed task out again. */
    public Duration getRetryTimeout() {
        return retryTimeout;
    }

    public void setRetryTimeout(Duration retryTimeout) {
        this.retryTimeout = retryTimeout;
    }

    /** The deadline of one cluster request, a log read included. */
    public Duration getRequestTimeout() {
        return requestTimeout;
    }

    public void setRequestTimeout(Duration requestTimeout) {
        this.requestTimeout = requestTimeout;
    }

    /** The deadline for connecting to the API server. */
    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    public void setConnectTimeout(Duration connectTimeout) {
        this.connectTimeout = connectTimeout;
    }

    /**
     * The longest string variable of the engine's database: 2000 characters on Oracle (the default), up to 4000 on
     * the other databases. The log tail up to this length is stored as a string variable, a longer one as a JSON
     * object value (Spin JSON needed). 1 to 4000.
     */
    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }

    /** The number of log lines read when a call names none; 0 to 100000, at most {@code max-log-tail-lines}. */
    public int getDefaultLogTailLines() {
        return defaultLogTailLines;
    }

    public void setDefaultLogTailLines(int defaultLogTailLines) {
        this.defaultLogTailLines = defaultLogTailLines;
    }

    /**
     * The most log lines a call may ask for, 0 to 100000. 0 (with a default of 0) reads no log at all: no log tail
     * variable and no log in the details of an incident.
     */
    public int getMaxLogTailLines() {
        return maxLogTailLines;
    }

    public void setMaxLogTailLines(int maxLogTailLines) {
        this.maxLogTailLines = maxLogTailLines;
    }

    /** The most log characters a call may ask for ({@code logTailChars}); the default of a call is the string limit. */
    public int getMaxLogTailChars() {
        return maxLogTailChars;
    }

    public void setMaxLogTailChars(int maxLogTailChars) {
        this.maxLogTailChars = maxLogTailChars;
    }

    /** Identifies this node's locks on external tasks; default: a random id per start. */
    public String getWorkerId() {
        return workerId;
    }

    public void setWorkerId(String workerId) {
        this.workerId = workerId;
    }

    /**
     * Validates the configuration and resolves it into the immutable settings.
     *
     * @throws KubernetesJobConnectorException naming the property, when a value is invalid
     */
    public KubernetesJobSettings resolve() {
        return KubernetesJobSettings.resolve(this);
    }
}
