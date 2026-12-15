/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awsdynamodb.delegate;

import io.github.kthoms.operaton.connector.awsdynamodb.DynamoDbConnectionRegistry;
import io.github.kthoms.operaton.connector.awsdynamodb.internal.DynamoDbAction;

/** Runs {@code aws-dynamodb-get} as a delegate. Parameters and results: see {@link AbstractDynamoDbDelegate} and the README. */
public class DynamoDbGetDelegate extends AbstractDynamoDbDelegate {

    /** Finds the connections through the engine that runs the task. */
    public DynamoDbGetDelegate() {
        super(DynamoDbAction.GET, null);
    }

    public DynamoDbGetDelegate(DynamoDbConnectionRegistry registry) {
        super(DynamoDbAction.GET, registry);
    }
}
