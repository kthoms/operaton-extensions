/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.a2a;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.EnumMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * The split between reading and changing the agent's task decides which delegate call is refused before it is made
 * when the engine cannot store a JSON object value. Every operation is classified here, so a new one fails this test
 * until someone decides which side it is on.
 */
class A2aOperationClassificationTest {

    private static final Map<A2aOperation, Boolean> CHANGES = new EnumMap<>(A2aOperation.class);

    static {
        CHANGES.put(A2aOperation.SEND, true);
        CHANGES.put(A2aOperation.GET_TASK, false);
        CHANGES.put(A2aOperation.CANCEL_TASK, true);
    }

    @Test
    void everyOperationIsClassified() {
        assertThat(CHANGES.keySet()).containsExactlyInAnyOrder(A2aOperation.values());
    }

    @ParameterizedTest
    @EnumSource(A2aOperation.class)
    void anOperationChangesTheAgentExactlyWhenTheTableSaysSo(A2aOperation operation) {
        assertThat(operation.changesAgent()).as(operation.id()).isEqualTo(CHANGES.get(operation));
    }
}
