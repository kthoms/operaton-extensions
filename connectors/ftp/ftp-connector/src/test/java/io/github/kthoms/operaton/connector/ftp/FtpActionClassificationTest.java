/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.ftp.internal.FtpAction;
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
class FtpActionClassificationTest {

    private static final Map<FtpAction, Boolean> CHANGES = new EnumMap<>(FtpAction.class);

    static {
        CHANGES.put(FtpAction.PUT, true);
        CHANGES.put(FtpAction.GET, false);
        CHANGES.put(FtpAction.LIST, false);
        CHANGES.put(FtpAction.MOVE, true);
        CHANGES.put(FtpAction.DELETE, true);
        CHANGES.put(FtpAction.MKDIR, true);
    }

    @Test
    void everyOperationIsClassified() {
        assertThat(CHANGES.keySet()).containsExactlyInAnyOrder(FtpAction.values());
    }

    @ParameterizedTest
    @EnumSource(FtpAction.class)
    void anOperationChangesTheServerExactlyWhenTheTableSaysSo(FtpAction action) {
        assertThat(action.changesServer(Map.of())).as(action.id()).isEqualTo(CHANGES.get(action));
    }

    @Test
    void aDownloadThatDeletesTheFileChangesTheServer() {
        assertThat(FtpAction.GET.changesServer(Map.of("deleteAfter", true))).isTrue();
        assertThat(FtpAction.GET.changesServer(Map.of("deleteAfter", "true"))).isTrue();
        assertThat(FtpAction.GET.changesServer(Map.of("deleteAfter", false))).isFalse();
    }

    @Test
    void theResultBoundCountsOnlyWhatTheCallEchoes() {
        String p100 = "p".repeat(100);
        assertThat(FtpAction.MOVE.longestWriteResult(Map.of("source", "a".repeat(10), "target", "b".repeat(30))))
                .isEqualTo(30);
        assertThat(FtpAction.MOVE.longestWriteResult(Map.of("source", "a".repeat(50), "target", "b".repeat(30))))
                .isEqualTo(50);
        assertThat(FtpAction.MKDIR.longestWriteResult(Map.of("path", p100, "parents", "7".repeat(9000))))
                .isEqualTo(100);
        assertThat(FtpAction.DELETE.longestWriteResult(Map.of("path", p100))).isEqualTo(100);
        assertThat(FtpAction.GET.longestWriteResult(Map.of("path", p100))).isEqualTo(130);
        assertThat(FtpAction.PUT.longestWriteResult(Map.of("path", p100, "content", "text")))
                .isEqualTo(100);
        assertThat(FtpAction.PUT.longestWriteResult(Map.of("path", p100 + "/"))).isEqualTo(101);
        assertThat(FtpAction.PUT.longestWriteResult(Map.of(
                        "path",
                        p100 + "/",
                        "content",
                        org.operaton.bpm.engine.variable.Variables.fileValue("report.csv")
                                .file(new byte[] {1})
                                .create())))
                .isEqualTo(101 + "report.csv".length());
        assertThat(FtpAction.LIST.longestWriteResult(Map.of("path", p100))).isZero();
    }
}
