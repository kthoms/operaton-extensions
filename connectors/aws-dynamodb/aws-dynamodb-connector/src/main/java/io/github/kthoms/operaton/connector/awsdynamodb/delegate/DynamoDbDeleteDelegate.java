/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awsdynamodb.delegate;

import io.github.kthoms.operaton.connector.awsdynamodb.DynamoDbConnectionRegistry;
import io.github.kthoms.operaton.connector.awsdynamodb.internal.DynamoDbAction;

/** Runs {@code aws-dynamodb-delete} as a delegate. Parameters and results: see {@link AbstractDynamoDbDelegate} and the README. */
public class DynamoDbDeleteDelegate extends AbstractDynamoDbDelegate {

    /** Finds the connections through the engine that runs the task. */
    public DynamoDbDeleteDelegate() {
        super(DynamoDbAction.DELETE, null);
    }

    public DynamoDbDeleteDelegate(DynamoDbConnectionRegistry registry) {
        super(DynamoDbAction.DELETE, registry);
    }
}
