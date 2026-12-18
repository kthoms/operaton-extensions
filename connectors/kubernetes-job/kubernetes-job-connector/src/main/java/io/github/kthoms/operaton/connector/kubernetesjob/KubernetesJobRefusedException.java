/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.kubernetesjob;

/**
 * A call that the configured policy refuses (image, namespace, environment, resource or deadline outside the
 * allow-lists and limits, an unknown or malformed parameter). Nothing was created in the cluster. A retry cannot
 * succeed, so the external task fails with no retries left and the engine opens an incident with this message.
 */
public class KubernetesJobRefusedException extends KubernetesJobConnectorException {

    private static final long serialVersionUID = 1L;

    public KubernetesJobRefusedException(String message) {
        super(message);
    }
}
