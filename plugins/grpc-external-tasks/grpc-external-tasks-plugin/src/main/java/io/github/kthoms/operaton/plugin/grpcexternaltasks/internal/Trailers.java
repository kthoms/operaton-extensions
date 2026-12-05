/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.grpcexternaltasks.internal;

import io.grpc.Metadata;

/** Machine-readable trailers the server sets on a failed call, so a client never decides by message text. */
public final class Trailers {

    /**
     * Set (value {@code later}) on a RESOURCE_EXHAUSTED that clears by itself: the server-wide limit of waiting
     * requests ({@code max-pending-requests}). A client may retry with back-off. A RESOURCE_EXHAUSTED without
     * this trailer is a limit of the request itself (message size, waiting requests per stream, content size) that
     * waiting does not fix.
     */
    public static final Metadata.Key<String> RETRY_LATER =
            Metadata.Key.of("operaton-retry-later", Metadata.ASCII_STRING_MARSHALLER);

    private Trailers() {}

    static Metadata retryLater() {
        Metadata trailers = new Metadata();
        trailers.put(RETRY_LATER, "later");
        return trailers;
    }
}
