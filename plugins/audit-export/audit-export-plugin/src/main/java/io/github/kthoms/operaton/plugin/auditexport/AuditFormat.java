/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.auditexport;

import java.util.Locale;

/** The wire format of an event. */
public enum AuditFormat {
    /** One JSON object per event; over HTTP a request carries a JSON array of the batch. */
    JSON,
    /** ArcSight Common Event Format, one line per event. */
    CEF,
    /** An RFC 5424 syslog line whose structured data carries the fields; no free-text message. */
    RFC5424;

    public static AuditFormat parse(String text) {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("format must not be blank; one of json, cef, rfc5424");
        }
        String normalized = text.strip().toUpperCase(Locale.ROOT).replace("-", "");
        for (AuditFormat format : values()) {
            if (format.name().equals(normalized)) {
                return format;
            }
        }
        throw new IllegalArgumentException("format is unknown; one of json, cef, rfc5424");
    }
}
