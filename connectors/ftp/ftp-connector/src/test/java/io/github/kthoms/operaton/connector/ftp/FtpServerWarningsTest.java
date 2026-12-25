/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ftp;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/** A server entry that weakens the connection says so at startup, and a secure one stays quiet. */
class FtpServerWarningsTest {

    private final Logger logger = (Logger) LoggerFactory.getLogger(FtpServer.class);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

    @BeforeEach
    void capture() {
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void release() {
        logger.detachAppender(appender);
    }

    private static FtpServerConfig config() {
        FtpServerConfig config = new FtpServerConfig();
        config.setHost("ftp.example.org");
        config.setUsername("orders");
        config.setPassword("s3cret-pw-1");
        return config;
    }

    private List<String> warnings() {
        return appender.list.stream()
                .filter(e -> e.getLevel() == Level.WARN)
                .map(ILoggingEvent::getFormattedMessage)
                .toList();
    }

    @Test
    void clearTextFtpIsWarnedAbout() {
        FtpServerConfig config = config();
        config.setSecurity(FtpServerConfig.Security.NONE);
        config.setAllowPlainFtp(true);
        new FtpServer("plain", config);
        assertThat(warnings())
                .containsExactly("FTP server 'plain': clear-text FTP (allow-plain-ftp): the password and the files "
                        + "travel unencrypted");
    }

    @Test
    void switchingHostNameVerificationOffIsWarnedAbout() {
        FtpServerConfig config = config();
        config.setVerifyHostname(false);
        new FtpServer("lax", config);
        assertThat(warnings())
                .singleElement()
                .asString()
                .contains("FTP server 'lax': verify-hostname is off")
                .contains("any certificate the trust store accepts is accepted for any host");
    }

    @Test
    void theSecureDefaultsAreQuietAndNoWarningHoldsTheSecret() {
        new FtpServer("secure", config());
        assertThat(warnings()).isEmpty();
        FtpServerConfig lax = config();
        lax.setVerifyHostname(false);
        new FtpServer("lax", lax);
        assertThat(appender.list).extracting(ILoggingEvent::getFormattedMessage).noneMatch(m -> m.contains("s3cret"));
    }
}
