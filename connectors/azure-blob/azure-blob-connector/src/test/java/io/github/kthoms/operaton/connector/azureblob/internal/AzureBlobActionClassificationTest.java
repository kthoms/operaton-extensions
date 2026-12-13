/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureblob.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.EnumMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * The split between reading and changing Azure Blob Storage decides which delegate call is refused before it is made when the
 * engine cannot store a JSON object value. Every operation is classified here, so a new one fails this test until
 * someone decides which side it is on.
 */
class AzureBlobActionClassificationTest {

    private static final Map<AzureBlobAction, Boolean> CHANGES = new EnumMap<>(AzureBlobAction.class);

    static {
        CHANGES.put(AzureBlobAction.PUT, true);
        CHANGES.put(AzureBlobAction.GET, false);
        CHANGES.put(AzureBlobAction.LIST, false);
        CHANGES.put(AzureBlobAction.DELETE, true);
        CHANGES.put(AzureBlobAction.COPY, true);
        CHANGES.put(AzureBlobAction.SAS, false);
    }

    @Test
    void everyOperationIsClassified() {
        assertThat(CHANGES.keySet()).containsExactlyInAnyOrder(AzureBlobAction.values());
    }

    @ParameterizedTest
    @EnumSource(AzureBlobAction.class)
    void anOperationChangesExactlyWhenTheTableSaysSo(AzureBlobAction action) {
        assertThat(action.changesBlobs()).as(action.id()).isEqualTo(CHANGES.get(action));
    }
}
