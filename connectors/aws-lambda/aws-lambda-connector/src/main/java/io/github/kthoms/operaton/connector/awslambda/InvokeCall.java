/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awslambda;

/**
 * One invocation.
 *
 * @param functionName name, ARN or partial ARN of the function; may carry a {@code :qualifier}
 * @param qualifier version or alias, or {@code null}
 * @param type how to invoke
 * @param payload the request body (normally JSON), or {@code null} to send none
 * @param clientContext client context as JSON text for a synchronous call, or {@code null}
 * @param logTail whether to return the last 4 KB of the execution log (synchronous only)
 */
public record InvokeCall(
        String functionName,
        String qualifier,
        InvocationType type,
        byte[] payload,
        String clientContext,
        boolean logTail) {}
