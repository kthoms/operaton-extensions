/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis.internal;

import io.github.kthoms.operaton.connector.awskinesis.AwsKinesisException;

/**
 * Closes several resources so that one failing close never leaves the others open: every resource is closed, the first
 * failure is rethrown and the later ones are attached to it as suppressed. The one place that closes the connector's
 * resources (an AWS connection's clients, the connections of a registry). Not API.
 */
public final class Closer {

    private Closer() {}

    /**
     * Closes every resource in order ({@code null} entries are skipped).
     *
     * @param what names the owner of the resources for a checked failure, e.g. {@code AWS connection 'orders'}
     * @throws RuntimeException the first failure, with the later failures suppressed; a checked one is wrapped in an
     *     {@link AwsKinesisException} that names its reason (class, AWS code) and chains a copy of it without messages;
     *     an unchecked one is rethrown as it is
     * @throws Error the first failure when it is an {@link Error}, with the later failures suppressed
     */
    public static void closeAll(String what, Iterable<? extends AutoCloseable> resources) {
        Throwable first = null;
        for (AutoCloseable resource : resources) {
            if (resource == null) {
                continue;
            }
            try {
                resource.close();
            } catch (Exception | Error e) {
                Throwable failure = e instanceof RuntimeException || e instanceof Error
                        ? e
                        : new AwsKinesisException(
                                "closing " + what + " failed: " + Failures.reason(e), Failures.withoutMessages(e));
                if (first == null) {
                    first = failure;
                } else if (first != failure) {
                    first.addSuppressed(failure);
                }
            }
        }
        if (first instanceof RuntimeException runtime) {
            throw runtime;
        }
        if (first instanceof Error error) {
            throw error;
        }
    }
}
