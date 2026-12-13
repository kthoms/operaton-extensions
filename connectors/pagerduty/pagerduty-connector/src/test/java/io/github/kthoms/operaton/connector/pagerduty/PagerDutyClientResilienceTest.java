/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pagerduty;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The wait and time bounds of the client: backoff cap, Retry-After forms, max-retry-wait and max-call-duration. */
class PagerDutyClientResilienceTest {

    private static final Map<String, Object> RESOLVE = Map.of("operation", "resolve", "dedupKey", "incident-7");
    private static WireMockServer wireMock;

    /** A clock that only moves when the sleeper "sleeps", so no test waits for real. */
    static final class SteppingClock extends Clock {
        private Instant now = Instant.parse("2026-01-01T00:00:00Z");

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private final SteppingClock clock = new SteppingClock();
    private final List<Duration> waits = new ArrayList<>();
    private final Sleeper sleeper = duration -> {
        waits.add(duration);
        clock.advance(duration);
    };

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
    void reset() {
        wireMock.resetAll();
    }

    private static PagerDutyConfig config() {
        PagerDutyConfig config = new PagerDutyConfig();
        config.setRoutingKey("abc123def456ghi789jkl012mno345pq");
        config.setBaseUrl("http://localhost:" + wireMock.port());
        return config;
    }

    private PagerDutyClient client(PagerDutyConfig config) {
        config.validate();
        return new PagerDutyClient(config, sleeper, clock);
    }

    private static void stub(int status, String retryAfter) {
        var response = aResponse().withStatus(status).withBody("{\"message\":\"busy\"}");
        if (retryAfter != null) {
            response.withHeader("Retry-After", retryAfter);
        }
        wireMock.stubFor(post(urlEqualTo("/v2/enqueue")).willReturn(response));
    }

    @Test
    void theBackoffDoublesPerAttemptAndIsCappedAtMaxRetryWait() {
        PagerDutyConfig config = config();
        config.setRetryDelay(Duration.ofSeconds(1));
        config.setMaxRetryWait(Duration.ofSeconds(5));
        PagerDutyClient client = client(config);

        assertThat(client.backoff(1)).isEqualTo(Duration.ofSeconds(1));
        assertThat(client.backoff(2)).isEqualTo(Duration.ofSeconds(2));
        assertThat(client.backoff(3)).isEqualTo(Duration.ofSeconds(4));
        assertThat(client.backoff(4)).isEqualTo(Duration.ofSeconds(5));
        assertThat(client.backoff(200)).isEqualTo(Duration.ofSeconds(5));
    }

    @Test
    void theRetriesWaitTheBackoffWhenThereIsNoRetryAfter() {
        stub(503, null);
        PagerDutyConfig config = config();
        config.setMaxRetries(3);
        config.setRetryDelay(Duration.ofSeconds(1));
        config.setMaxRetryWait(Duration.ofSeconds(3));

        assertThatThrownBy(() -> client(config).execute(RESOLVE, null))
                .isInstanceOf(PagerDutyApiException.class)
                .hasMessageContaining("HTTP 503")
                .hasMessageContaining("(retryable)");

        assertThat(waits).containsExactly(Duration.ofSeconds(1), Duration.ofSeconds(2), Duration.ofSeconds(3));
        wireMock.verify(4, postRequestedFor(urlEqualTo("/v2/enqueue")));
    }

    @Test
    void aRetryAfterBeyondMaxRetryWaitFailsAtOnceNamingTheWaitAndTheBound() {
        stub(429, "3600");
        PagerDutyConfig config = config();
        config.setMaxRetryWait(Duration.ofSeconds(60));

        assertThatThrownBy(() -> client(config).execute(RESOLVE, null))
                .isInstanceOf(PagerDutyApiException.class)
                .hasMessageContaining("HTTP 429")
                .hasMessageContaining("PT1H")
                .hasMessageContaining("max-retry-wait PT1M");

        assertThat(waits).isEmpty();
        wireMock.verify(1, postRequestedFor(urlEqualTo("/v2/enqueue")));
    }

    @Test
    void aRetryAfterHttpDateIsHonoured() {
        stub(
                429,
                DateTimeFormatter.RFC_1123_DATE_TIME.format(
                        ZonedDateTime.now(clock).plusSeconds(7)));
        PagerDutyConfig config = config();
        config.setMaxRetries(1);

        assertThatThrownBy(() -> client(config).execute(RESOLVE, null)).isInstanceOf(PagerDutyApiException.class);

        assertThat(waits).containsExactly(Duration.ofSeconds(7));
    }

    @Test
    void anUnparseableRetryAfterFallsBackToTheBackoff() {
        stub(429, "soon");
        PagerDutyConfig config = config();
        config.setMaxRetries(1);
        config.setRetryDelay(Duration.ofSeconds(2));

        assertThatThrownBy(() -> client(config).execute(RESOLVE, null)).isInstanceOf(PagerDutyApiException.class);

        assertThat(waits).containsExactly(Duration.ofSeconds(2));
    }

    @Test
    void aWaitThatWouldPassMaxCallDurationFailsAtOnceNamingTheBoundAndTheJobLock() {
        stub(429, null);
        PagerDutyConfig config = config();
        config.setMaxRetries(5);
        config.setRequestTimeout(Duration.ofSeconds(20));
        config.setMaxCallDuration(Duration.ofSeconds(30));
        config.setRetryDelay(Duration.ofSeconds(12));
        config.setMaxRetryWait(Duration.ofSeconds(60));

        assertThatThrownBy(() -> client(config).execute(RESOLVE, null))
                .isInstanceOf(PagerDutyApiException.class)
                .hasMessageContaining("max-call-duration PT30S")
                .hasMessageContaining("job lock");

        // the first wait (12 s) fits, the second (24 s, at t=12 s) would end at 36 s, after the 30 s deadline
        assertThat(waits).containsExactly(Duration.ofSeconds(12));
        wireMock.verify(2, postRequestedFor(urlEqualTo("/v2/enqueue")));
    }

    @Test
    void aRetryAfterExactlyMaxRetryWaitIsHonoured() {
        stub(429, "60");
        PagerDutyConfig config = config();
        config.setMaxRetries(1);
        config.setMaxRetryWait(Duration.ofSeconds(60));

        assertThatThrownBy(() -> client(config).execute(RESOLVE, null)).isInstanceOf(PagerDutyApiException.class);

        assertThat(waits).containsExactly(Duration.ofSeconds(60));
        wireMock.verify(2, postRequestedFor(urlEqualTo("/v2/enqueue")));
    }

    @Test
    void aRetryAfterOneSecondOverMaxRetryWaitFailsAtOnce() {
        stub(429, "61");
        PagerDutyConfig config = config();
        config.setMaxRetries(3);
        config.setMaxRetryWait(Duration.ofSeconds(60));

        assertThatThrownBy(() -> client(config).execute(RESOLVE, null))
                .isInstanceOf(PagerDutyApiException.class)
                .hasMessageContaining("max-retry-wait PT1M");

        assertThat(waits).isEmpty();
        wireMock.verify(1, postRequestedFor(urlEqualTo("/v2/enqueue")));
    }

    @ParameterizedTest
    @ValueSource(ints = {19, 25, 40})
    void aHugeRetryAfterIsTheLongestWaitAndFailsWithoutOverflow(int digits) {
        stub(429, "9".repeat(digits));
        PagerDutyConfig config = config();
        config.setMaxRetries(3);
        config.setMaxRetryWait(Duration.ofSeconds(60));

        assertThatThrownBy(() -> client(config).execute(RESOLVE, null))
                .isInstanceOf(PagerDutyApiException.class)
                .hasMessageContaining("more than max-retry-wait PT1M");

        assertThat(waits).isEmpty();
        wireMock.verify(1, postRequestedFor(urlEqualTo("/v2/enqueue")));
    }

    @Test
    void aRetryAfterDateInThePastMeansNoWait() {
        stub(
                429,
                DateTimeFormatter.RFC_1123_DATE_TIME.format(
                        ZonedDateTime.now(clock).minusSeconds(30)));
        PagerDutyConfig config = config();
        config.setMaxRetries(1);

        assertThatThrownBy(() -> client(config).execute(RESOLVE, null)).isInstanceOf(PagerDutyApiException.class);

        assertThat(waits).containsExactly(Duration.ZERO);
    }

    private static PagerDutyConfig deadlineConfig(Duration retryDelay) {
        PagerDutyConfig config = config();
        config.setMaxRetries(1);
        config.setRequestTimeout(Duration.ofSeconds(20));
        config.setMaxCallDuration(Duration.ofSeconds(30));
        config.setMaxRetryWait(Duration.ofSeconds(60));
        config.setRetryDelay(retryDelay);
        return config;
    }

    @Test
    void aWaitEndingExactlyAtTheDeadlineIsAllowedAndTheNextAttemptFailsAtTheDeadline() {
        stub(503, null);
        PagerDutyConfig config = deadlineConfig(Duration.ofMillis(30_000));

        assertThatThrownBy(() -> client(config).execute(RESOLVE, null))
                .isInstanceOf(PagerDutyException.class)
                .hasMessageContaining("max-call-duration PT30S");

        // the wait was taken (it ends exactly at the deadline); no second request is made after it
        assertThat(waits).containsExactly(Duration.ofSeconds(30));
        wireMock.verify(1, postRequestedFor(urlEqualTo("/v2/enqueue")));
    }

    @Test
    void aWaitEndingOneMillisecondAfterTheDeadlineFailsAtOnce() {
        stub(503, null);
        PagerDutyConfig config = deadlineConfig(Duration.ofMillis(30_001));

        assertThatThrownBy(() -> client(config).execute(RESOLVE, null))
                .isInstanceOf(PagerDutyApiException.class)
                .hasMessageContaining("would exceed max-call-duration PT30S");

        assertThat(waits).isEmpty();
        wireMock.verify(1, postRequestedFor(urlEqualTo("/v2/enqueue")));
    }

    @Test
    void anInterruptedWaitFailsAndRestoresTheInterruptFlag() {
        stub(503, null);
        PagerDutyConfig config = config();
        config.setMaxRetries(2);
        config.validate();
        PagerDutyClient client = new PagerDutyClient(
                config,
                duration -> {
                    throw new InterruptedException("test interrupt");
                },
                clock);

        try {
            assertThatThrownBy(() -> client.execute(RESOLVE, null))
                    .isInstanceOf(PagerDutyException.class)
                    .isNotInstanceOf(PagerDutyApiException.class)
                    .hasMessageContaining("PagerDuty resolve was interrupted while waiting to retry");
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            // clear the flag so it cannot leak into the next test of this thread
            Thread.interrupted();
        }
        wireMock.verify(1, postRequestedFor(urlEqualTo("/v2/enqueue")));
    }
}
