/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pagerduty;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.core.read.ListAppender;
import com.github.tomakehurst.wiremock.WireMockServer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/** SEC-2: the routing key reaches PagerDuty in the request body and nowhere else. */
class PagerDutySecretHygieneTest {

    private static final String ROUTING_KEY = "SECRETROUTINGKEY0123456789abcdef";
    private static WireMockServer wireMock;

    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private Logger root;
    private Level previous;

    @BeforeAll
    static void start() {
        wireMock = new WireMockServer(wireMockConfig().dynamicPort());
        wireMock.start();
    }

    @AfterAll
    static void stop() {
        wireMock.stop();
    }

    @BeforeEach
    void capture() {
        wireMock.resetAll();
        root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        previous = root.getLevel();
        root.setLevel(Level.ALL);
        appender.start();
        root.addAppender(appender);
    }

    @AfterEach
    void release() {
        root.detachAppender(appender);
        appender.stop();
        root.setLevel(previous);
    }

    private static PagerDutyConfig config() {
        PagerDutyConfig config = new PagerDutyConfig();
        config.setRoutingKey(ROUTING_KEY);
        config.setBaseUrl("http://localhost:" + wireMock.port());
        config.setMaxRetries(1);
        config.setRetryDelay(Duration.ofMillis(1));
        return config;
    }

    private static void assertNoKey(String text) {
        assertThat(text).doesNotContain(ROUTING_KEY);
    }

    private static void assertNoKey(Throwable failure) {
        for (Throwable t = failure; t != null; t = t.getCause()) {
            assertNoKey(String.valueOf(t.getMessage()));
        }
    }

    private static void assertNoKey(IThrowableProxy proxy) {
        for (IThrowableProxy p = proxy; p != null; p = p.getCause()) {
            assertNoKey(String.valueOf(p.getMessage()));
        }
    }

    @Test
    void anApiFailureMessageAndTheLogsNeverContainTheRoutingKey() {
        wireMock.stubFor(post(urlEqualTo("/v2/enqueue"))
                .willReturn(aResponse()
                        .withStatus(429)
                        .withHeader("Retry-After", "0")
                        .withBody("{\"status\":\"throttle\",\"message\":\"Too many events\"}")));
        PagerDutyRegistry registry = new PagerDutyRegistry(config(), duration -> {});

        assertThatThrownBy(() -> registry.execute(Map.of("operation", "resolve", "dedupKey", "incident-7"), null))
                .isInstanceOf(PagerDutyApiException.class)
                .satisfies(PagerDutySecretHygieneTest::assertNoKey);

        assertThat(appender.list).isNotEmpty();
        List<String> logged = new ArrayList<>();
        for (ILoggingEvent event : appender.list) {
            logged.add(event.getFormattedMessage());
            assertNoKey(event.getFormattedMessage());
            assertNoKey(event.getThrowableProxy());
        }
        assertThat(logged).anyMatch(line -> line.contains("HTTP 429"));
    }

    /** Every log event (there may be none, a 400 is not retried and logs nothing) is free of the key. */
    private void assertNothingLoggedContainsTheKey() {
        for (ILoggingEvent event : appender.list) {
            assertNoKey(event.getFormattedMessage());
            assertNoKey(event.getThrowableProxy());
        }
    }

    @Test
    void aBadRequestMessageAndTheLogsNeverContainTheRoutingKeyEvenWhenTheAnswerEchoesIt() {
        // the 400 answer of PagerDuty names the problem; the connector repeats only the message and errors
        wireMock.stubFor(post(urlEqualTo("/v2/enqueue"))
                .willReturn(aResponse()
                        .withStatus(400)
                        .withBody("{\"status\":\"invalid event\",\"message\":\"Event object is invalid\","
                                + "\"errors\":[\"Length of 'routing_key' is incorrect\"]}")));
        PagerDutyRegistry registry = new PagerDutyRegistry(config(), duration -> {});

        assertThatThrownBy(() -> registry.execute(Map.of("operation", "resolve", "dedupKey", "incident-7"), null))
                .isInstanceOf(PagerDutyApiException.class)
                .hasMessageContaining("HTTP 400")
                .hasMessageContaining("Length of 'routing_key' is incorrect")
                .satisfies(PagerDutySecretHygieneTest::assertNoKey);
        assertNothingLoggedContainsTheKey();
    }

    @Test
    void anUnreadableAcceptedAnswerWarnsWithoutTheRoutingKey() {
        wireMock.stubFor(post(urlEqualTo("/v2/enqueue")).willReturn(aResponse().withStatus(202)));
        PagerDutyRegistry registry = new PagerDutyRegistry(config(), duration -> {});

        Map<String, Object> result = registry.execute(Map.of("operation", "resolve", "dedupKey", "incident-7"), null);

        assertThat(result).containsEntry("status", "success").containsEntry("dedupKey", "incident-7");
        assertThat(appender.list)
                .anyMatch(event -> event.getLevel() == Level.WARN
                        && event.getFormattedMessage().contains("accepted the event (HTTP 202)"));
        assertNothingLoggedContainsTheKey();
        assertNoKey(result.toString());
    }

    @Test
    void aTransportFailureAndTheConfigurationNeverShowTheRoutingKey() {
        PagerDutyConfig config = config();
        config.setBaseUrl("http://localhost:1");
        PagerDutyRegistry registry = new PagerDutyRegistry(config, duration -> {});

        assertThatThrownBy(() -> registry.execute(Map.of("operation", "resolve", "dedupKey", "incident-7"), null))
                .isInstanceOf(PagerDutyException.class)
                .satisfies(PagerDutySecretHygieneTest::assertNoKey);
        assertNoKey(config.toString());
    }

    @Test
    void aRejectedRoutingKeyAsCallInputIsNotEchoedAsAValue() {
        PagerDutyRegistry registry = new PagerDutyRegistry(config(), duration -> {});

        assertThatThrownBy(() -> registry.execute(
                        Map.of("operation", "resolve", "dedupKey", "incident-7", "routingKey", ROUTING_KEY), null))
                .isInstanceOf(PagerDutyException.class)
                .hasMessageContaining("routingKey")
                .satisfies(PagerDutySecretHygieneTest::assertNoKey);
    }
}
