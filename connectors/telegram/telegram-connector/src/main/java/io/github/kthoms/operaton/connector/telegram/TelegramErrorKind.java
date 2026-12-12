/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram;

import java.util.Arrays;
import java.util.Locale;

/**
 * Failures a task may ask to receive as a BPMN error ({@code bpmnErrorOn}) instead of an incident. Flood control (429)
 * and server errors (5xx) are never BPMN errors: a retry may succeed.
 */
public enum TelegramErrorKind {
    /** HTTP 400, for example {@code Bad Request: chat not found} or an unparsable text. */
    BAD_REQUEST(400),
    /** HTTP 403, for example {@code Forbidden: bot was blocked by the user}. */
    FORBIDDEN(403),
    /** HTTP 404. */
    NOT_FOUND(404);

    private final int status;

    TelegramErrorKind(int status) {
        this.status = status;
    }

    /** The BPMN error code, {@code TELEGRAM_<KIND>}. */
    public String bpmnErrorCode() {
        return "TELEGRAM_" + name();
    }

    /** The kind of an error code, {@code null} when none is selectable. */
    static TelegramErrorKind of(int errorCode) {
        for (TelegramErrorKind kind : values()) {
            if (kind.status == errorCode) {
                return kind;
            }
        }
        return null;
    }

    /** Parses a name such as {@code forbidden} or {@code BAD_REQUEST}. */
    static TelegramErrorKind parse(String name) {
        String normalized = name.trim().toUpperCase(Locale.ROOT).replace('-', '_');
        try {
            return valueOf(normalized);
        } catch (IllegalArgumentException e) {
            throw new TelegramException("Unknown bpmnErrorOn value '" + name + "'; supported: "
                    + Arrays.toString(values()) + " (a list or a comma separated text)");
        }
    }
}
