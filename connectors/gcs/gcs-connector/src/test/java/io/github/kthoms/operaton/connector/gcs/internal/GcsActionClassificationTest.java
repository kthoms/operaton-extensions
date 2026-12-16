/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcs.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.EnumMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * The split between reading and changing Google Cloud Storage decides which delegate call is refused before it is made when the
 * engine cannot store a JSON object value. Every operation is classified here, so a new one fails this test until
 * someone decides which side it is on.
 */
class GcsActionClassificationTest {

    private static final Map<GcsAction, Boolean> CHANGES = new EnumMap<>(GcsAction.class);

    static {
        CHANGES.put(GcsAction.PUT, true);
        CHANGES.put(GcsAction.GET, false);
        CHANGES.put(GcsAction.LIST, false);
        CHANGES.put(GcsAction.DELETE, true);
        CHANGES.put(GcsAction.COPY, true);
        CHANGES.put(GcsAction.SIGNED_URL, false);
    }

    @Test
    void everyOperationIsClassified() {
        assertThat(CHANGES.keySet()).containsExactlyInAnyOrder(GcsAction.values());
    }

    @ParameterizedTest
    @EnumSource(GcsAction.class)
    void anOperationChangesExactlyWhenTheTableSaysSo(GcsAction action) {
        assertThat(action.changesObjects()).as(action.id()).isEqualTo(CHANGES.get(action));
    }
}
