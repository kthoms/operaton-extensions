/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav.internal;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.webdav.WebdavConnectorException;
import java.io.IOException;
import java.io.InputStream;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.Test;

class RedactedCauseTest {

    @Test
    void keepsTheClassesAndStacksOfTheWholeChainButNoMessage() {
        Throwable root = new IllegalStateException("secret root https://u:p@host");
        Throwable top = new IOException("secret top", new RuntimeException("secret mid", root));

        RedactedCause redacted = new RedactedCause(top);

        assertThat(redacted.getMessage()).isEqualTo("java.io.IOException");
        assertThat(redacted.getCause().getMessage()).isEqualTo("java.lang.RuntimeException");
        assertThat(redacted.getCause().getCause().getMessage()).isEqualTo("java.lang.IllegalStateException");
        assertThat(redacted.getCause().getCause().getCause()).isNull();
        assertThat(redacted.getCause().getCause().getStackTrace()).isEqualTo(root.getStackTrace());
    }

    @Test
    void aCauseCycleEndsInsteadOfLooping() {
        Exception a = new Exception("a");
        Exception b = new Exception("b", a);
        a.initCause(b);

        assertThat(new RedactedCause(a)).isNotNull();
    }

    @Test
    void anUnreadableUploadStreamIsChainedWithoutItsMessage() {
        InputStream broken = new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("SECRET-STREAM-MESSAGE");
            }
        };

        Assertions.assertThatThrownBy(() -> WebdavContent.of("webdav-put", broken, 100))
                .isInstanceOf(WebdavConnectorException.class)
                .satisfies(e -> {
                    assertThat(e.getCause()).isInstanceOf(RedactedCause.class);
                    assertThat(e.getCause().getMessage()).isEqualTo("java.io.IOException");
                    for (Throwable t = e; t != null; t = t.getCause()) {
                        assertThat(String.valueOf(t.getMessage())).doesNotContain("SECRET");
                    }
                });
    }
}
