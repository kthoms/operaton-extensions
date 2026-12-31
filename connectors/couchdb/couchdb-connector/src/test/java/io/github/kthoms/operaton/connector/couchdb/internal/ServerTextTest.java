/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.couchdb.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class ServerTextTest {

    @Test
    void textUpToTheMaximumStaysAndLongerTextIsCutToExactlyTheMaximum() {
        assertThat(ServerText.shorten(null)).isNull();
        assertThat(ServerText.shorten("abc", 3)).isEqualTo("abc");
        assertThat(ServerText.shorten("abcd", 3)).isEqualTo("ab\u2026").hasSize(3);
        assertThat(ServerText.shorten("x".repeat(ServerText.MAX))).hasSize(ServerText.MAX);
        assertThat(ServerText.shorten("x".repeat(ServerText.MAX + 1)))
                .hasSize(ServerText.MAX)
                .endsWith("\u2026");
        assertThat(ServerText.shorten("abcd", 1)).isEqualTo("\u2026");
        assertThatThrownBy(() -> ServerText.shorten("a", 0)).isInstanceOf(IllegalArgumentException.class);
    }
}
