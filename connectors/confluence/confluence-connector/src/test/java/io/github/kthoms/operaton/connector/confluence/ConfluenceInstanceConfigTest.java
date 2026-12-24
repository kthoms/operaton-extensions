/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.confluence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class ConfluenceInstanceConfigTest {

    private static ConfluenceInstanceConfig cloud() {
        ConfluenceInstanceConfig config = new ConfluenceInstanceConfig();
        config.setDeployment("cloud");
        config.setBaseUrl("https://acme.atlassian.net");
        config.setEmail("bot@acme.example");
        config.setApiToken("secret-api-token");
        return config;
    }

    private static ConfluenceInstanceConfig dataCenter() {
        ConfluenceInstanceConfig config = new ConfluenceInstanceConfig();
        config.setDeployment("data-center");
        config.setBaseUrl("https://confluence.acme.example/confluence");
        config.setPersonalAccessToken("secret-pat");
        return config;
    }

    static Stream<Arguments> invalid() {
        return Stream.of(
                Arguments.of(
                        "control character in the api token",
                        cloud(),
                        (Consumer<ConfluenceInstanceConfig>) c -> c.setApiToken("abc\ndef"),
                        "api-token contains a control character or line break"),
                Arguments.of(
                        "control character in the email",
                        cloud(),
                        (Consumer<ConfluenceInstanceConfig>) c -> c.setEmail("bot\u0000@acme.example"),
                        "email contains a control character or line break"),
                Arguments.of(
                        "colon in the email",
                        cloud(),
                        (Consumer<ConfluenceInstanceConfig>) c -> c.setEmail("bot:x@acme.example"),
                        "email must not contain ':'"),
                Arguments.of(
                        "control character in the personal access token",
                        dataCenter(),
                        (Consumer<ConfluenceInstanceConfig>) c -> c.setPersonalAccessToken("abc\tdef\u007f"),
                        "personal-access-token contains a control character or line break"),
                Arguments.of(
                        "no deployment",
                        cloud(),
                        (Consumer<ConfluenceInstanceConfig>) c -> c.setDeployment(null),
                        "deployment is required"),
                Arguments.of(
                        "unknown deployment",
                        cloud(),
                        (Consumer<ConfluenceInstanceConfig>) c -> c.setDeployment("server7"),
                        "Unknown deployment 'server7'"),
                Arguments.of(
                        "no base url",
                        cloud(),
                        (Consumer<ConfluenceInstanceConfig>) c -> c.setBaseUrl(null),
                        "base-url is required"),
                Arguments.of(
                        "relative base url",
                        cloud(),
                        (Consumer<ConfluenceInstanceConfig>) c -> c.setBaseUrl("acme.atlassian.net"),
                        "absolute http(s) URL"),
                Arguments.of(
                        "base url with query",
                        cloud(),
                        (Consumer<ConfluenceInstanceConfig>) c -> c.setBaseUrl("https://acme.atlassian.net?x=1"),
                        "without user info, query or fragment"),
                Arguments.of(
                        "base url with user info",
                        cloud(),
                        (Consumer<ConfluenceInstanceConfig>) c -> c.setBaseUrl("https://u:p@acme.atlassian.net"),
                        "without user info, query or fragment"),
                Arguments.of(
                        "plain http to a remote host",
                        cloud(),
                        (Consumer<ConfluenceInstanceConfig>) c -> c.setBaseUrl("http://acme.atlassian.net"),
                        "must use https"),
                Arguments.of(
                        "ftp",
                        cloud(),
                        (Consumer<ConfluenceInstanceConfig>) c -> c.setBaseUrl("ftp://acme.atlassian.net"),
                        "must use https"),
                Arguments.of(
                        "cloud without email",
                        cloud(),
                        (Consumer<ConfluenceInstanceConfig>) c -> c.setEmail(null),
                        "email is required for deployment cloud"),
                Arguments.of(
                        "cloud without api token",
                        cloud(),
                        (Consumer<ConfluenceInstanceConfig>) c -> c.setApiToken(null),
                        "api-token is required for deployment cloud"),
                Arguments.of(
                        "cloud with a PAT",
                        cloud(),
                        (Consumer<ConfluenceInstanceConfig>) c -> c.setPersonalAccessToken("x"),
                        "personal-access-token is not used by deployment cloud"),
                Arguments.of(
                        "data center without a PAT",
                        dataCenter(),
                        (Consumer<ConfluenceInstanceConfig>) c -> c.setPersonalAccessToken(null),
                        "personal-access-token is required for deployment data-center"),
                Arguments.of(
                        "data center with an email",
                        dataCenter(),
                        (Consumer<ConfluenceInstanceConfig>) c -> c.setEmail("a@b.c"),
                        "email is not used by deployment data-center"),
                Arguments.of(
                        "data center with an api token",
                        dataCenter(),
                        (Consumer<ConfluenceInstanceConfig>) c -> c.setApiToken("x"),
                        "api-token is not used by deployment data-center"),
                Arguments.of(
                        "zero connect timeout",
                        cloud(),
                        (Consumer<ConfluenceInstanceConfig>) c -> c.setConnectTimeout(Duration.ZERO),
                        "connect-timeout must be a positive duration"),
                Arguments.of(
                        "negative request timeout",
                        cloud(),
                        (Consumer<ConfluenceInstanceConfig>) c -> c.setRequestTimeout(Duration.ofSeconds(-1)),
                        "request-timeout must be a positive duration"),
                Arguments.of(
                        "too many retries",
                        cloud(),
                        (Consumer<ConfluenceInstanceConfig>) c -> c.setMaxRetries(11),
                        "max-retries must be between 0 and 10"),
                Arguments.of(
                        "negative retries",
                        cloud(),
                        (Consumer<ConfluenceInstanceConfig>) c -> c.setMaxRetries(-1),
                        "max-retries must be between 0 and 10"),
                Arguments.of(
                        "negative retry wait",
                        cloud(),
                        (Consumer<ConfluenceInstanceConfig>) c -> c.setMaxRetryWait(Duration.ofSeconds(-1)),
                        "max-retry-wait must be a non-negative duration"),
                Arguments.of(
                        "a long retry wait",
                        cloud(),
                        (Consumer<ConfluenceInstanceConfig>) c -> c.setMaxRetryWait(Duration.ofMinutes(5)),
                        "max-retry-wait must not exceed PT4M"),
                Arguments.of(
                        "a long request timeout",
                        cloud(),
                        (Consumer<ConfluenceInstanceConfig>) c -> c.setRequestTimeout(Duration.ofMinutes(5)),
                        "request-timeout must not exceed PT4M"),
                Arguments.of(
                        "a long operation timeout",
                        cloud(),
                        (Consumer<ConfluenceInstanceConfig>) c -> c.setMaxCallDuration(Duration.ofMinutes(5)),
                        "max-call-duration must not exceed PT4M"),
                Arguments.of(
                        "a long connect timeout",
                        cloud(),
                        (Consumer<ConfluenceInstanceConfig>) c -> c.setConnectTimeout(Duration.ofMinutes(5)),
                        "connect-timeout must not exceed PT4M"),
                Arguments.of(
                        "a long retry delay",
                        cloud(),
                        (Consumer<ConfluenceInstanceConfig>) c -> c.setRetryDelay(Duration.ofMinutes(5)),
                        "retry-delay must not exceed PT4M"),
                Arguments.of(
                        "a huge request timeout",
                        cloud(),
                        (Consumer<ConfluenceInstanceConfig>)
                                c -> c.setRequestTimeout(Duration.ofSeconds(Long.MAX_VALUE)),
                        "request-timeout must not exceed PT4M"),
                Arguments.of(
                        "a huge retry wait",
                        cloud(),
                        (Consumer<ConfluenceInstanceConfig>)
                                c -> c.setMaxRetryWait(Duration.ofSeconds(Long.MAX_VALUE, 999_999_999)),
                        "max-retry-wait must not exceed PT4M"),
                Arguments.of(
                        "a huge operation timeout",
                        cloud(),
                        (Consumer<ConfluenceInstanceConfig>)
                                c -> c.setMaxCallDuration(Duration.ofDays(Long.MAX_VALUE / 86_400)),
                        "max-call-duration must not exceed PT4M"),
                Arguments.of(
                        "no operation timeout",
                        cloud(),
                        (Consumer<ConfluenceInstanceConfig>) c -> c.setMaxCallDuration(null),
                        "max-call-duration must be a positive duration"),
                Arguments.of(
                        "zero operation timeout",
                        cloud(),
                        (Consumer<ConfluenceInstanceConfig>) c -> c.setMaxCallDuration(Duration.ZERO),
                        "max-call-duration must be a positive duration"),
                Arguments.of(
                        "negative retry delay",
                        cloud(),
                        (Consumer<ConfluenceInstanceConfig>) c -> c.setRetryDelay(Duration.ofSeconds(-1)),
                        "retry-delay must be a non-negative duration"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalid")
    void anInvalidConfigurationFailsAtStartupNamingTheInstanceAndTheProblem(
            String name, ConfluenceInstanceConfig config, Consumer<ConfluenceInstanceConfig> breakIt, String problem) {
        breakIt.accept(config);

        assertThatThrownBy(() -> new ConfluenceInstanceRegistry(Map.of("acme", config), null))
                .isInstanceOf(ConfluenceException.class)
                .hasMessageStartingWith("Confluence instance 'acme': ")
                .hasMessageContaining(problem);
    }

    @Test
    void validConfigurationsPass() {
        ConfluenceInstanceRegistry registry =
                new ConfluenceInstanceRegistry(Map.of("cloud", cloud(), "dc", dataCenter()), "dc");

        assertThat(registry.names()).containsExactlyInAnyOrder("cloud", "dc");
        assertThat(registry.instance(null).name()).isEqualTo("dc");
    }

    @Test
    void httpIsAcceptedForLoopbackHostsOnly() {
        for (String url : new String[] {"http://localhost:8080", "http://127.0.0.1:8080", "http://[::1]:8080"}) {
            ConfluenceInstanceConfig config = cloud();
            config.setBaseUrl(url);
            assertThat(new ConfluenceInstanceRegistry(Map.of("a", config), null).names())
                    .containsExactly("a");
        }
    }

    @Test
    void maxCallDurationMustCoverOneRequestTimeout() {
        ConfluenceInstanceConfig config = cloud();
        config.setRequestTimeout(Duration.ofSeconds(20));
        config.setMaxCallDuration(Duration.ofSeconds(19));
        assertThatThrownBy(() -> new ConfluenceInstanceRegistry(Map.of("a", config), null))
                .hasMessageContaining("max-call-duration must be at least request-timeout");
        config.setMaxCallDuration(Duration.ofSeconds(20));
        assertThat(new ConfluenceInstanceRegistry(Map.of("a", config), null).names())
                .containsExactly("a");
    }

    @Test
    @SuppressWarnings("deprecation")
    void theFormerNameOperationTimeoutStillWorksAsADeprecatedAlias() {
        ConfluenceInstanceConfig config = cloud();
        config.setOperationTimeout(Duration.ofSeconds(90));
        assertThat(config.getMaxCallDuration()).isEqualTo(Duration.ofSeconds(90));
        assertThat(config.getOperationTimeout()).isEqualTo(Duration.ofSeconds(90));
        assertThat(config.copy().getMaxCallDuration()).isEqualTo(Duration.ofSeconds(90));

        ch.qos.logback.classic.Logger logger =
                (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(ConfluenceInstanceConfig.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            assertThat(new ConfluenceInstanceRegistry(Map.of("acme", config), null).names())
                    .containsExactly("acme");
        } finally {
            logger.detachAppender(appender);
        }
        assertThat(appender.list).anySatisfy(event -> {
            assertThat(event.getLevel()).isEqualTo(ch.qos.logback.classic.Level.WARN);
            assertThat(event.getFormattedMessage())
                    .contains("Confluence instance 'acme'")
                    .contains("operation-timeout is deprecated");
        });
    }

    @Test
    @SuppressWarnings("deprecation")
    void settingBothNamesFailsTheStartNamingTheInstance() {
        ConfluenceInstanceConfig config = cloud();
        config.setOperationTimeout(Duration.ofSeconds(90));
        config.setMaxCallDuration(Duration.ofSeconds(90));
        assertThatThrownBy(() -> new ConfluenceInstanceRegistry(Map.of("acme", config), null))
                .hasMessageContaining("Confluence instance 'acme'")
                .hasMessageContaining("both operation-timeout")
                .hasMessageContaining("max-call-duration");
    }

    @Test
    void theDefaultsAndTheLimitsAreAccepted() {
        ConfluenceInstanceConfig config = cloud();
        assertThat(config.getMaxCallDuration()).isEqualTo(Duration.ofMinutes(3));
        config.setRequestTimeout(Duration.ofMinutes(4));
        config.setMaxCallDuration(Duration.ofMinutes(4));
        config.setMaxRetryWait(Duration.ofMinutes(4));
        config.setMaxRetries(10);

        assertThat(new ConfluenceInstanceRegistry(Map.of("a", config), null).names())
                .containsExactly("a");
    }

    @Test
    void changingTheBeanAfterTheRegistryWasBuiltHasNoEffect() {
        ConfluenceInstanceConfig config = cloud();
        ConfluenceInstanceRegistry registry = new ConfluenceInstanceRegistry(Map.of("a", config), null);

        config.setEmail(null);
        config.setBaseUrl("http://remote.example");

        assertThat(registry.instance("a").webUrl("/spaces/DOC/pages/1"))
                .isEqualTo("https://acme.atlassian.net/wiki/spaces/DOC/pages/1");
    }

    @Test
    void trailingSlashesOfTheBaseUrlAreRemoved() {
        ConfluenceInstanceConfig config = cloud();
        config.setBaseUrl("https://acme.atlassian.net//");

        assertThat(config.getBaseUrl()).isEqualTo("https://acme.atlassian.net");
    }

    @Test
    void secretsDoNotAppearInToStringOrInTheValidationMessage() {
        ConfluenceInstanceConfig config = cloud();

        assertThat(config.toString()).doesNotContain("secret-api-token").doesNotContain("bot@acme.example");
        config.setBaseUrl("https://u:secret-api-token@acme.atlassian.net");
        assertThatThrownBy(() -> new ConfluenceInstanceRegistry(Map.of("acme", config), null))
                .hasMessageNotContaining("secret-api-token");
        assertThat(dataCenter().toString()).doesNotContain("secret-pat");
    }

    @Test
    void registryRejectsEmptyAndUnknownDefaults() {
        assertThatThrownBy(() -> new ConfluenceInstanceRegistry(Map.of(), null))
                .hasMessageContaining("No Confluence instance configured");
        assertThatThrownBy(() -> new ConfluenceInstanceRegistry(Map.of("a", cloud()), "b"))
                .hasMessageContaining("The default Confluence instance 'b' is not configured");
    }

    @Test
    void withSeveralInstancesAndNoDefaultACallMustNameOne() {
        ConfluenceInstanceRegistry registry =
                new ConfluenceInstanceRegistry(Map.of("a", cloud(), "b", dataCenter()), null);

        assertThatThrownBy(() -> registry.instance(null)).hasMessageContaining("No 'instance' given");
        assertThatThrownBy(() -> registry.instance("c")).hasMessageContaining("Unknown Confluence instance 'c'");
    }

    @Test
    void theInstanceNameFromProcessDataIsBoundedInTheMessage() {
        ConfluenceInstanceRegistry registry =
                new ConfluenceInstanceRegistry(Map.of("a", cloud(), "b", dataCenter()), null);
        String hostile = "x".repeat(5000) + "\nforged";

        assertThatThrownBy(() -> registry.instance(hostile))
                .hasMessageContaining("Unknown Confluence instance '" + "x".repeat(64) + "... (5007 characters)'")
                .satisfies(e -> assertThat(e.getMessage()).hasSizeLessThan(300).doesNotContain("\n"));
        assertThatThrownBy(() -> registry.instance("a\nb")).hasMessageContaining("Unknown Confluence instance 'a?b'");
    }
}
