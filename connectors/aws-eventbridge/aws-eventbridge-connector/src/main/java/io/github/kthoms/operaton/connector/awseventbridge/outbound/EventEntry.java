/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge.outbound;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;

/**
 * One event of a {@code PutEvents} call.
 *
 * @param eventBus the event bus name or ARN; {@code null} for the account's default bus
 * @param source the source of the event, not blank
 * @param detailType the detail type, not blank
 * @param detail the detail: one JSON object as text
 * @param resources the ARNs of the resources the event concerns, may be empty
 * @param time when the event occurred; {@code null}: AWS uses the time of the call
 * @param traceHeader the X-Ray trace header, may be {@code null}
 */
public record EventEntry(
        String eventBus,
        String source,
        String detailType,
        String detail,
        List<String> resources,
        Instant time,
        String traceHeader) {

    /** What the service counts for a time. */
    static final int TIME_BYTES = 14;

    public EventEntry {
        if (source == null || source.isBlank()) {
            throw new IllegalArgumentException("an event needs a source");
        }
        if (detailType == null || detailType.isBlank()) {
            throw new IllegalArgumentException("an event needs a detail type");
        }
        if (detail == null || detail.isBlank()) {
            throw new IllegalArgumentException("an event needs a detail");
        }
        resources = resources == null ? List.of() : List.copyOf(resources);
    }

    /** The size EventBridge counts: UTF-8 bytes of source, detail type, detail and resources, plus 14 for a time. */
    public long bytes() {
        long total = utf8(source) + utf8(detailType) + utf8(detail) + (time != null ? TIME_BYTES : 0);
        for (String resource : resources) {
            total += utf8(resource);
        }
        return total;
    }

    private static long utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8).length;
    }

    @Override
    public String toString() {
        return "EventEntry[" + bytes() + " bytes]";
    }
}
