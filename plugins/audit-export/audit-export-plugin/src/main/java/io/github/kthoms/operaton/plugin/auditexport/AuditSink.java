/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.auditexport;

import java.util.List;

/**
 * Receives batches of events. A sink that returns normally has handed the whole batch over; any failure, including a
 * partial one, is an {@link AuditExportException}: the exporter then sends the same batch again, so a sink must tolerate
 * a repeated batch (the receiver deduplicates on {@link AuditEvent#id()}). Called from one thread at a time.
 */
public interface AuditSink extends AutoCloseable {

    /** Short name for logs, never containing credentials, for example {@code http://siem.example.org:8088}. */
    String describe();

    /** Delivers the events in order; throws {@link AuditExportException} when they were not (all) delivered. */
    void send(List<AuditEvent> batch);

    @Override
    default void close() {}
}
