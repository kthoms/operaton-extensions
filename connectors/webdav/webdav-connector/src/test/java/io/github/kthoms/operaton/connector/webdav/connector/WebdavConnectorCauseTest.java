/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav.connector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.webdav.WebdavConnectorException;
import io.github.kthoms.operaton.connector.webdav.internal.RedactedCause;
import io.github.kthoms.operaton.connector.webdav.internal.WebdavAction;
import java.io.IOException;
import org.junit.jupiter.api.Test;

/** A checked exception of an interceptor is wrapped with its class and stack, never with its message. */
class WebdavConnectorCauseTest {

    @Test
    void aCheckedExceptionOfAnInterceptorIsChainedWithoutItsMessage() {
        WebdavConnector connector = new WebdavConnector(WebdavAction.LIST);
        connector.addRequestInterceptor(invocation -> {
            throw new IOException("SECRET-IN-THE-INTERCEPTOR-MESSAGE");
        });
        WebdavRequest request = connector.createRequest();

        assertThatThrownBy(() -> connector.execute(request))
                .isInstanceOf(WebdavConnectorException.class)
                .hasMessage("Connector 'webdav-list' failed (IOException)")
                .satisfies(e -> {
                    assertThat(e.getCause()).isInstanceOf(RedactedCause.class);
                    assertThat(e.getCause().getMessage()).isEqualTo("java.io.IOException");
                    assertThat(e.getCause().getStackTrace()).isNotEmpty();
                    for (Throwable t = e; t != null; t = t.getCause()) {
                        assertThat(String.valueOf(t.getMessage())).doesNotContain("SECRET");
                    }
                });
    }
}
