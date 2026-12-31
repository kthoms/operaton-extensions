/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.vault;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/** The startup WARN for {@code allow-insecure-http} to a host that is not loopback (TEST-5). */
class VaultInsecureHttpWarningTest {

    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private final Logger logger = (Logger) LoggerFactory.getLogger(VaultRegistry.class);

    @BeforeEach
    void capture() {
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void release() {
        logger.detachAppender(logs);
    }

    private static VaultConnectionProperties http(String address) {
        VaultConnectionProperties config = new VaultConnectionProperties();
        config.setAddress(address);
        config.setToken("hvs.valid-token");
        config.setAllowInsecureHttp(true);
        return config;
    }

    @Test
    void warnsForHttpToAHostThatIsNotLoopback() {
        new VaultRegistry(Map.of("remote", http("http://vault.example.org:8200")), null).close();

        assertThat(logs.list).hasSize(1);
        assertThat(logs.list.get(0).getLevel()).isEqualTo(Level.WARN);
        assertThat(logs.list.get(0).getFormattedMessage())
                .isEqualTo("Vault connection 'remote' uses http to a host that is not loopback"
                        + " (allow-insecure-http): tokens and values travel unencrypted")
                .doesNotContain("hvs.valid-token");
    }

    @Test
    void doesNotWarnForLoopbackHttpOrHttps() {
        VaultConnectionProperties secure = http("https://vault.example.org:8200");
        secure.setAllowInsecureHttp(false);
        new VaultRegistry(
                        Map.of(
                                "ipv4", http("http://127.0.0.1:8200"),
                                "name", http("http://localhost:8200"),
                                "ipv6", http("http://[::1]:8200"),
                                "tls", secure),
                        "ipv4")
                .close();

        assertThat(logs.list).isEmpty();
    }
}
