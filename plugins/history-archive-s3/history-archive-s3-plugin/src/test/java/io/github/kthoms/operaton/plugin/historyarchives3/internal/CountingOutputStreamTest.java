/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyarchives3.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.plugin.historyarchives3.HistoryArchiveException;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import org.junit.jupiter.api.Test;

/** The document stream stops the build at the limit instead of filling memory first. */
class CountingOutputStreamTest {

    @Test
    void passesExactlyTheLimitOn() throws IOException {
        ByteArrayOutputStream target = new ByteArrayOutputStream();
        try (var out = new Archiver.CountingOutputStream(target, 10, "pi-1")) {
            out.write(new byte[6], 0, 6);
            out.write(new byte[3], 0, 3);
            out.write(1);
        }

        assertThat(target.size()).isEqualTo(10);
    }

    @Test
    void failsOnTheByteAfterTheLimitWithoutPassingItOn() throws IOException {
        ByteArrayOutputStream target = new ByteArrayOutputStream();
        var out = new Archiver.CountingOutputStream(target, 10, "pi-1");
        out.write(new byte[10], 0, 10);

        assertThatThrownBy(() -> out.write(1))
                .isInstanceOf(HistoryArchiveException.class)
                .hasMessageContaining("pi-1")
                .hasMessageContaining("limit of 10 bytes (max-archive-size)");
        assertThat(target.size()).isEqualTo(10);
    }

    @Test
    void failsOnABlockThatCrossesTheLimit() {
        ByteArrayOutputStream target = new ByteArrayOutputStream();
        var out = new Archiver.CountingOutputStream(target, 10, "pi-2");

        assertThatThrownBy(() -> out.write(new byte[11], 0, 11))
                .isInstanceOf(HistoryArchiveException.class)
                .hasMessageContaining("pi-2");
        assertThat(target.size()).isZero();
    }
}
