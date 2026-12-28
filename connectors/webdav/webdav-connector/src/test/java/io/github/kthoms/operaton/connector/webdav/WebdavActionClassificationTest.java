/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.webdav.internal.WebdavAction;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** Which actions change the server, and how long their results can be: the basis of the pre-call refusal. */
class WebdavActionClassificationTest {

    @Test
    void everyActionExceptAListAndAPlainGetChangesTheServer() {
        assertThat(WebdavAction.PUT.changesServer(Map.of())).isTrue();
        assertThat(WebdavAction.MKCOL.changesServer(Map.of())).isTrue();
        assertThat(WebdavAction.MOVE.changesServer(Map.of())).isTrue();
        assertThat(WebdavAction.COPY.changesServer(Map.of())).isTrue();
        assertThat(WebdavAction.DELETE.changesServer(Map.of())).isTrue();
        assertThat(WebdavAction.LIST.changesServer(Map.of())).isFalse();
        assertThat(WebdavAction.GET.changesServer(Map.of())).isFalse();
        assertThat(WebdavAction.GET.changesServer(Map.of("deleteAfter", "false")))
                .isFalse();
        assertThat(WebdavAction.GET.changesServer(Map.of("deleteAfter", true))).isTrue();
        assertThat(WebdavAction.GET.changesServer(Map.of("deleteAfter", "true")))
                .isTrue();
    }

    @Test
    void theLongestResultIsCountedFromWhatTheCallEchoes() {
        assertThat(WebdavAction.MKCOL.longestWriteResult(Map.of("path", "/abc")))
                .isEqualTo(5);
        assertThat(WebdavAction.DELETE.longestWriteResult(Map.of("path", "a".repeat(100))))
                .isEqualTo(101);
        assertThat(WebdavAction.PUT.longestWriteResult(Map.of("path", "/a"))).isEqualTo(128);
        assertThat(WebdavAction.PUT.longestWriteResult(Map.of("path", "a".repeat(300))))
                .isEqualTo(301);
        assertThat(WebdavAction.MOVE.longestWriteResult(Map.of("source", "a".repeat(10), "target", "b".repeat(400))))
                .isEqualTo(401);
        assertThat(WebdavAction.LIST.longestWriteResult(Map.of("path", "a".repeat(5000))))
                .isZero();
    }

    @ParameterizedTest
    @EnumSource(WebdavAction.class)
    void everyActionHasADocumentedConnectorIdAndLooksItUpByThatId(WebdavAction action) {
        assertThat(action.id()).startsWith("webdav-");
        assertThat(WebdavAction.byId(action.id())).isSameAs(action);
        assertThat(action.parameterNames()).contains("server");
    }
}
