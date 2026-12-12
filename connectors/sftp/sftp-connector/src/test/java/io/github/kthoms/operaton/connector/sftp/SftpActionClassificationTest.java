/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sftp;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.sftp.internal.SftpAction;
import java.util.EnumMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * The split between reading and changing the server decides which delegate call is refused before it is made when
 * the engine cannot store a JSON object value. Every operation is classified here, so a new one fails this test
 * until someone decides which side it is on.
 */
class SftpActionClassificationTest {

    private static final Map<SftpAction, Boolean> CHANGES = new EnumMap<>(SftpAction.class);

    static {
        CHANGES.put(SftpAction.PUT, true);
        CHANGES.put(SftpAction.GET, false);
        CHANGES.put(SftpAction.LIST, false);
        CHANGES.put(SftpAction.MOVE, true);
        CHANGES.put(SftpAction.DELETE, true);
        CHANGES.put(SftpAction.MKDIR, true);
    }

    @Test
    void everyOperationIsClassified() {
        assertThat(CHANGES.keySet()).containsExactlyInAnyOrder(SftpAction.values());
    }

    @ParameterizedTest
    @EnumSource(SftpAction.class)
    void anOperationChangesTheServerExactlyWhenTheTableSaysSo(SftpAction action) {
        assertThat(action.changesServer(Map.of())).as(action.id()).isEqualTo(CHANGES.get(action));
    }

    @Test
    void aDownloadThatDeletesTheFileChangesTheServer() {
        assertThat(SftpAction.GET.changesServer(Map.of("deleteAfter", true))).isTrue();
        assertThat(SftpAction.GET.changesServer(Map.of("deleteAfter", "true"))).isTrue();
        assertThat(SftpAction.GET.changesServer(Map.of("deleteAfter", false))).isFalse();
    }

    @Test
    void theResultBoundCountsOnlyWhatTheCallEchoes() {
        String p100 = "p".repeat(100);
        assertThat(SftpAction.MOVE.longestWriteResult(Map.of("source", "a".repeat(10), "target", "b".repeat(30))))
                .isEqualTo(30);
        assertThat(SftpAction.MOVE.longestWriteResult(Map.of("source", "a".repeat(50), "target", "b".repeat(30))))
                .isEqualTo(50);
        assertThat(SftpAction.MKDIR.longestWriteResult(Map.of("path", p100, "permissions", "7".repeat(9000))))
                .isEqualTo(100);
        assertThat(SftpAction.DELETE.longestWriteResult(Map.of("path", p100))).isEqualTo(100);
        assertThat(SftpAction.GET.longestWriteResult(Map.of("path", p100))).isEqualTo(130);
        assertThat(SftpAction.PUT.longestWriteResult(Map.of("path", p100, "content", "text")))
                .isEqualTo(100);
        assertThat(SftpAction.PUT.longestWriteResult(Map.of("path", p100 + "/")))
                .isEqualTo(101);
        assertThat(SftpAction.PUT.longestWriteResult(Map.of(
                        "path",
                        p100 + "/",
                        "content",
                        org.operaton.bpm.engine.variable.Variables.fileValue("report.csv")
                                .file(new byte[] {1})
                                .create())))
                .isEqualTo(101 + "report.csv".length());
        assertThat(SftpAction.LIST.longestWriteResult(Map.of("path", p100))).isZero();
    }
}
