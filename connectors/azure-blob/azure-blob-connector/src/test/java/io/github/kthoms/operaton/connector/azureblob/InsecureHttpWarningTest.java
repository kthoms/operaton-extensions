/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureblob;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/** SEC-3: the opt-in {@code allow-insecure-http} logs a warning when it lets plain http to a non-loopback host through. */
class InsecureHttpWarningTest {

    private static List<ILoggingEvent> logged(Runnable action) {
        Logger logger = (Logger) LoggerFactory.getLogger(AzureBlobStoreConfig.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            action.run();
        } finally {
            logger.detachAppender(appender);
        }
        return appender.list;
    }

    @Test
    void theOptInLogsAWarningForANonLoopbackHost() {
        assertThat(logged(() -> {
                    azure("http://10.0.0.5:10000/a", true).validate("s");
                }))
                .singleElement()
                .satisfies(event -> {
                    assertThat(event.getLevel()).isEqualTo(Level.WARN);
                    assertThat(event.getFormattedMessage())
                            .contains("allow-insecure-http")
                            .contains("clear text");
                });
    }

    @Test
    void loopbackAndHttpsLogNothing() {
        assertThat(logged(() -> {
                    azure("http://127.0.0.1:10000/a", true).validate("s");
                    azure("https://acct.blob.core.windows.net", true).validate("s");
                }))
                .isEmpty();
    }

    private static AzureBlobStoreConfig azure(String endpoint, boolean allowInsecure) {
        AzureBlobStoreConfig config = new AzureBlobStoreConfig();
        config.setAccountName("acct");
        config.setContainer("docs");
        config.setManagedIdentity(true);
        config.setEndpoint(endpoint);
        config.setAllowInsecureHttp(allowInsecure);
        return config;
    }
}
