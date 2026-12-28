/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.docusign.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import org.junit.jupiter.api.Test;

/** The message of a failed call, for an IOException and for any other cause alike. */
class DocusignHttpTest {

    @Test
    void aCauseThatIsNoIoExceptionIsCleanedAndCutLikeAnIoException() {
        String hostile = "line one\r\nFAKE LOG LINE\u0000" + "x".repeat(500);

        String other = DocusignHttp.failed(new IllegalStateException(hostile));
        String io = DocusignHttp.failed(new IOException(hostile));

        assertThat(other)
                .startsWith("docusign: the call failed: IllegalStateException ")
                .doesNotContain("\r", "\n", "\u0000", "java.lang.")
                .hasSizeLessThanOrEqualTo("docusign: the call failed: IllegalStateException ".length() + 200);
        assertThat(io.substring(io.indexOf("IOException ") + "IOException ".length()))
                .isEqualTo(
                        other.substring(other.indexOf("IllegalStateException ") + "IllegalStateException ".length()));
    }

    @Test
    void aCauseWithoutMessageNamesItsType() {
        assertThat(DocusignHttp.failed(new UnsupportedOperationException()))
                .isEqualTo("docusign: the call failed: UnsupportedOperationException");
    }
}
