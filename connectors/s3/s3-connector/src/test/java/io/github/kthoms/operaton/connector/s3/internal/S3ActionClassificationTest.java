/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.s3.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.EnumMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * The split between reading and changing S3 decides which delegate call is refused before it is made when the
 * engine cannot store a JSON object value. Every operation is classified here, so a new one fails this test until
 * someone decides which side it is on.
 */
class S3ActionClassificationTest {

    private static final Map<S3Action, Boolean> CHANGES = new EnumMap<>(S3Action.class);

    static {
        CHANGES.put(S3Action.PUT, true);
        CHANGES.put(S3Action.GET, false);
        CHANGES.put(S3Action.LIST, false);
        CHANGES.put(S3Action.DELETE, true);
        CHANGES.put(S3Action.COPY, true);
        CHANGES.put(S3Action.PRESIGN, false);
    }

    @Test
    void everyOperationIsClassified() {
        assertThat(CHANGES.keySet()).containsExactlyInAnyOrder(S3Action.values());
    }

    @ParameterizedTest
    @EnumSource(S3Action.class)
    void anOperationChangesExactlyWhenTheTableSaysSo(S3Action action) {
        assertThat(action.changesS3()).as(action.id()).isEqualTo(CHANGES.get(action));
    }
}
