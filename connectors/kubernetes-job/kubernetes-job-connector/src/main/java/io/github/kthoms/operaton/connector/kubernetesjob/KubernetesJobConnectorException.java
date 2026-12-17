/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.kubernetesjob;

/**
 * A failure of the Kubernetes Job connector: invalid configuration, a cluster call that failed, a Job that cannot be
 * adopted. The message names what was attempted and with which identifiers; it never contains credentials.
 */
public class KubernetesJobConnectorException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public KubernetesJobConnectorException(String message) {
        super(message);
    }

    public KubernetesJobConnectorException(String message, Throwable cause) {
        super(message, cause);
    }
}
