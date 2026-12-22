/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.kubernetesjob;

import io.fabric8.kubernetes.api.model.Quantity;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * The validated, immutable form of a {@link KubernetesJobConfig}. Every limit the policy enforces is resolved here
 * once, at startup, so a call is checked against values that are known to be valid.
 *
 * @param kubeconfig path of the kubeconfig file, or {@code null} for the in-cluster configuration
 * @param context the kubeconfig context, or {@code null} for the current one
 * @param topic the external task topic
 * @param allowedNamespaces the namespaces a Job may be created in
 * @param defaultNamespace the namespace of a call that names none
 * @param allowedImages the image allow-list; an image must match one pattern completely
 * @param allowedEnvNames the environment variable names a call may set
 * @param allowedSecrets the Secrets a call may reference
 * @param defaultCpuLimit default CPU limit
 * @param maxCpuLimit highest CPU limit
 * @param defaultMemoryLimit default memory limit
 * @param maxMemoryLimit highest memory limit
 * @param defaultActiveDeadlineSeconds default {@code activeDeadlineSeconds}
 * @param maxActiveDeadlineSeconds highest {@code activeDeadlineSeconds}
 * @param maxBackoffLimit highest {@code backoffLimit}
 * @param jobNamePrefix prefix of the Job names
 * @param engineId the identity of the engine in the cluster, or {@code null} for the installation id of the engine's database
 * @param ttlAfterFinished {@code ttlSecondsAfterFinished} of Jobs that are not kept
 * @param waitGrace time after the active deadline before the connector gives up on a Job
 * @param lockDuration lock on an external task
 * @param pollInterval fetch interval
 * @param resyncPeriod informer resync period
 * @param maxConcurrentJobs the most Jobs at the same time
 * @param maxRetries retries of a task whose handling failed transiently
 * @param retryTimeout wait before such a retry
 * @param requestTimeout deadline of one cluster request
 * @param connectTimeout deadline for connecting
 * @param stringVariableLimit the longest text stored as a string variable
 * @param defaultLogTailLines default number of log lines read
 * @param maxLogTailLines highest number of log lines
 * @param maxLogTailChars highest number of log characters
 * @param workerId the worker id of the locks
 */
public record KubernetesJobSettings(
        String kubeconfig,
        String context,
        String topic,
        List<String> allowedNamespaces,
        String defaultNamespace,
        List<Pattern> allowedImages,
        Set<String> allowedEnvNames,
        Set<String> allowedSecrets,
        Quantity defaultCpuLimit,
        Quantity maxCpuLimit,
        Quantity defaultMemoryLimit,
        Quantity maxMemoryLimit,
        long defaultActiveDeadlineSeconds,
        long maxActiveDeadlineSeconds,
        int maxBackoffLimit,
        String jobNamePrefix,
        String engineId,
        long ttlAfterFinished,
        Duration waitGrace,
        Duration lockDuration,
        Duration pollInterval,
        Duration resyncPeriod,
        int maxConcurrentJobs,
        int maxRetries,
        Duration retryTimeout,
        Duration requestTimeout,
        Duration connectTimeout,
        int stringVariableLimit,
        int defaultLogTailLines,
        int maxLogTailLines,
        int maxLogTailChars,
        String workerId) {

    /** The prefix of every configuration property of the connector. */
    public static final String PREFIX = "operaton.extensions.connector.kubernetes-job.";

    private static final Pattern DNS_LABEL = Pattern.compile("[a-z0-9]([-a-z0-9]*[a-z0-9])?");
    private static final Pattern DNS_SUBDOMAIN = Pattern.compile("[a-z0-9]([-a-z0-9.]*[a-z0-9])?");
    private static final int MAX_NAME_PREFIX = 20;
    private static final int MAX_NAME = 63;

    static KubernetesJobSettings resolve(KubernetesJobConfig c) {
        String kubeconfig = optional("kubeconfig", c.getKubeconfig());
        String context = optional("context", c.getContext());
        String topic = text("topic", c.getTopic());

        List<String> namespaces = names("allowed-namespaces", c.getAllowedNamespaces(), true);
        for (String namespace : namespaces) {
            requireDnsLabel("allowed-namespaces", namespace, MAX_NAME);
        }
        String defaultNamespace = optional("default-namespace", c.getDefaultNamespace());
        if (defaultNamespace == null) {
            if (namespaces.size() != 1) {
                throw invalid(
                        "default-namespace",
                        "is required when " + namespaces.size() + " namespaces are allowed, " + namespaces);
            }
            defaultNamespace = namespaces.get(0);
        } else if (!namespaces.contains(defaultNamespace)) {
            throw invalid(
                    "default-namespace", "'" + defaultNamespace + "' is not one of allowed-namespaces " + namespaces);
        }

        List<String> imageSources = names("allowed-images", c.getAllowedImages(), true);
        List<Pattern> images =
                imageSources.stream().map(KubernetesJobSettings::imagePattern).toList();

        Set<String> envNames = new LinkedHashSet<>(names("allowed-env-names", c.getAllowedEnvNames(), false));
        for (String name : envNames) {
            if (!KubernetesJobNames.isEnvName(name)) {
                throw invalid("allowed-env-names", "'" + name + "' is not a valid environment variable name");
            }
        }
        Set<String> secrets = new LinkedHashSet<>(names("allowed-secrets", c.getAllowedSecrets(), false));
        for (String secret : secrets) {
            requireDnsLabel("allowed-secrets", secret, 253);
        }

        Quantity maxCpu = quantity("max-cpu-limit", c.getMaxCpuLimit());
        Quantity defaultCpu = quantity("default-cpu-limit", c.getDefaultCpuLimit());
        requireNotAbove("default-cpu-limit", defaultCpu, "max-cpu-limit", maxCpu);
        Quantity maxMemory = quantity("max-memory-limit", c.getMaxMemoryLimit());
        Quantity defaultMemory = quantity("default-memory-limit", c.getDefaultMemoryLimit());
        requireNotAbove("default-memory-limit", defaultMemory, "max-memory-limit", maxMemory);

        long maxDeadline = seconds("max-active-deadline", c.getMaxActiveDeadline());
        long defaultDeadline = seconds("default-active-deadline", c.getDefaultActiveDeadline());
        if (defaultDeadline > maxDeadline) {
            throw invalid(
                    "default-active-deadline",
                    "is " + defaultDeadline + " seconds, above max-active-deadline (" + maxDeadline + " seconds)");
        }

        int maxBackoff = range("max-backoff-limit", c.getMaxBackoffLimit(), 0, 100);
        String prefix = text("job-name-prefix", c.getJobNamePrefix());
        if (prefix.length() > MAX_NAME_PREFIX || !DNS_LABEL.matcher(prefix).matches()) {
            throw invalid(
                    "job-name-prefix",
                    "'" + prefix + "' must be a DNS label (lower case letters, digits, '-') of at most "
                            + MAX_NAME_PREFIX + " characters");
        }
        String engineId = optional("engine-id", c.getEngineId());
        if (engineId != null && !KubernetesJobNames.isLabelValue(engineId)) {
            throw invalid(
                    "engine-id",
                    "'" + engineId + "' is not a valid Kubernetes label value (letters, digits, '-', '_' and '.', "
                            + "starting and ending with a letter or digit, at most 63 characters)");
        }
        long ttl = seconds("ttl-after-finished", c.getTtlAfterFinished());
        Duration lock = duration("lock-duration", c.getLockDuration(), Duration.ofSeconds(2), Duration.ofHours(1));
        if (ttl < 2 * lock.getSeconds()) {
            throw invalid(
                    "ttl-after-finished",
                    "is " + ttl + " seconds, below twice lock-duration (" + lock
                            + "): a Job whose lock holder died after it finished must still exist when another node"
                            + " takes the task over, or the step would run a second Job");
        }
        Duration poll = duration("poll-interval", c.getPollInterval(), Duration.ofMillis(100), Duration.ofMinutes(10));
        Duration resync = duration("resync-period", c.getResyncPeriod(), Duration.ofSeconds(1), Duration.ofHours(1));
        Duration grace = duration("wait-grace", c.getWaitGrace(), Duration.ZERO, Duration.ofHours(24));
        Duration retryTimeout = duration("retry-timeout", c.getRetryTimeout(), Duration.ZERO, Duration.ofHours(24));
        Duration request =
                duration("request-timeout", c.getRequestTimeout(), Duration.ofSeconds(1), Duration.ofMinutes(10));
        Duration connect =
                duration("connect-timeout", c.getConnectTimeout(), Duration.ofSeconds(1), Duration.ofMinutes(10));
        int concurrent = range("max-concurrent-jobs", c.getMaxConcurrentJobs(), 1, 1000);
        int retries = range("max-retries", c.getMaxRetries(), 0, 100);
        int stringLimit = range(
                "string-variable-limit", c.getStringVariableLimit(), 1, KubernetesJobConfig.MAX_STRING_VARIABLE_LIMIT);
        // 0 reads no log at all: no variable, and no log in an incident (a command may print a secret it was given)
        int maxLines = range("max-log-tail-lines", c.getMaxLogTailLines(), 0, 100_000);
        int defaultLines = range("default-log-tail-lines", c.getDefaultLogTailLines(), 0, maxLines);
        int maxChars = range("max-log-tail-chars", c.getMaxLogTailChars(), 1, 1_048_576);
        if (stringLimit > maxChars) {
            throw invalid(
                    "max-log-tail-chars",
                    "is " + maxChars + ", below string-variable-limit (" + stringLimit
                            + "): the default log tail would not fit");
        }
        String worker = optional("worker-id", c.getWorkerId());

        return new KubernetesJobSettings(
                kubeconfig,
                context,
                topic,
                List.copyOf(namespaces),
                defaultNamespace,
                List.copyOf(images),
                Set.copyOf(envNames),
                Set.copyOf(secrets),
                defaultCpu,
                maxCpu,
                defaultMemory,
                maxMemory,
                defaultDeadline,
                maxDeadline,
                maxBackoff,
                prefix,
                engineId,
                ttl,
                grace,
                lock,
                poll,
                resync,
                concurrent,
                retries,
                retryTimeout,
                request,
                connect,
                stringLimit,
                defaultLines,
                maxLines,
                maxChars,
                worker);
    }

    /** The CPU or memory amount of a quantity, for comparisons. */
    public static BigDecimal amount(Quantity quantity) {
        return quantity.getNumericalAmount();
    }

    private static Pattern imagePattern(String source) {
        try {
            return Pattern.compile(source);
        } catch (PatternSyntaxException e) {
            throw new KubernetesJobConnectorException(
                    PREFIX + "allowed-images: '" + source + "' is not a regular expression: " + e.getDescription(), e);
        }
    }

    private static KubernetesJobConnectorException invalid(String property, String problem) {
        return new KubernetesJobConnectorException(PREFIX + property + " " + problem);
    }

    private static String optional(String property, String value) {
        if (value == null) {
            return null;
        }
        if (value.isBlank()) {
            throw invalid(property, "is blank; leave it unset instead");
        }
        return value.trim();
    }

    private static String text(String property, String value) {
        if (value == null || value.isBlank()) {
            throw invalid(property, "is required");
        }
        return value.trim();
    }

    private static List<String> names(String property, List<String> values, boolean required) {
        if (values == null || values.isEmpty()) {
            if (required) {
                throw invalid(property, "is required: list at least one entry");
            }
            return List.of();
        }
        for (String value : values) {
            if (value == null || value.isBlank()) {
                throw invalid(property, "contains a blank entry");
            }
        }
        return values.stream().map(String::trim).toList();
    }

    private static void requireDnsLabel(String property, String value, int maxLength) {
        Pattern pattern = maxLength > MAX_NAME ? DNS_SUBDOMAIN : DNS_LABEL;
        if (value.length() > maxLength || !pattern.matcher(value).matches()) {
            throw invalid(
                    property,
                    "'" + value
                            + "' is not a valid Kubernetes name (lower case letters, digits, '-', and '.' in a Secret name; at most "
                            + maxLength + " characters)");
        }
    }

    private static Quantity quantity(String property, String value) {
        String text = text(property, value);
        Quantity quantity;
        try {
            quantity = Quantity.parse(text);
            // parsing is lazy: reading the amount is what rejects malformed text
            quantity.getNumericalAmount();
        } catch (IllegalArgumentException e) {
            throw new KubernetesJobConnectorException(
                    PREFIX + property + " '" + text + "' is not a Kubernetes quantity (for example 500m, 2, 512Mi)", e);
        }
        if (quantity.getNumericalAmount().signum() <= 0) {
            throw invalid(property, "'" + text + "' must be greater than zero");
        }
        return quantity;
    }

    private static void requireNotAbove(String property, Quantity value, String maxProperty, Quantity max) {
        if (value.getNumericalAmount().compareTo(max.getNumericalAmount()) > 0) {
            throw invalid(property, "'" + value + "' is above " + maxProperty + " ('" + max + "')");
        }
    }

    private static long seconds(String property, Duration value) {
        if (value == null) {
            throw invalid(property, "is required");
        }
        if (value.isNegative() || value.isZero() || value.getNano() != 0) {
            throw invalid(property, "is " + value + ": it must be a positive whole number of seconds");
        }
        return value.getSeconds();
    }

    private static Duration duration(String property, Duration value, Duration min, Duration max) {
        if (value == null) {
            throw invalid(property, "is required");
        }
        if (value.compareTo(min) < 0 || value.compareTo(max) > 0) {
            throw invalid(property, "is " + value + ": it must be between " + min + " and " + max);
        }
        return value;
    }

    private static int range(String property, int value, int min, int max) {
        if (value < min || value > max) {
            throw invalid(property, "is " + value + ": it must be between " + min + " and " + max);
        }
        return value;
    }
}
