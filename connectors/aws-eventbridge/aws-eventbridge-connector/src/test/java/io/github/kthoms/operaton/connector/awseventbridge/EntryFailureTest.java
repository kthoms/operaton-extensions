/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.kthoms.operaton.connector.awseventbridge.StubEventbridge.Reply;
import io.github.kthoms.operaton.connector.awseventbridge.outbound.AwsDeliveryException;
import io.github.kthoms.operaton.connector.awseventbridge.outbound.EventBatch;
import io.github.kthoms.operaton.connector.awseventbridge.outbound.EventEntry;
import io.github.kthoms.operaton.connector.awseventbridge.outbound.Limits;
import io.github.kthoms.operaton.connector.awseventbridge.outbound.PutEventsAction;
import io.github.kthoms.operaton.connector.awseventbridge.outbound.PutEventsResult;
import io.github.kthoms.operaton.connector.awseventbridge.outbound.Sleeper;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The per-entry failure handling of {@code PutEvents}: the service answers HTTP 200 with failed entries, and the
 * connector sends again only what failed with a retryable code, bounded in attempts and time. The service is a local
 * server of the real wire protocol (LocalStack accepts every entry), the client is the real SDK client.
 */
class EntryFailureTest {

    StubEventbridge stub;
    List<Duration> waits;

    @BeforeEach
    void start() {
        stub = new StubEventbridge();
        waits = new ArrayList<>();
    }

    @AfterEach
    void stop() {
        stub.close();
    }

    private AwsEventbridgeRegistry registry(AwsEventbridgeConfig config) {
        return new AwsEventbridgeRegistry(config, null, null, waits::add);
    }

    private static EventBatch batch(int events) {
        List<EventEntry> entries = new ArrayList<>();
        for (int i = 0; i < events; i++) {
            entries.add(new EventEntry(null, "s", "t" + i, "{\"i\":" + i + "}", List.of(), null, null));
        }
        return EventBatch.of(entries, Limits.defaults());
    }

    @Test
    void onlyTheEntriesThatFailedWithARetryableCodeAreSentAgainAndTheWaitDoubles() throws Exception {
        stub.entries("id-0", "!ThrottlingException", "!InternalFailure")
                .entries("!ThrottlingException", "id-2")
                .entries("id-1");
        try (AwsEventbridgeRegistry registry = registry(stub.config())) {

            PutEventsResult result = registry.sender().putEventsNow(batch(3));

            assertThat(result.failures()).isEmpty();
            assertThat(result.eventIds()).containsExactly("id-0", "id-1", "id-2");
            assertThat(result.attempts()).isEqualTo(3);
            assertThat(stub.requests().get(0).get("Entries")).hasSize(3);
            assertThat(stub.requests().get(1).get("Entries")).hasSize(2);
            assertThat(stub.requests().get(2).get("Entries")).hasSize(1);
            JsonNode last = stub.requests().get(2).get("Entries").get(0);
            assertThat(last.get("DetailType").asText()).isEqualTo("t1");
            assertThat(waits).containsExactly(Duration.ofMillis(200), Duration.ofMillis(400));
        }
    }

    @Test
    void aNonRetryableCodeIsNotSentAgain() {
        stub.entries("id-0", "!MalformedDetail");
        try (AwsEventbridgeRegistry registry = registry(stub.config())) {

            PutEventsResult result = registry.sender().putEventsNow(batch(2));

            assertThat(stub.calls()).isEqualTo(1);
            assertThat(result.failures()).singleElement().satisfies(failure -> {
                assertThat(failure.index()).isEqualTo(1);
                assertThat(failure.errorCode()).isEqualTo("MalformedDetail");
            });
            assertThat(result.eventIds()).containsExactly("id-0", null);
            assertThat(waits).isEmpty();
        }
    }

    @Test
    void theAttemptsAreBoundedAndWhatStillFailsIsReported() {
        AwsEventbridgeConfig config = stub.config();
        config.setMaxEntryAttempts(2);
        stub.entries("!ThrottlingException").entries("!ThrottlingException").entries("never-asked");
        try (AwsEventbridgeRegistry registry = registry(config)) {

            PutEventsResult result = registry.sender().putEventsNow(batch(1));

            assertThat(stub.calls()).isEqualTo(2);
            assertThat(result.attempts()).isEqualTo(2);
            assertThat(result.failures()).hasSize(1);
        }
    }

    @Test
    void theCallDurationBoundsTheRetries() {
        AwsEventbridgeConfig config = stub.config();
        config.setRequestTimeout(Duration.ofSeconds(1));
        config.setApiCallTimeout(Duration.ofSeconds(5));
        config.setEntryRetryBackoff(Duration.ofSeconds(20));
        config.setMaxCallDuration(Duration.ofSeconds(30));
        stub.entries("!InternalFailure").entries("!InternalFailure").entries("!InternalFailure");
        try (AwsEventbridgeRegistry registry = registry(config)) {

            PutEventsResult result = registry.sender().putEventsNow(batch(1));

            // the first wait (20 s) and a full attempt (5 s) fit the 30 s bound, the second wait (40 s) does not
            assertThat(stub.calls()).isEqualTo(2);
            assertThat(waits).containsExactly(Duration.ofSeconds(20));
            assertThat(result.failures()).hasSize(1);
        }
    }

    @Test
    void noAnotherAttemptStartsThatCouldRunPastTheCallDuration() {
        // wait 200 ms + api-call-timeout 5 s = 5.2 s: with max-call-duration exactly that, the time already spent on
        // the first attempt makes the second one exceed it, so it is not started (before: only the wait was counted)
        AwsEventbridgeConfig tight = stub.config();
        tight.setRequestTimeout(Duration.ofSeconds(1));
        tight.setApiCallTimeout(Duration.ofSeconds(5));
        tight.setMaxCallDuration(Duration.ofMillis(5200));
        stub.entries("!ThrottlingException").entries("id-0");
        try (AwsEventbridgeRegistry registry = registry(tight);
                LogCapture log = new LogCapture()) {

            PutEventsResult result = registry.sender().putEventsNow(batch(1));

            assertThat(stub.calls())
                    .as("the second attempt would have run past the bound")
                    .isEqualTo(1);
            assertThat(waits).isEmpty();
            assertThat(result.failures()).hasSize(1);
            assertThat(log.text()).contains("max-call-duration");
        }
    }

    @Test
    void anotherAttemptStartsWhenTheWaitAndAFullApiCallTimeoutFit() {
        AwsEventbridgeConfig roomy = stub.config();
        roomy.setRequestTimeout(Duration.ofSeconds(1));
        roomy.setApiCallTimeout(Duration.ofSeconds(5));
        roomy.setMaxCallDuration(Duration.ofMillis(15_200));
        stub.entries("!ThrottlingException").entries("id-0");
        try (AwsEventbridgeRegistry registry = registry(roomy)) {

            PutEventsResult result = registry.sender().putEventsNow(batch(1));

            assertThat(stub.calls()).isEqualTo(2);
            assertThat(waits).containsExactly(Duration.ofMillis(200));
            assertThat(result.eventIds()).containsExactly("id-0");
        }
    }

    @Test
    void failedEntriesFailTheImmediateCallNamingIndexesAndCodesButNotTheServiceText() {
        stub.entries("id-0", "!MalformedDetail", "!AccessDenied");
        try (AwsEventbridgeRegistry registry = registry(stub.config())) {
            Map<String, Object> parameters = Map.of(
                    "events",
                    List.of(
                            Map.of("source", "s", "detailType", "a", "detail", "{}"),
                            Map.of("source", "s", "detailType", "b", "detail", "{}"),
                            Map.of("source", "s", "detailType", "c", "detail", "{}")),
                    "deliveryMode",
                    "IMMEDIATE");

            assertThatThrownBy(() -> PutEventsAction.execute(registry, parameters, true))
                    .isInstanceOf(AwsDeliveryException.class)
                    .hasMessageContaining("2 of 3 entries were not accepted")
                    .hasMessageContaining("entry 1: MalformedDetail")
                    .hasMessageContaining("entry 2: AccessDenied")
                    .hasMessageContaining("the other 1 were accepted, a retry of the job puts them again")
                    .hasMessageNotContaining("stub says no");
        }
    }

    @Test
    void reportModeReturnsTheFailuresInsteadOfThrowing() {
        stub.entries("!MalformedDetail");
        try (AwsEventbridgeRegistry registry = registry(stub.config())) {

            var outcome = PutEventsAction.execute(
                    registry,
                    Map.of(
                            "source",
                            "s",
                            "detailType",
                            "a",
                            "detail",
                            "{}",
                            "deliveryMode",
                            "IMMEDIATE",
                            "entryFailure",
                            "REPORT"),
                    true);

            assertThat(outcome.result().failures()).hasSize(1);
        }
    }

    @Test
    void aWholeCallErrorNamesStatusCodeAndRequestIdButNotTheServiceText() {
        stub.reply(new Reply(
                400, "ResourceNotFoundException", "{\"message\":\"Event bus secret-bus-77 does not exist\"}"));
        try (AwsEventbridgeRegistry registry = registry(stub.config())) {

            assertThatThrownBy(() -> registry.sender().putEventsNow(batch(1)))
                    .isInstanceOf(AwsDeliveryException.class)
                    .hasMessage(
                            "PutEvents failed: AWS answered HTTP 400 ResourceNotFoundException (request id stub-request-1)");
        }
    }

    @Test
    void anAnswerThatConfirmsWithoutEntriesLeavesTheIdsUnreadableAndDoesNotFail() {
        stub.reply(new Reply(200, null, "{\"FailedEntryCount\":0}"));
        try (AwsEventbridgeRegistry registry = registry(stub.config());
                LogCapture log = new LogCapture()) {

            PutEventsResult result = registry.sender().putEventsNow(batch(2));

            assertThat(result.confirmationReadable()).isFalse();
            assertThat(result.failures()).isEmpty();
            assertThat(result.eventIds()).containsOnlyNulls();
            assertThat(log.text()).contains("WARN").contains("their ids are unknown");
        }
    }

    @Test
    void anAnswerThatReportsFailuresWithoutEntriesFailsBecauseItIsUnknownWhichWereAccepted() {
        stub.reply(new Reply(200, null, "{\"FailedEntryCount\":1,\"Entries\":[]}"));
        try (AwsEventbridgeRegistry registry = registry(stub.config())) {

            assertThatThrownBy(() -> registry.sender().putEventsNow(batch(2)))
                    .isInstanceOf(AwsDeliveryException.class)
                    .hasMessageContaining("unknown which events were accepted");
        }
    }

    @Test
    void anAnswerWithoutAnyResultSaysWhatIsKnownAndThatARetryPutsTheEventsAgain() {
        stub.reply(new Reply(200, null, "{}"));
        try (AwsEventbridgeRegistry registry = registry(stub.config())) {

            assertThatThrownBy(() -> registry.sender().putEventsNow(batch(2)))
                    .isInstanceOf(AwsDeliveryException.class)
                    .hasMessageContaining("did not list one result per event (FailedEntryCount: absent)")
                    .hasMessageContaining("unknown which events were accepted")
                    .hasMessageContaining("a retry of the job puts all of them again")
                    .hasMessageNotContaining("reported failed entries");
        }
    }

    @Test
    void aFailingSecondAttemptCarriesWhatTheFirstOneAccepted() {
        stub.entries("id-0", "!ThrottlingException").reply(new Reply(500, "InternalFailure", "{}"));
        try (AwsEventbridgeRegistry registry = registry(stub.config())) {

            assertThatThrownBy(() -> registry.sender().putEventsNow(batch(2)))
                    .isInstanceOfSatisfying(AwsDeliveryException.class, e -> {
                        assertThat(e.getMessage()).contains("1 of 2 entries were accepted by an earlier attempt");
                        assertThat(e.result().eventIds()).containsExactly("id-0", null);
                    });
        }
    }

    @Test
    void anInterruptedWaitRestoresTheFlagAndFails() {
        stub.entries("!ThrottlingException");
        Sleeper interrupted = duration -> {
            throw new InterruptedException();
        };
        try (AwsEventbridgeRegistry registry = new AwsEventbridgeRegistry(stub.config(), null, null, interrupted)) {

            assertThatThrownBy(() -> registry.sender().putEventsNow(batch(1)))
                    .isInstanceOf(AwsDeliveryException.class)
                    .hasMessageContaining("interrupted");
            assertThat(Thread.interrupted()).isTrue();
        }
    }

    @Test
    void timeAndTraceHeaderReachTheRequestOfTheService() {
        try (StubEventbridge stub = new StubEventbridge();
                AwsEventbridgeRegistry registry = new AwsEventbridgeRegistry(stub.config())) {
            stub.entries("id-0");
            Instant time = Instant.parse("2026-03-01T10:15:30Z");

            io.github.kthoms.operaton.connector.awseventbridge.outbound.PutEventsAction.execute(
                    registry,
                    new LinkedHashMap<>(Map.of(
                            "source",
                            "s",
                            "detailType",
                            "t",
                            "detail",
                            "{}",
                            "time",
                            time.toString(),
                            "traceHeader",
                            "Root=1-67891233-abcdef012345678912345678",
                            "deliveryMode",
                            "IMMEDIATE")),
                    true);

            JsonNode entry = stub.requests().get(0).get("Entries").get(0);
            assertThat(entry.get("TraceHeader").asText()).isEqualTo("Root=1-67891233-abcdef012345678912345678");
            assertThat(entry.get("Time").asDouble()).isEqualTo((double) time.getEpochSecond());
        }
    }
}
