/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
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
}
