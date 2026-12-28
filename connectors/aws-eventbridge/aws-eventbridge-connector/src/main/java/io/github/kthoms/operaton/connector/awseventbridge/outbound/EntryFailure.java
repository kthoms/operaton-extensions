/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge.outbound;

/**
 * An entry of a {@code PutEvents} call that EventBridge did not accept.
 *
 * @param index the position of the entry in the call, from 0
 * @param errorCode the error code of AWS when it is a plain identifier, else {@code Unknown}; never the error message
 */
public record EntryFailure(int index, String errorCode) {}
