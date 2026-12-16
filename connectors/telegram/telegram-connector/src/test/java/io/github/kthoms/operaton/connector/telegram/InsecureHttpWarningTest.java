/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram;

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
        Logger logger = (Logger) LoggerFactory.getLogger(TelegramBotConfig.class);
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
                    TelegramBotConfig bot = bot("http://bot-api.internal:8081");
                    bot.setAllowInsecureHttp(true);
                    bot.validate("ops");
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
                    bot("http://localhost:8081").validate("ops");
                    TelegramBotConfig https = bot("https://api.telegram.org");
                    https.setAllowInsecureHttp(true);
                    https.validate("ops");
                }))
                .isEmpty();
    }

    private static TelegramBotConfig bot(String baseUrl) {
        TelegramBotConfig bot = new TelegramBotConfig();
        bot.setToken("123456:abc_DEF-ghi");
        bot.setBaseUrl(baseUrl);
        return bot;
    }
}
