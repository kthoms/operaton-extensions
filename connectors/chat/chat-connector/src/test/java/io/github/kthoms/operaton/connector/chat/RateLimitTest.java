/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static com.github.tomakehurst.wiremock.stubbing.Scenario.STARTED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import java.time.Duration;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** HTTP 429: bounded retry honouring Retry-After, then a loud failure. */
class RateLimitTest {

    @RegisterExtension
    static WireMockExtension wm = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort())
            .build();

    private static final String OK_ANSWER = "{\"ok\":true,\"channel\":\"C0123456789\",\"ts\":\"1700000000.000100\"}";
    private static final String PATH = "/api/chat.postMessage";

    private final List<Duration> waits = new ArrayList<>();

    private ChatClient client(ChatChannelConfig config) {
        return new ChatClient("ops", config, waits::add);
    }

    private static ChatMessage message() {
        return ChatMessage.builder().text("hello").build();
    }

    private static void limitedOnce(String retryAfter) {
        var first = aResponse().withStatus(429);
        if (retryAfter != null) {
            first = first.withHeader("Retry-After", retryAfter);
        }
        wm.stubFor(post(PATH)
                .inScenario("limited")
                .whenScenarioStateIs(STARTED)
                .willReturn(first)
                .willSetStateTo("recovered"));
        wm.stubFor(post(PATH)
                .inScenario("limited")
                .whenScenarioStateIs("recovered")
                .willReturn(okJson(OK_ANSWER)));
    }

    @Test
    void waitsForRetryAfterAndSucceedsOnTheSecondAttempt() {
        limitedOnce("2");

        ChatResult result = client(Channels.slackApi(wm)).send(message());

        assertThat(result.messageId()).isEqualTo("1700000000.000100");
        assertThat(waits).containsExactly(Duration.ofSeconds(2));
        wm.verify(2, postRequestedFor(urlEqualTo(PATH)));
    }

    @Test
    void fractionalRetryAfterIsRoundedUpToMilliseconds() {
        limitedOnce("0.5");

        client(Channels.slackApi(wm)).send(message());

        assertThat(waits).containsExactly(Duration.ofMillis(500));
    }

    @Test
    void anHttpDateRetryAfterIsHonoured() {
        limitedOnce(DateTimeFormatter.RFC_1123_DATE_TIME.format(
                ZonedDateTime.now(ZoneOffset.UTC).plusSeconds(12)));

        client(Channels.slackApi(wm)).send(message());

        assertThat(waits).hasSize(1);
        assertThat(waits.get(0)).isBetween(Duration.ofSeconds(8), Duration.ofSeconds(12));
    }

    @Test
    void failsLoudlyAfterTheConfiguredNumberOfRetries() {
        wm.stubFor(post(PATH).willReturn(aResponse().withStatus(429).withHeader("Retry-After", "1")));
        ChatChannelConfig config = Channels.slackApi(wm);
        config.setMaxRetries(2);

        assertThatThrownBy(() -> client(config).send(message()))
                .isInstanceOf(ChatRateLimitedException.class)
                .hasMessageContaining("still rate limited")
                .hasMessageContaining("after 2 retries")
                .satisfies(e -> {
                    ChatRateLimitedException limited = (ChatRateLimitedException) e;
                    assertThat(limited.getHttpStatus()).isEqualTo(429);
                    assertThat(limited.getRetryAfter()).isEqualTo(Duration.ofSeconds(1));
                });

        assertThat(waits).containsExactly(Duration.ofSeconds(1), Duration.ofSeconds(1));
        wm.verify(3, postRequestedFor(urlEqualTo(PATH)));
    }

    @Test
    void doesNotWaitLongerThanMaxRetryWait() {
        wm.stubFor(post(PATH).willReturn(aResponse().withStatus(429).withHeader("Retry-After", "120")));

        assertThatThrownBy(() -> client(Channels.slackApi(wm)).send(message()))
                .isInstanceOf(ChatRateLimitedException.class)
                .hasMessageContaining("asks to wait PT2M")
                .hasMessageContaining("max-retry-wait PT30S");

        assertThat(waits).isEmpty();
        wm.verify(1, postRequestedFor(urlEqualTo(PATH)));
    }

    @ParameterizedTest(name = "Retry-After {0}s with max-retry-wait 5s: waited out {1}")
    @CsvSource({"4, true", "5, true", "6, false", "60, false"})
    void aWaitAtMaxRetryWaitIsServedAndOneSecondAboveFailsAtOnce(int retryAfter, boolean waitedOut) {
        limitedOnce(Integer.toString(retryAfter));
        ChatChannelConfig config = Channels.slackApi(wm);
        config.setMaxRetryWait(Duration.ofSeconds(5));

        if (waitedOut) {
            assertThat(client(config).send(message()).messageId()).isEqualTo("1700000000.000100");
            assertThat(waits).containsExactly(Duration.ofSeconds(retryAfter));
        } else {
            assertThatThrownBy(() -> client(config).send(message()))
                    .isInstanceOf(ChatRateLimitedException.class)
                    .hasMessageContaining("max-retry-wait PT5S");
            assertThat(waits).isEmpty();
            wm.verify(1, postRequestedFor(urlEqualTo(PATH)));
        }
    }

    @ParameterizedTest(name = "max-call-duration {0}s, request-timeout 5s, Retry-After 6s: {1} wait(s)")
    @CsvSource({"5, 0", "10, 0", "13, 1", "16, 1", "19, 2"})
    void aRetryStartsOnlyWhenItCanFinishInsideMaxCallDuration(int maxCallSeconds, int expectedWaits) {
        wm.stubFor(post(PATH).willReturn(aResponse().withStatus(429).withHeader("Retry-After", "6")));
        ChatChannelConfig config = Channels.slackApi(wm);
        config.setMaxRetries(10);
        config.setMaxCallDuration(Duration.ofSeconds(maxCallSeconds));

        assertThatThrownBy(() -> client(config).send(message()))
                .isInstanceOf(ChatRateLimitedException.class)
                .hasMessageContaining("max-call-duration");

        // each retry adds 6s of waiting and needs one more request-timeout (5s) to be able to finish; the real time of
        // the attempts (a few ms) is why the limits sit two seconds above the sums 11, 17
        assertThat(waits).hasSize(expectedWaits).allMatch(wait -> wait.equals(Duration.ofSeconds(6)));
        wm.verify(expectedWaits + 1, postRequestedFor(urlEqualTo(PATH)));
    }

    @Test
    void retriesCanBeDisabled() {
        wm.stubFor(post(PATH).willReturn(aResponse().withStatus(429).withHeader("Retry-After", "1")));
        ChatChannelConfig config = Channels.slackApi(wm);
        config.setMaxRetries(0);

        assertThatThrownBy(() -> client(config).send(message()))
                .isInstanceOf(ChatRateLimitedException.class)
                .hasMessageContaining("after 0 retries");

        assertThat(waits).isEmpty();
        wm.verify(1, postRequestedFor(urlEqualTo(PATH)));
    }

    @Test
    void usesTheConfiguredDelayWhenThereIsNoRetryAfter() {
        limitedOnce(null);
        ChatChannelConfig config = Channels.slackApi(wm);
        config.setRetryDelay(Duration.ofMillis(250));

        client(config).send(message());

        assertThat(waits).containsExactly(Duration.ofMillis(250));
    }

    @Test
    void anUnparseableRetryAfterFallsBackToTheConfiguredDelay() {
        limitedOnce("soon");
        ChatChannelConfig config = Channels.slackApi(wm);
        config.setRetryDelay(Duration.ofMillis(100));

        client(config).send(message());

        assertThat(waits).containsExactly(Duration.ofMillis(100));
    }

    @Test
    void mattermostRateLimitResetHeaderIsUsedWhenThereIsNoRetryAfter() {
        wm.stubFor(post("/api/v4/posts")
                .inScenario("mm")
                .whenScenarioStateIs(STARTED)
                .willReturn(aResponse().withStatus(429).withHeader("X-RateLimit-Reset", "3"))
                .willSetStateTo("ok"));
        wm.stubFor(
                post("/api/v4/posts")
                        .inScenario("mm")
                        .whenScenarioStateIs("ok")
                        .willReturn(
                                aResponse()
                                        .withStatus(201)
                                        .withBody(
                                                "{\"id\":\"postid00000000000000000001\",\"channel_id\":\"abcdefghij0123456789klmnop\"}")));
        ChatChannelConfig config = Channels.mattermostApi(wm);
        config.setDefaultChannel("abcdefghij0123456789klmnop");

        client(config).send(message());

        assertThat(waits).containsExactly(Duration.ofSeconds(3));
    }

    @Test
    void anInterruptedWaitStopsTheCallAndKeepsTheInterruptFlag() {
        wm.stubFor(post(PATH).willReturn(aResponse().withStatus(429).withHeader("Retry-After", "1")));
        ChatClient interrupted = new ChatClient("ops", Channels.slackApi(wm), duration -> {
            throw new InterruptedException("stop");
        });

        try {
            assertThatThrownBy(() -> interrupted.send(message()))
                    .isInstanceOf(ChatException.class)
                    .hasMessageContaining("Interrupted while waiting to retry");
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }
}
