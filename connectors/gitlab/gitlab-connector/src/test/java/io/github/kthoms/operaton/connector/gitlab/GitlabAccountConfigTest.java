/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gitlab;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/** Configuration is validated when the registry is built: the engine refuses to start on a bad value, naming the property. */
class GitlabAccountConfigTest {

    private static GitlabAccountConfig valid() {
        GitlabAccountConfig config = new GitlabAccountConfig();
        config.setToken(GitlabStub.TOKEN);
        return config;
    }

    private static void rejects(Consumer<GitlabAccountConfig> change, String expectedInMessage) {
        GitlabAccountConfig config = valid();
        change.accept(config);
        assertThatThrownBy(() -> new GitlabAccountRegistry(Map.of("acme", config), null))
                .isInstanceOf(GitlabException.class)
                .hasMessageContaining("GitLab account 'acme'")
                .hasMessageContaining(expectedInMessage)
                .hasMessageNotContaining(GitlabStub.TOKEN);
    }

    @Test
    void defaultsAreGitlabComWithRetriesAndAPipelineWait() {
        GitlabAccountConfig config = valid();
        new GitlabAccountRegistry(Map.of("acme", config), null);

        assertThat(config.getBaseUrl()).isEqualTo("https://gitlab.com");
        assertThat(config.getConnectTimeout()).isEqualTo(Duration.ofSeconds(10));
        assertThat(config.getRequestTimeout()).isEqualTo(Duration.ofSeconds(30));
        assertThat(config.getMaxRetries()).isEqualTo(3);
        assertThat(config.getRetryDelay()).isEqualTo(Duration.ofSeconds(1));
        assertThat(config.getMaxRetryWait()).isEqualTo(Duration.ofSeconds(30));
        assertThat(config.getPollInterval()).isEqualTo(Duration.ofSeconds(5));
        assertThat(config.getMaxPipelineWait()).isEqualTo(Duration.ofMinutes(2));
        assertThat(config.getDefaultProject()).isNull();
    }

    @Test
    void theTokenIsRequired() {
        rejects(c -> c.setToken(null), "no credential configured");
        rejects(c -> c.setToken("  "), "no credential configured");
    }

    @Test
    void theTokenIsNeverPartOfToString() {
        assertThat(valid().toString()).doesNotContain(GitlabStub.TOKEN).contains("***");
    }

    @Test
    void aTokenWithWhitespaceOrControlCharactersIsRefused() {
        rejects(c -> c.setToken("glpat-abc def"), "printable ASCII");
        rejects(c -> c.setToken("glpat-abc\ndef"), "printable ASCII");
    }

    @Test
    void theBaseUrlMustBeHttpsOrLoopbackWithoutCredentialsQueryOrFragment() {
        rejects(c -> c.setBaseUrl(" "), "base-url must not be blank");
        rejects(c -> c.setBaseUrl("http://gitlab.example.com"), "https");
        rejects(c -> c.setBaseUrl("ftp://gitlab.example.com"), "https");
        rejects(c -> c.setBaseUrl("https://user:pw@gitlab.example.com"), "credentials");
        rejects(c -> c.setBaseUrl("https://gitlab.example.com?x=1"), "query");
        rejects(c -> c.setBaseUrl("https://gitlab.example.com#frag"), "fragment");
        rejects(c -> c.setBaseUrl("not a url"), "base-url");
        GitlabAccountConfig loopback = valid();
        loopback.setBaseUrl("http://localhost:8080");
        new GitlabAccountRegistry(Map.of("acme", loopback), null);
        GitlabAccountConfig selfManaged = valid();
        selfManaged.setBaseUrl("https://gitlab.example.com/gitlab");
        new GitlabAccountRegistry(Map.of("acme", selfManaged), null);
    }

    @Test
    void theDefaultProjectIsANumericIdOrAPath() {
        for (String ok : new String[] {"42", "acme/platform", "group/sub.group/my-project_1"}) {
            GitlabAccountConfig config = valid();
            config.setDefaultProject(ok);
            new GitlabAccountRegistry(Map.of("acme", config), null);
        }
        for (String bad :
                new String[] {"acme/../platform", "acme platform", "acme/platform?x", "/acme", "acme//platform"}) {
            rejects(c -> c.setDefaultProject(bad), "default-project");
        }
    }

    @Test
    void timeoutsRetriesAndWaitsAreBounded() {
        rejects(c -> c.setConnectTimeout(Duration.ZERO), "connect-timeout must be a positive duration");
        rejects(c -> c.setRequestTimeout(Duration.ofSeconds(-1)), "request-timeout must be a positive duration");
        rejects(c -> c.setRequestTimeout(Duration.ofMinutes(11)), "request-timeout must not exceed PT10M");
        rejects(c -> c.setRetryDelay(Duration.ZERO), "retry-delay must be a positive duration");
        rejects(c -> c.setMaxRetryWait(Duration.ofSeconds(-1)), "max-retry-wait must not be negative");
        rejects(c -> c.setMaxRetryWait(Duration.ofHours(2)), "max-retry-wait must not exceed PT1H");
        rejects(c -> c.setMaxRetries(-1), "max-retries must be between 0 and 20");
        rejects(c -> c.setMaxRetries(21), "max-retries must be between 0 and 20");
        rejects(c -> c.setPollInterval(Duration.ofMillis(999)), "poll-interval must be between PT1S and PT5M");
        rejects(c -> c.setPollInterval(Duration.ofMinutes(6)), "poll-interval must be between PT1S and PT5M");
        rejects(c -> c.setMaxPipelineWait(Duration.ofSeconds(-1)), "max-pipeline-wait must not be negative");
        rejects(c -> c.setMaxPipelineWait(Duration.ofHours(2)), "max-pipeline-wait must not exceed PT1H");
    }

    @Test
    void theBoundariesThemselvesAreAccepted() {
        GitlabAccountConfig config = valid();
        config.setMaxRetries(0);
        config.setMaxRetries(20);
        config.setPollInterval(Duration.ofSeconds(1));
        config.setMaxPipelineWait(Duration.ZERO);
        new GitlabAccountRegistry(Map.of("acme", config), null);
        config.setPollInterval(Duration.ofMinutes(5));
        config.setMaxPipelineWait(Duration.ofHours(1));
        new GitlabAccountRegistry(Map.of("acme", config), null);
    }

    @Test
    void theRegistryNeedsAnAccountAndAKnownDefault() {
        assertThatThrownBy(() -> new GitlabAccountRegistry(Map.of(), null))
                .isInstanceOf(GitlabException.class)
                .hasMessageContaining("No GitLab account configured");
        assertThatThrownBy(() -> new GitlabAccountRegistry(Map.of("acme", valid()), "other"))
                .hasMessageContaining("default GitLab account 'other' is not configured");
    }

    @Test
    void theStringVariableLimitIsBoundedTo1To4000() {
        for (int bad : new int[] {0, -1, 4001}) {
            assertThatThrownBy(() -> new GitlabAccountRegistry(Map.of("acme", valid()), null, bad))
                    .hasMessageContaining("string-variable-limit must be between 1 and 4000, was " + bad);
        }
        assertThat(new GitlabAccountRegistry(Map.of("acme", valid()), null, 4000).stringVariableLimit())
                .isEqualTo(4000);
        assertThat(new GitlabAccountRegistry(Map.of("acme", valid()), null, 1).stringVariableLimit())
                .isEqualTo(1);
    }

    @Test
    void anAccountIsSelectedByNameOrDefault() {
        GitlabAccountRegistry registry = new GitlabAccountRegistry(Map.of("a", valid(), "b", valid()), "b");
        assertThat(registry.account(null).account()).isEqualTo("b");
        assertThat(registry.account("a").account()).isEqualTo("a");
        assertThatThrownBy(() -> registry.account("c")).hasMessageContaining("Unknown GitLab account");
        GitlabAccountRegistry noDefault = new GitlabAccountRegistry(Map.of("a", valid(), "b", valid()), null);
        assertThatThrownBy(() -> noDefault.account(null)).hasMessageContaining("no default account");
    }

    @Test
    void maxCallDurationIsBoundedByTheRequestTimeoutAndOneHour() {
        rejects(c -> c.setMaxCallDuration(null), "max-call-duration must be at least request-timeout");
        rejects(
                c -> {
                    c.setRequestTimeout(Duration.ofSeconds(20));
                    c.setMaxCallDuration(Duration.ofSeconds(19));
                },
                "max-call-duration must be at least request-timeout");
        rejects(c -> c.setMaxCallDuration(Duration.ofHours(2)), "max-call-duration must not exceed PT1H");
        GitlabAccountConfig boundary = valid();
        boundary.setRequestTimeout(Duration.ofSeconds(20));
        boundary.setMaxCallDuration(Duration.ofSeconds(20));
        new GitlabAccountRegistry(Map.of("acme", boundary), null).close();
        boundary.setMaxCallDuration(Duration.ofHours(1));
        new GitlabAccountRegistry(Map.of("acme", boundary), null).close();
    }

    @Test
    void theDefaultMaxCallDurationIsTwoMinutesAndCapsTheWorstCase() {
        GitlabAccountConfig config = valid();
        assertThat(config.getMaxCallDuration()).isEqualTo(Duration.ofMinutes(2));
        // (3 + 1) x 30s + 3 x 30s = 210s without the cap
        assertThat(config.worstCaseExchange()).isEqualTo(Duration.ofMinutes(2));
        config.setMaxRetries(0);
        assertThat(config.worstCaseExchange()).isEqualTo(Duration.ofSeconds(30));
    }

    @Test
    void plainHttpToAnotherHostNeedsTheExplicitOptInAndIsLoggedAtStartup() {
        rejects(c -> c.setBaseUrl("http://gitlab.internal:8080"), "allow-insecure-http");
        GitlabAccountConfig config = valid();
        config.setBaseUrl("http://gitlab.internal:8080");
        config.setAllowInsecureHttp(true);

        java.util.List<String> warnings = new java.util.ArrayList<>();
        ch.qos.logback.classic.Logger logger =
                (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(GitlabAccountRegistry.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            new GitlabAccountRegistry(Map.of("acme", config), null).close();
        } finally {
            logger.detachAppender(appender);
        }
        appender.list.stream()
                .filter(e -> e.getLevel() == ch.qos.logback.classic.Level.WARN)
                .forEach(e -> warnings.add(e.getFormattedMessage()));
        assertThat(warnings)
                .singleElement()
                .asString()
                .contains("GitLab account 'acme'")
                .contains("allow-insecure-http")
                .contains("unencrypted")
                .doesNotContain(GitlabStub.TOKEN);
    }

    @Test
    void theOptInStillRefusesOtherSchemesAndTheLoopbackCaseLogsNothing() {
        rejects(
                c -> {
                    c.setAllowInsecureHttp(true);
                    c.setBaseUrl("ftp://gitlab.internal");
                },
                "base-url must be an https URL");
        GitlabAccountConfig loopback = valid();
        loopback.setAllowInsecureHttp(true);
        loopback.setBaseUrl("http://localhost:8080");
        assertThat(loopback.usesInsecureHttp()).isFalse();
        GitlabAccountConfig https = valid();
        https.setAllowInsecureHttp(true);
        assertThat(https.usesInsecureHttp()).isFalse();
        assertThat(valid().isAllowInsecureHttp()).isFalse();
    }

    @Test
    void closingTheRegistryStopsItsWatchdogThreadAndIsIdempotent() throws Exception {
        GitlabStub.reset();
        GitlabStub.SERVER.stubFor(com.github.tomakehurst.wiremock.client.WireMock.get(
                        com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo(GitlabStub.API + "/x"))
                .willReturn(com.github.tomakehurst.wiremock.client.WireMock.aResponse()
                        .withStatus(200)
                        .withBody("{}")));
        GitlabAccountRegistry registry = new GitlabAccountRegistry(Map.of("acme", GitlabStub.token()), null);
        long before = watchdogThreads();
        registry.account("acme").get("/x", Map.of()); // starts this registry's watchdog thread
        assertThat(watchdogThreads()).as("the call started a thread").isEqualTo(before + 1);
        assertThat(registry.isClosed()).isFalse();

        registry.close();
        registry.close();

        assertThat(registry.isClosed()).isTrue();
        org.awaitility.Awaitility.await()
                .atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(watchdogThreads()).isEqualTo(before));
        assertThatThrownBy(() -> registry.account("acme").get("/x", Map.of()))
                .isInstanceOf(GitlabException.class)
                .hasMessageContaining("the connector was closed");
    }

    private static long watchdogThreads() {
        return Thread.getAllStackTraces().keySet().stream()
                .filter(t -> t.getName().equals("gitlab-connector-response-watchdog") && t.isAlive())
                .count();
    }

    @Test
    void aRegistryThatFailsToBuildLeavesNoThread() {
        long before = watchdogThreads();
        assertThatThrownBy(() -> new GitlabAccountRegistry(Map.of(), null)).isInstanceOf(GitlabException.class);
        assertThat(watchdogThreads()).isEqualTo(before);
    }
}
