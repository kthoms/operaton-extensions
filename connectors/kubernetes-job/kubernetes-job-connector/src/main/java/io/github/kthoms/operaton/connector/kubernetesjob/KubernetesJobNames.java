/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.kubernetesjob;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.regex.Pattern;

/** Names of Jobs and environment variables. Stateless. */
public final class KubernetesJobNames {

    private static final Pattern ENV_NAME = Pattern.compile("[-._a-zA-Z][-._a-zA-Z0-9]*");
    private static final Pattern LABEL_VALUE = Pattern.compile("[A-Za-z0-9]([-_.A-Za-z0-9]{0,61}[A-Za-z0-9])?");
    private static final int HASH_CHARS = 24;

    private KubernetesJobNames() {}

    /**
     * The name of the Job that belongs to an activity instance of an engine: {@code <prefix>-<24 hex digits>} of the
     * SHA-256 of the engine identity and the activity instance id. The same activity instance of the same engine
     * always gets the same name, so a retry of the step finds the Job it started instead of starting a second one;
     * engines with different identities never share a name, even when their databases hand out the same activity
     * instance ids (collisions that remain are detected by the connector through the labels and annotations of the
     * Job).
     */
    public static String jobName(String prefix, String engineId, String activityInstanceId) {
        if (activityInstanceId == null || activityInstanceId.isBlank()) {
            throw new KubernetesJobConnectorException(
                    "Cannot derive a Job name: the external task has no activity instance id");
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest((engineId + "\n" + activityInstanceId).getBytes(StandardCharsets.UTF_8));
            return prefix + "-" + HexFormat.of().formatHex(digest).substring(0, HASH_CHARS);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required by every Java platform", e);
        }
    }

    /** Whether the text is a valid Kubernetes label value (and not empty). */
    public static boolean isLabelValue(String value) {
        return value != null && LABEL_VALUE.matcher(value).matches();
    }

    /** Whether the text is a valid environment variable name for a container. */
    public static boolean isEnvName(String name) {
        return name != null && ENV_NAME.matcher(name).matches();
    }
}
