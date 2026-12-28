/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.time.Duration;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;

/** Startup validation of a server: every invalid value stops the engine and names the property, never the value. */
class WebdavServerConfigTest {

    private static WebdavServerConfig valid() {
        WebdavServerConfig config = new WebdavServerConfig();
        config.setBaseUrl("https://cloud.example.org/remote.php/dav/files/alice/");
        config.setUsername("alice");
        config.setPassword("app-password-1234");
        return config;
    }

    private static void rejects(Consumer<WebdavServerConfig> change, String message) {
        WebdavServerConfig config = valid();
        change.accept(config);
        assertThatThrownBy(() -> new WebdavServer("cloud", config))
                .isInstanceOf(WebdavConnectorException.class)
                .hasMessageContaining("WebDAV server 'cloud': ")
                .hasMessageContaining(message)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("app-password-1234"));
    }

    @Test
    void aValidConfigurationIsAccepted() {
        assertThatCode(() -> new WebdavServer("cloud", valid()).close()).doesNotThrowAnyException();
    }

    @Test
    void theDefaultsAreTheDocumentedOnes() {
        WebdavServerConfig config = valid();

        assertThat(config.getConnectTimeout()).isEqualTo(Duration.ofSeconds(10));
        assertThat(config.getRequestTimeout()).isEqualTo(Duration.ofSeconds(60));
        assertThat(config.getMaxCallDuration()).isEqualTo(Duration.ofMinutes(5));
        assertThat(config.getMaxDownloadBytes()).isEqualTo(10L * 1024 * 1024);
        assertThat(config.getMaxUploadBytes()).isEqualTo(10L * 1024 * 1024);
        assertThat(config.getMaxResponseBytes()).isEqualTo(8L * 1024 * 1024);
        assertThat(config.getMaxListEntries()).isEqualTo(10_000);
        assertThat(config.getMaxListDepth()).isEqualTo(5);
        assertThat(config.getMaxXmlDepth()).isEqualTo(32);
        assertThat(config.getMaxRedirects()).isEqualTo(3);
        assertThat(config.isAllowInsecureHttp()).isFalse();
    }

    @Test
    void requiredSettingsAreChecked() {
        rejects(c -> c.setBaseUrl(null), "base-url is required");
        rejects(c -> c.setUsername(null), "set username and password, or bearer-token");
        rejects(c -> c.setPassword(null), "set username and password, or bearer-token");
        rejects(c -> c.setBearerToken("tok"), "mutually exclusive");
        rejects(c -> c.setUsername("a:b"), "username must not contain ':'");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"not a url", "ftp://host/dav/", "/relative/path", "https://", "https://user:secret-pw@host/dav/"
            })
    void anInvalidBaseUrlIsRefusedWithoutEchoingIt(String url) {
        WebdavServerConfig config = valid();
        config.setBaseUrl(url);

        assertThatThrownBy(() -> new WebdavServer("cloud", config))
                .isInstanceOf(WebdavConnectorException.class)
                .hasMessageContaining("base-url")
                .satisfies(e ->
                        assertThat(e.getMessage()).doesNotContain("secret-pw").doesNotContain(url));
    }

    @Test
    void aQueryOrFragmentInTheBaseUrlIsRefused() {
        rejects(c -> c.setBaseUrl("https://host/dav/?a=b"), "must not contain a query or a fragment");
        rejects(c -> c.setBaseUrl("https://host/dav/#top"), "must not contain a query or a fragment");
    }

    @Test
    void aBearerTokenAloneIsEnoughAndOneWithSpacesIsRefused() {
        WebdavServerConfig token = new WebdavServerConfig();
        token.setBaseUrl("https://host/dav/");
        token.setBearerToken("abc.def");
        assertThatCode(() -> new WebdavServer("t", token).close()).doesNotThrowAnyException();

        rejects(
                c -> {
                    c.setUsername(null);
                    c.setPassword(null);
                    c.setBearerToken("two words");
                },
                "bearer-token must not contain spaces");
    }

    @ParameterizedTest
    @CsvSource({
        "http://127.0.0.1:8080/dav/, true",
        "http://127.255.255.254/dav/, true",
        "http://127.0.0.1/dav/, true",
        "http://[::1]:8080/dav/, true",
        "http://127.0.0.1.evil.example/dav/, false",
        "http://127.evil.example/dav/, false",
        "http://127.0.0.256/dav/, false",
        "http://127.0.0/dav/, false",
        "http://localhost:8080/dav/, false",
        "http://128.0.0.1/dav/, false",
        "http://10.0.0.5/dav/, false",
        "https://cloud.example.org/dav/, true"
    })
    void plainHttpIsAcceptedOnlyForALoopbackIpLiteral(String url, boolean accepted) {
        WebdavServerConfig config = valid();
        config.setBaseUrl(url);

        if (accepted) {
            assertThatCode(() -> new WebdavServer("cloud", config).close()).doesNotThrowAnyException();
        } else {
            assertThatThrownBy(() -> new WebdavServer("cloud", config))
                    .isInstanceOf(WebdavConnectorException.class)
                    .hasMessageMatching(".*(plain http.*allow-insecure-http=true|base-url has no host).*");
        }
    }

    @Test
    void plainHttpToAnyHostCanBeAllowedExplicitly() {
        WebdavServerConfig config = valid();
        config.setBaseUrl("http://dav.internal.example/dav/");
        config.setAllowInsecureHttp(true);

        assertThatCode(() -> new WebdavServer("cloud", config).close()).doesNotThrowAnyException();
    }

    @Test
    void plainHttpToANonLoopbackHostWarnsAtStartupWithoutUrlOrCredentials() {
        Logger logger = (Logger) LoggerFactory.getLogger(WebdavServer.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            WebdavServerConfig config = valid();
            config.setBaseUrl("http://dav.internal.example/dav/");
            config.setAllowInsecureHttp(true);
            new WebdavServer("cloud", config).close();
            WebdavServerConfig loopback = valid();
            loopback.setBaseUrl("http://127.0.0.1:8080/dav/");
            new WebdavServer("local", loopback).close();
            WebdavServerConfig secure = valid();
            secure.setBaseUrl("https://dav.internal.example/dav/");
            new WebdavServer("secure", secure).close();

            assertThat(appender.list).hasSize(1);
            ILoggingEvent event = appender.list.get(0);
            assertThat(event.getLevel()).isEqualTo(Level.WARN);
            assertThat(event.getFormattedMessage())
                    .isEqualTo("WebDAV server 'cloud': allow-insecure-http is set, credentials are sent unencrypted "
                            + "over plain http");
        } finally {
            logger.detachAppender(appender);
        }
    }

    @Test
    void timeoutsMustBePositiveAndTheCallDurationAtLeastOneRequest() {
        rejects(c -> c.setConnectTimeout(Duration.ZERO), "connect-timeout must be a positive duration");
        rejects(c -> c.setRequestTimeout(Duration.ofSeconds(-1)), "request-timeout must be a positive duration");
        rejects(c -> c.setMaxCallDuration(null), "max-call-duration must be a positive duration");
        rejects(
                c -> {
                    c.setRequestTimeout(Duration.ofSeconds(30));
                    c.setMaxCallDuration(Duration.ofSeconds(29));
                },
                "max-call-duration must be at least request-timeout");
    }

    @Test
    void theBoundsOfTheLimitsAreInclusive() {
        WebdavServerConfig low = valid();
        low.setMaxDownloadBytes(1);
        low.setMaxUploadBytes(1);
        low.setMaxResponseBytes(1024);
        low.setMaxListEntries(1);
        low.setMaxListDepth(1);
        low.setMaxXmlDepth(WebdavServerConfig.MIN_MAX_XML_DEPTH);
        low.setMaxRedirects(0);
        WebdavServerConfig high = valid();
        high.setMaxDownloadBytes(WebdavServerConfig.MAX_BYTES_CEILING);
        high.setMaxUploadBytes(WebdavServerConfig.MAX_BYTES_CEILING);
        high.setMaxResponseBytes(WebdavServerConfig.MAX_BYTES_CEILING);
        high.setMaxListDepth(WebdavServerConfig.MAX_MAX_LIST_DEPTH);
        high.setMaxXmlDepth(WebdavServerConfig.MAX_MAX_XML_DEPTH);
        high.setMaxRedirects(WebdavServerConfig.MAX_MAX_REDIRECTS);

        assertThatCode(() -> new WebdavServer("low", low).close()).doesNotThrowAnyException();
        assertThatCode(() -> new WebdavServer("high", high).close()).doesNotThrowAnyException();
    }

    @Test
    void oneStepOutsideTheBoundsStopsTheStartup() {
        rejects(c -> c.setMaxDownloadBytes(0), "max-download-bytes must be between 1 and");
        rejects(
                c -> c.setMaxDownloadBytes(WebdavServerConfig.MAX_BYTES_CEILING + 1),
                "max-download-bytes must be between");
        rejects(c -> c.setMaxUploadBytes(0), "max-upload-bytes must be between 1 and");
        rejects(c -> c.setMaxResponseBytes(1023), "max-response-bytes must be between 1024 and");
        rejects(c -> c.setMaxListEntries(0), "max-list-entries must be between 1 and");
        rejects(c -> c.setMaxListDepth(0), "max-list-depth must be between 1 and 32");
        rejects(c -> c.setMaxListDepth(33), "max-list-depth must be between 1 and 32");
        rejects(c -> c.setMaxXmlDepth(7), "max-xml-depth must be between 8 and 256");
        rejects(c -> c.setMaxXmlDepth(257), "max-xml-depth must be between 8 and 256");
        rejects(c -> c.setMaxRedirects(-1), "max-redirects must be between 0 and 10");
        rejects(c -> c.setMaxRedirects(11), "max-redirects must be between 0 and 10");
    }

    @Test
    void theSecretsAreNeverPartOfToStringOrThePublicCopy() {
        WebdavServerConfig config = valid();
        config.setBearerToken(null);
        try (WebdavServer server = new WebdavServer("cloud", config)) {
            assertThat(config.toString()).doesNotContain("app-password-1234").doesNotContain("alice");
            assertThat(server.toString()).doesNotContain("app-password-1234");
            assertThat(server.config().getPassword()).isNull();
            assertThat(server.config().getBearerToken()).isNull();
            assertThat(server.config().getUsername()).isEqualTo("alice");
        }
    }

    @Test
    void aLaterChangeOfTheConfigurationObjectHasNoEffectAndASubclassGetterIsReadOnce() {
        int[] reads = {0};
        WebdavServerConfig config = new WebdavServerConfig() {
            @Override
            public String getPassword() {
                reads[0]++;
                return "from-the-vault";
            }
        };
        config.setBaseUrl("https://host/dav/");
        config.setUsername("alice");
        try (WebdavServer server = new WebdavServer("cloud", config)) {
            config.setBaseUrl("https://other.example/dav/");
            server.config();
            server.open();

            assertThat(reads[0]).isEqualTo(1);
            assertThat(server.config().getBaseUrl()).isEqualTo("https://host/dav/");
        }
    }

    @Test
    void theRegistryNeedsAtLeastOneServerAndAKnownDefault() {
        assertThatThrownBy(() -> new WebdavServerRegistry(Map.of(), null))
                .isInstanceOf(WebdavConnectorException.class)
                .hasMessageContaining("No WebDAV server configured");
        assertThatThrownBy(() -> new WebdavServerRegistry(Map.of("a", valid()), "b"))
                .isInstanceOf(WebdavConnectorException.class)
                .hasMessageContaining("not configured");
        assertThatThrownBy(() -> new WebdavServerRegistry(Map.of("a", valid(), "b", valid()), null).server(null))
                .isInstanceOf(WebdavConnectorException.class)
                .hasMessageContaining("no default server");
    }

    @Test
    void anUnknownServerNameFromTheCallIsNotEchoed() {
        try (WebdavServerRegistry registry = new WebdavServerRegistry(Map.of("a", valid()), null)) {
            assertThatThrownBy(() -> registry.server("SECRET-NAME-FROM-A-VARIABLE"))
                    .isInstanceOf(WebdavConnectorException.class)
                    .hasMessageContaining("configured servers: [a]")
                    .hasMessageNotContaining("SECRET-NAME-FROM-A-VARIABLE");
        }
    }
}
