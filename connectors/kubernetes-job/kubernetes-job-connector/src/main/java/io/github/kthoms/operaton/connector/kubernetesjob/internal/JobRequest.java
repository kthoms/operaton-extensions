/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.kubernetesjob.internal;

import io.fabric8.kubernetes.api.model.Quantity;
import io.github.kthoms.operaton.connector.kubernetesjob.KubernetesJobNames;
import io.github.kthoms.operaton.connector.kubernetesjob.KubernetesJobRefusedException;
import io.github.kthoms.operaton.connector.kubernetesjob.KubernetesJobSettings;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * The parameters of one call, read from the local variables of the service task and checked against the configured
 * policy. Every violation is a {@link KubernetesJobRefusedException} that names the parameter and the limit; nothing
 * is clamped or defaulted silently. Not API.
 *
 * @param image the container image, matching the allow-list
 * @param namespace the namespace, one of the allowed
 * @param command the container entrypoint, or {@code null} for the image's own
 * @param args the container arguments, or {@code null}
 * @param env literal environment variables, names from the allow-list
 * @param secretEnv environment variables read from a Secret, names and Secrets from the allow-lists
 * @param cpuLimit the CPU limit (also the request)
 * @param memoryLimit the memory limit (also the request)
 * @param activeDeadlineSeconds the Job's {@code activeDeadlineSeconds}
 * @param backoffLimit the Job's {@code backoffLimit}
 * @param onFailure how a failed Job ends the task
 * @param errorCode the BPMN error code when {@code onFailure} is {@code bpmn-error}
 * @param cleanup when the Job is deleted
 * @param logTailLines the lines read from the log, 0 for none
 * @param logTailChars the longest log tail kept
 * @param resultPrefix the prefix of the result variables
 */
public record JobRequest(
        String image,
        String namespace,
        List<String> command,
        List<String> args,
        Map<String, String> env,
        Map<String, SecretRef> secretEnv,
        Quantity cpuLimit,
        Quantity memoryLimit,
        long activeDeadlineSeconds,
        int backoffLimit,
        OnFailure onFailure,
        String errorCode,
        Cleanup cleanup,
        int logTailLines,
        int logTailChars,
        String resultPrefix) {

    /** How a failed Job ends the external task. */
    public enum OnFailure {
        /** The task fails without retries: the engine opens an incident. */
        FAIL,
        /** The task throws a BPMN error. */
        BPMN_ERROR;

        static OnFailure parse(String value) {
            return switch (value) {
                case "fail" -> FAIL;
                case "bpmn-error" -> BPMN_ERROR;
                default ->
                    throw new KubernetesJobRefusedException(
                            "parameter 'onFailure' is '" + value + "'; allowed: fail, bpmn-error");
            };
        }
    }

    /** When the Job and its pods are deleted. */
    public enum Cleanup {
        ALWAYS,
        ON_SUCCESS,
        NEVER;

        static Cleanup parse(String value) {
            return switch (value) {
                case "always" -> ALWAYS;
                case "on-success" -> ON_SUCCESS;
                case "never" -> NEVER;
                default ->
                    throw new KubernetesJobRefusedException(
                            "parameter 'cleanup' is '" + value + "'; allowed: always, on-success, never");
            };
        }
    }

    /** A reference to one key of a Secret. */
    public record SecretRef(String secret, String key) {}

    /** The default of {@code onFailure}. */
    static final String DEFAULT_ERROR_CODE = "KUBERNETES_JOB_FAILED";

    /** The default of {@code resultPrefix}. */
    static final String DEFAULT_RESULT_PREFIX = "kubernetesJob";

    /** Every parameter a call may set. */
    public static final Set<String> KNOWN = Set.of(
            "image",
            "namespace",
            "command",
            "args",
            "env",
            "secretEnv",
            "cpuLimit",
            "memoryLimit",
            "activeDeadlineSeconds",
            "backoffLimit",
            "onFailure",
            "errorCode",
            "cleanup",
            "logTailLines",
            "logTailChars",
            "resultPrefix");

    /**
     * The local variables the engine itself creates on the execution of a multi-instance service task. They are not
     * parameters of the call and are never refused.
     */
    static final Set<String> ENGINE_LOCALS =
            Set.of("loopCounter", "nrOfInstances", "nrOfActiveInstances", "nrOfCompletedInstances");

    /**
     * Refuses a local variable of the task that is neither a parameter nor one of the engine's own multi-instance
     * variables, so a misspelled parameter fails instead of being ignored. Only the names are needed: the values
     * of the unknown variables are never read.
     *
     * @param names the names of the local variables of the task
     * @throws KubernetesJobRefusedException when a name is unknown
     */
    public static void requireKnownNames(Collection<String> names) {
        List<String> unknown = names.stream()
                .filter(name -> !KNOWN.contains(name) && !ENGINE_LOCALS.contains(name))
                .sorted()
                .toList();
        if (!unknown.isEmpty()) {
            throw new KubernetesJobRefusedException(
                    "unknown parameter(s) " + unknown + "; known: " + new TreeSet<>(KNOWN));
        }
    }

    /**
     * Reads and checks the parameters.
     *
     * @throws KubernetesJobRefusedException when a parameter is unknown, malformed or outside the policy
     */
    public static JobRequest parse(Map<String, Object> variables, KubernetesJobSettings settings) {
        Params params = new Params(variables);
        params.rejectUnknown();

        String image = params.string("image");
        if (image == null) {
            throw new KubernetesJobRefusedException("parameter 'image' is required");
        }
        // an image reference is printable ASCII: no whitespace (not even a no-break space) or control character
        if (image.chars().anyMatch(c -> c <= 0x20 || c >= 0x7f)) {
            throw new KubernetesJobRefusedException(
                    "parameter 'image' must consist of printable ASCII characters without whitespace");
        }
        if (settings.allowedImages().stream()
                .noneMatch(pattern -> pattern.matcher(image).matches())) {
            throw new KubernetesJobRefusedException("image '" + image + "' is not allowed: it matches none of "
                    + settings.allowedImages().stream()
                            .map(p -> "'" + p.pattern() + "'")
                            .toList() + " (allowed-images)");
        }

        String namespace = params.string("namespace");
        if (namespace == null) {
            namespace = settings.defaultNamespace();
        } else if (!settings.allowedNamespaces().contains(namespace)) {
            throw new KubernetesJobRefusedException("namespace '" + namespace + "' is not allowed; allowed: "
                    + settings.allowedNamespaces() + " (allowed-namespaces)");
        }

        List<String> command = params.stringList("command");
        List<String> args = params.stringList("args");

        Map<String, String> env = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : params.stringMap("env").entrySet()) {
            requireEnvName(e.getKey(), settings);
            env.put(e.getKey(), e.getValue());
        }
        Map<String, SecretRef> secretEnv = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : params.stringMap("secretEnv").entrySet()) {
            requireEnvName(e.getKey(), settings);
            if (env.containsKey(e.getKey())) {
                throw new KubernetesJobRefusedException(
                        "environment variable '" + e.getKey() + "' is set in both 'env' and 'secretEnv'");
            }
            secretEnv.put(e.getKey(), secretRef(e.getKey(), e.getValue(), settings));
        }

        Quantity cpu = limit(params, "cpuLimit", settings.defaultCpuLimit(), settings.maxCpuLimit(), "max-cpu-limit");
        Quantity memory = limit(
                params, "memoryLimit", settings.defaultMemoryLimit(), settings.maxMemoryLimit(), "max-memory-limit");

        long deadline = settings.defaultActiveDeadlineSeconds();
        Long requestedDeadline = params.integer("activeDeadlineSeconds");
        if (requestedDeadline != null) {
            if (requestedDeadline < 1 || requestedDeadline > settings.maxActiveDeadlineSeconds()) {
                throw new KubernetesJobRefusedException("parameter 'activeDeadlineSeconds' is " + requestedDeadline
                        + "; allowed: 1 to " + settings.maxActiveDeadlineSeconds() + " (max-active-deadline)");
            }
            deadline = requestedDeadline;
        }

        int backoff = 0;
        Long requestedBackoff = params.integer("backoffLimit");
        if (requestedBackoff != null) {
            if (requestedBackoff < 0 || requestedBackoff > settings.maxBackoffLimit()) {
                throw new KubernetesJobRefusedException("parameter 'backoffLimit' is " + requestedBackoff
                        + "; allowed: 0 to " + settings.maxBackoffLimit() + " (max-backoff-limit)");
            }
            backoff = requestedBackoff.intValue();
        }

        String onFailureText = params.string("onFailure");
        OnFailure onFailure = onFailureText == null ? OnFailure.FAIL : OnFailure.parse(onFailureText);
        String errorCode = params.string("errorCode");
        if (errorCode != null && onFailure != OnFailure.BPMN_ERROR) {
            throw new KubernetesJobRefusedException("parameter 'errorCode' needs onFailure=bpmn-error");
        }
        String cleanupText = params.string("cleanup");
        Cleanup cleanup = cleanupText == null ? Cleanup.ALWAYS : Cleanup.parse(cleanupText);

        int lines = settings.defaultLogTailLines();
        Long requestedLines = params.integer("logTailLines");
        if (requestedLines != null) {
            if (requestedLines < 0 || requestedLines > settings.maxLogTailLines()) {
                throw new KubernetesJobRefusedException("parameter 'logTailLines' is " + requestedLines
                        + "; allowed: 0 (no log) to " + settings.maxLogTailLines() + " (max-log-tail-lines)");
            }
            lines = requestedLines.intValue();
        }
        int chars = settings.stringVariableLimit();
        Long requestedChars = params.integer("logTailChars");
        if (requestedChars != null) {
            if (requestedChars < 1 || requestedChars > settings.maxLogTailChars()) {
                throw new KubernetesJobRefusedException("parameter 'logTailChars' is " + requestedChars
                        + "; allowed: 1 to " + settings.maxLogTailChars() + " (max-log-tail-chars)");
            }
            chars = requestedChars.intValue();
        }

        String prefix = params.string("resultPrefix");
        if (prefix == null) {
            prefix = DEFAULT_RESULT_PREFIX;
        } else if (!prefix.matches("[a-zA-Z][a-zA-Z0-9]*")) {
            throw new KubernetesJobRefusedException(
                    "parameter 'resultPrefix' is '" + prefix + "'; it must be a letter followed by letters or digits");
        }

        return new JobRequest(
                image,
                namespace,
                command,
                args,
                Collections.unmodifiableMap(env),
                Collections.unmodifiableMap(secretEnv),
                cpu,
                memory,
                deadline,
                backoff,
                onFailure,
                errorCode == null ? DEFAULT_ERROR_CODE : errorCode,
                cleanup,
                lines,
                chars,
                prefix);
    }

    private static void requireEnvName(String name, KubernetesJobSettings settings) {
        if (!KubernetesJobNames.isEnvName(name)) {
            throw new KubernetesJobRefusedException("'" + name + "' is not a valid environment variable name");
        }
        if (!settings.allowedEnvNames().contains(name)) {
            throw new KubernetesJobRefusedException("environment variable '" + name
                    + "' is not allowed; allowed names: " + new TreeSet<>(settings.allowedEnvNames())
                    + " (allowed-env-names)");
        }
    }

    private static SecretRef secretRef(String envName, String reference, KubernetesJobSettings settings) {
        int colon = reference.indexOf(':');
        if (colon < 1 || colon == reference.length() - 1) {
            throw new KubernetesJobRefusedException("secretEnv '" + envName
                    + "' must reference a Secret key as '<secret>:<key>'; the value is not shown");
        }
        String secret = reference.substring(0, colon);
        String key = reference.substring(colon + 1);
        if (!settings.allowedSecrets().contains(secret)) {
            throw new KubernetesJobRefusedException("secretEnv '" + envName + "' references Secret '" + secret
                    + "', which is not allowed; allowed: " + new TreeSet<>(settings.allowedSecrets())
                    + " (allowed-secrets)");
        }
        if (!key.matches("[-._a-zA-Z0-9]+")) {
            throw new KubernetesJobRefusedException(
                    "secretEnv '" + envName + "' references an invalid key '" + key + "' of Secret '" + secret + "'");
        }
        return new SecretRef(secret, key);
    }

    private static Quantity limit(Params p, String name, Quantity defaultValue, Quantity max, String maxProperty) {
        String text = p.string(name);
        if (text == null) {
            return defaultValue;
        }
        Quantity quantity;
        BigDecimal amount;
        try {
            quantity = Quantity.parse(text);
            // parsing is lazy: reading the amount is what rejects malformed text
            amount = quantity.getNumericalAmount();
        } catch (IllegalArgumentException e) {
            throw new KubernetesJobRefusedException("parameter '" + name + "' is '" + text
                    + "', not a Kubernetes quantity (for example 500m, 2, 512Mi)");
        }
        if (amount.signum() <= 0) {
            throw new KubernetesJobRefusedException("parameter '" + name + "' is '" + text + "'; it must be positive");
        }
        if (amount.compareTo(max.getNumericalAmount()) > 0) {
            throw new KubernetesJobRefusedException(
                    "parameter '" + name + "' is '" + text + "', above " + maxProperty + " ('" + max + "')");
        }
        return quantity;
    }

    /** Typed access to the call's variables; every type mismatch is a refusal that names the parameter. */
    private static final class Params {

        private final Map<String, Object> values;

        Params(Map<String, Object> values) {
            this.values = values;
        }

        void rejectUnknown() {
            requireKnownNames(values.keySet());
        }

        String string(String name) {
            Object value = values.get(name);
            if (value == null) {
                return null;
            }
            if (!(value instanceof CharSequence)) {
                throw new KubernetesJobRefusedException("parameter '" + name + "' must be text, but is a "
                        + value.getClass().getSimpleName());
            }
            String text = value.toString().trim();
            if (text.isEmpty()) {
                throw new KubernetesJobRefusedException(
                        "parameter '" + name + "' is blank; leave it unset to use its default");
            }
            return text;
        }

        Long integer(String name) {
            Object value = values.get(name);
            if (value == null) {
                return null;
            }
            if (value instanceof Integer || value instanceof Long || value instanceof Short || value instanceof Byte) {
                return ((Number) value).longValue();
            }
            if (value instanceof CharSequence text) {
                if (text.toString().isBlank()) {
                    throw new KubernetesJobRefusedException(
                            "parameter '" + name + "' is blank; leave it unset to use its default");
                }
                try {
                    return Long.parseLong(text.toString().trim());
                } catch (NumberFormatException e) {
                    throw new KubernetesJobRefusedException(
                            "parameter '" + name + "' is '" + text + "', not a whole number");
                }
            }
            throw new KubernetesJobRefusedException("parameter '" + name + "' must be a whole number, but is a "
                    + value.getClass().getSimpleName());
        }

        List<String> stringList(String name) {
            Object value = values.get(name);
            if (value == null) {
                return null;
            }
            if (!(value instanceof Iterable<?> items)) {
                throw new KubernetesJobRefusedException("parameter '" + name + "' must be a list of text, but is a "
                        + value.getClass().getSimpleName());
            }
            List<String> result = new ArrayList<>();
            for (Object item : items) {
                if (!(item instanceof CharSequence)) {
                    throw new KubernetesJobRefusedException("parameter '" + name + "' must contain only text entries");
                }
                result.add(item.toString());
            }
            if (result.isEmpty()) {
                throw new KubernetesJobRefusedException("parameter '" + name + "' is an empty list; leave it unset");
            }
            return List.copyOf(result);
        }

        Map<String, String> stringMap(String name) {
            Object value = values.get(name);
            if (value == null) {
                return Map.of();
            }
            if (!(value instanceof Map<?, ?> map)) {
                throw new KubernetesJobRefusedException("parameter '" + name + "' must be a map, but is a "
                        + value.getClass().getSimpleName());
            }
            Map<String, String> result = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                Object entryValue = entry.getValue();
                if (!(entry.getKey() instanceof String key)
                        || !(entryValue instanceof CharSequence
                                || entryValue instanceof Number
                                || entryValue instanceof Boolean)) {
                    throw new KubernetesJobRefusedException(
                            "parameter '" + name + "' must map names to text, number or boolean values");
                }
                result.put(key, entryValue.toString());
            }
            return result;
        }
    }
}
