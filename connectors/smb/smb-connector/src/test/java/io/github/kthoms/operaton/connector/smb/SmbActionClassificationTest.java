/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.smb;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.smb.internal.SmbAction;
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
class SmbActionClassificationTest {

    private static final Map<SmbAction, Boolean> CHANGES = new EnumMap<>(SmbAction.class);

    static {
        CHANGES.put(SmbAction.PUT, true);
        CHANGES.put(SmbAction.GET, false);
        CHANGES.put(SmbAction.LIST, false);
        CHANGES.put(SmbAction.MOVE, true);
        CHANGES.put(SmbAction.DELETE, true);
        CHANGES.put(SmbAction.MKDIR, true);
    }

    @Test
    void everyOperationIsClassified() {
        assertThat(CHANGES.keySet()).containsExactlyInAnyOrder(SmbAction.values());
    }

    @ParameterizedTest
    @EnumSource(SmbAction.class)
    void anOperationChangesTheServerExactlyWhenTheTableSaysSo(SmbAction action) {
        assertThat(action.changesServer(Map.of())).as(action.id()).isEqualTo(CHANGES.get(action));
    }

    @Test
    void aDownloadThatDeletesTheFileChangesTheServer() {
        assertThat(SmbAction.GET.changesServer(Map.of("deleteAfter", true))).isTrue();
        assertThat(SmbAction.GET.changesServer(Map.of("deleteAfter", "true"))).isTrue();
        assertThat(SmbAction.GET.changesServer(Map.of("deleteAfter", false))).isFalse();
    }

    @Test
    void theResultBoundCountsOnlyWhatTheCallEchoes() {
        String p100 = "p".repeat(100);
        assertThat(SmbAction.MOVE.longestWriteResult(Map.of("source", "a".repeat(10), "target", "b".repeat(30))))
                .isEqualTo(30);
        assertThat(SmbAction.MOVE.longestWriteResult(Map.of("source", "a".repeat(50), "target", "b".repeat(30))))
                .isEqualTo(50);
        assertThat(SmbAction.MKDIR.longestWriteResult(Map.of("path", p100, "parents", "7".repeat(9000))))
                .isEqualTo(100);
        assertThat(SmbAction.DELETE.longestWriteResult(Map.of("path", p100))).isEqualTo(100);
        assertThat(SmbAction.GET.longestWriteResult(Map.of("path", p100))).isEqualTo(130);
        assertThat(SmbAction.PUT.longestWriteResult(Map.of("path", p100, "content", "text")))
                .isEqualTo(100);
        assertThat(SmbAction.PUT.longestWriteResult(Map.of("path", p100 + "/"))).isEqualTo(100);
        assertThat(SmbAction.PUT.longestWriteResult(Map.of(
                        "path",
                        p100 + "/",
                        "content",
                        org.operaton.bpm.engine.variable.Variables.fileValue("report.csv")
                                .file(new byte[] {1})
                                .create())))
                .isEqualTo(100 + 1 + "report.csv".length());
        // the leading slash is not echoed
        assertThat(SmbAction.DELETE.longestWriteResult(Map.of("path", "/" + p100)))
                .isEqualTo(100);
        assertThat(SmbAction.MKDIR.longestWriteResult(Map.of("path", "\\" + p100 + "\\")))
                .isEqualTo(100);
        assertThat(SmbAction.LIST.longestWriteResult(Map.of("path", p100))).isZero();
    }
}
