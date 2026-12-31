/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.rss.operation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.rss.RssConnectorException;
import org.junit.jupiter.api.Test;

/** No {@link IllegalArgumentException} reaches the engine unwrapped, and its message (which can quote a value) is dropped. */
class RssActionGuardTest {

    @Test
    void anIllegalArgumentBecomesAConnectorExceptionWithoutItsMessage() {
        assertThatThrownBy(() -> RssAction.guarded(() -> {
                    throw new IllegalArgumentException("invalid header value: secret-etag-value");
                }))
                .isInstanceOf(RssConnectorException.class)
                .hasMessage("The call failed on an invalid value (IllegalArgumentException)")
                .satisfies(e -> assertThat(e.toString()).doesNotContain("secret-etag-value"))
                .satisfies(e -> assertThat(e.getCause().toString()).doesNotContain("secret-etag-value"));
    }

    @Test
    void aConnectorExceptionAndAResultPassUnchanged() {
        RssConnectorException own = new RssConnectorException("Parameter 'url' is required");
        assertThatThrownBy(() -> RssAction.guarded(() -> {
                    throw own;
                }))
                .isSameAs(own);
        assertThat(RssAction.<String>guarded(() -> "ok")).isEqualTo("ok");
    }
}
