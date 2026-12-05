/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.internal;

import com.fasterxml.jackson.core.JsonLocation;
import com.fasterxml.jackson.core.JsonProcessingException;

/**
 * Describes JSON failures without the parser's text. Jackson quotes a fragment of the input in its messages, and event
 * data and process variables may hold secrets, so no message, response, log line or stored task exception built from
 * a JSON failure may carry {@code getMessage()} or {@code getOriginalMessage()}: only the exception class and the line
 * and column are named. Every place that reports a JSON failure goes through here.
 */
public final class JsonErrors {

    private JsonErrors() {}

    /** The exception class and, when known, the line and column; never the parser's message. */
    public static String describe(JsonProcessingException e) {
        StringBuilder text = new StringBuilder(e.getClass().getSimpleName());
        JsonLocation at = e.getLocation();
        if (at != null && at.getLineNr() >= 0) {
            text.append(" at line ").append(at.getLineNr()).append(", column ").append(at.getColumnNr());
        }
        return text.toString();
    }

    /** The first {@link JsonProcessingException} in the cause chain of {@code failure}, {@code null} when none. */
    public static JsonProcessingException findJsonFailure(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof JsonProcessingException json) {
                return json;
            }
            if (cause.getCause() == cause) {
                break;
            }
        }
        return null;
    }
}
