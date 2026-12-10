/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awslambda;

import java.util.Locale;

/** How a function is invoked. */
public enum InvocationType {
    /** Synchronous: the call waits for the function and returns its response ({@code RequestResponse}). */
    REQUEST_RESPONSE("RequestResponse"),
    /** Asynchronous: Lambda queues the event and answers 202 at once ({@code Event}). */
    EVENT("Event");

    private final String awsName;

    InvocationType(String awsName) {
        this.awsName = awsName;
    }

    /** The name the Lambda API uses. */
    public String awsName() {
        return awsName;
    }

    /** Parses the AWS name or the enum name, case-insensitively, also {@code sync} and {@code async}. */
    public static InvocationType parse(String text) {
        String t = text.trim().toLowerCase(Locale.ROOT).replace("_", "");
        return switch (t) {
            case "requestresponse", "sync" -> REQUEST_RESPONSE;
            case "event", "async" -> EVENT;
            default ->
                throw new LambdaConnectorException(
                        "Unknown invocationType '" + text + "'; use RequestResponse (sync) or Event (async)");
        };
    }
}
