/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.graphqlapi;

import graphql.ErrorClassification;

/** The classification of the errors this API reports; everything else is {@link #INTERNAL_ERROR}. */
public enum GraphQlApiErrorType implements ErrorClassification {
    /** No authenticated user. */
    UNAUTHORIZED,
    /** The engine's authorization denied the operation. */
    FORBIDDEN,
    /** The caller's request is invalid. */
    BAD_REQUEST,
    /** The data was changed concurrently; retrying the operation may succeed. */
    CONFLICT,
    /** An unexpected failure; the client gets an error id, the details are in the server log. */
    INTERNAL_ERROR
}
