/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis.inbound;

import io.github.kthoms.operaton.connector.awskinesis.AwsKinesisException;

/**
 * A stored checkpoint the connector did not write (edited by hand, written by another tool, damaged): the shard is not
 * read until an operator fixes or deletes the entry. Distinct from a failure of the store itself, which is retried with
 * a backoff. The message never quotes the stored text.
 */
final class UnknownCheckpointException extends AwsKinesisException {

    private static final long serialVersionUID = 1L;

    UnknownCheckpointException(String message) {
        super(message);
    }
}
