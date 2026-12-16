/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.a2a.server;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.a2a.A2aException;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Derived client ids must be distinct: a shared id would merge two clients' tasks. */
class A2aServerClientIdTest {

    @Test
    void aSharedClientIdFailsLoudly() {
        List<String> ids = List.of("client-0123456789ab", "partner", "client-0123456789ab");
        assertThatThrownBy(() -> A2aServer.requireDistinctClientIds(ids))
                .isInstanceOf(A2aException.class)
                .hasMessageContaining("client-0123456789ab")
                .hasMessageContaining("share their tasks");
    }

    @Test
    void distinctClientIdsPass() {
        assertThatCode(() -> A2aServer.requireDistinctClientIds(List.of("client-0123456789ab", "partner")))
                .doesNotThrowAnyException();
    }
}
