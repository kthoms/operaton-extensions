/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awslambda;

/**
 * What Lambda answered. A function error is a result, not an exception, at this level; the
 * connector turns it into a BPMN error.
 *
 * @param statusCode 200 for a synchronous call, 202 for an asynchronous one
 * @param functionError {@code Handled} or {@code Unhandled} when the function ran and failed, else {@code null}
 * @param executedVersion the version that ran ({@code $LATEST} or a number); synchronous only
 * @param payload the response body, never {@code null}, empty for an asynchronous call
 * @param logTail the decoded log tail when requested, else {@code null}
 * @param requestId the AWS request id
 */
public record InvokeResult(
        int statusCode,
        String functionError,
        String executedVersion,
        byte[] payload,
        String logTail,
        String requestId) {}
