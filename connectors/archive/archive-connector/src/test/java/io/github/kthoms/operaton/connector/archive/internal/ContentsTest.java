/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.archive.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.archive.service.ArchiveConnectorException;
import java.io.ByteArrayInputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The size limit of a streamed input at its boundaries, the largest limit included. */
class ContentsTest {

    @ParameterizedTest
    @ValueSource(longs = {3, 4, Integer.MAX_VALUE, Long.MAX_VALUE - 1, Long.MAX_VALUE})
    void aStreamUpToTheLimitIsRead(long limit) {
        assertThat(Contents.bytes(
                        "The archive", new ByteArrayInputStream(new byte[] {1, 2, 3}), limit, "max-archive-size"))
                .containsExactly(1, 2, 3);
    }

    @Test
    void aStreamOneByteOverTheLimitIsRefusedNamingTheProperty() {
        assertThatThrownBy(() -> Contents.bytes(
                        "The archive", new ByteArrayInputStream(new byte[] {1, 2, 3}), 2, "max-archive-size"))
                .isInstanceOf(ArchiveConnectorException.class)
                .hasMessage("The archive is larger than the limit of 2 bytes (max-archive-size)");
    }
}
