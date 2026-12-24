/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.awseventbridge.StubEventbridge.Reply;
import io.github.kthoms.operaton.connector.awseventbridge.outbound.PutEventsAction;
import io.github.kthoms.operaton.connector.awseventbridge.outbound.ScheduleAction;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Exception messages never contain input values or text from AWS: hostile values go in at every parameter and every
 * answer of a hostile server comes back, and no message of the whole cause chain, no suppressed exception and no log
 * line holds them.
 */
class HostileValuesTest {

    private static final String HOSTILE = "HOSTILE-<script>-${jndi}-\u0007-secret";

    private static String chain(Throwable thrown) {
        StringBuilder text = new StringBuilder();
        List<Throwable> seen = new ArrayList<>();
        collect(thrown, text, seen);
        return text.toString();
    }

    private static void collect(Throwable t, StringBuilder text, List<Throwable> seen) {
        if (t == null || seen.contains(t)) {
            return;
        }
        seen.add(t);
        text.append(t.getClass().getName()).append(": ").append(t.getMessage()).append('\n');
        collect(t.getCause(), text, seen);
        for (Throwable suppressed : t.getSuppressed()) {
            collect(suppressed, text, seen);
        }
    }

    @Test
    void everyInputParameterOfPutEventsFailsWithoutItsValue() {
        try (AwsEventbridgeRegistry registry = new AwsEventbridgeRegistry(new AwsEventbridgeConfig());
                LogCapture log = new LogCapture()) {
            List<Map<String, Object>> calls = List.of(
                    Map.of("source", "s", "detailType", "t", "detail", HOSTILE),
                    Map.of("source", "s", "detailType", "t", "detail", "{}", "resources", List.of(HOSTILE)),
                    Map.of("source", "s", "detailType", "t", "detail", "{}", "time", HOSTILE),
                    Map.of("source", "s", "detailType", "t", "detail", "{}", "deliveryMode", HOSTILE),
                    Map.of("source", "s", "detailType", "t", "detail", "{}", HOSTILE, "x"),
                    Map.of(
                            "source",
                            "s",
                            "detailType",
                            "t",
                            "detail",
                            "{}",
                            "deliveryMode",
                            "IMMEDIATE",
                            "entryFailure",
                            HOSTILE),
                    Map.of("source", "s", "detailType", "t", "detail", Map.of(HOSTILE, new Object())),
                    Map.of("source", List.of(HOSTILE), "detailType", "t", "detail", "{}"),
                    Map.of("events", List.of(Map.of(HOSTILE, "x"))),
                    Map.of("events", HOSTILE),
                    Map.of("events", List.of(HOSTILE)));
            for (Map<String, Object> call : calls) {
                assertThatThrownBy(() -> PutEventsAction.execute(registry, call, true))
                        .isInstanceOf(AwsEventbridgeException.class)
                        .satisfies(e ->
                                assertThat(chain(e)).doesNotContain("HOSTILE").doesNotContain("jndi"));
            }
            assertThat(log.text()).doesNotContain("HOSTILE");
        }
    }

    @Test
    void everyInputParameterOfScheduleFailsWithoutItsValue() {
        try (AwsEventbridgeRegistry registry = new AwsEventbridgeRegistry(new AwsEventbridgeConfig())) {
            String arn = "arn:aws:sqs:us-east-1:000000000000:q";
            String at = "2030-01-01T00:00:00Z";
            List<Map<String, Object>> calls = List.of(
                    Map.of("name", HOSTILE, "at", at, "targetArn", arn, "roleArn", arn),
                    Map.of("name", "n", "group", HOSTILE, "at", at, "targetArn", arn, "roleArn", arn),
                    Map.of("name", "n", "at", HOSTILE, "targetArn", arn, "roleArn", arn),
                    Map.of("name", "n", "at", at, "targetArn", HOSTILE, "roleArn", arn),
                    Map.of("name", "n", "at", at, "targetArn", arn, "roleArn", HOSTILE),
                    Map.of("name", "n", "at", at, "targetArn", arn, "roleArn", arn, "input", HOSTILE),
                    Map.of("name", "n", "at", at, "targetArn", arn, "roleArn", arn, "actionAfterCompletion", HOSTILE),
                    Map.of(
                            "name",
                            "n",
                            "at",
                            at,
                            "targetArn",
                            arn,
                            "roleArn",
                            arn,
                            "description",
                            HOSTILE.repeat(100)));
            for (Map<String, Object> call : calls) {
                assertThatThrownBy(() -> ScheduleAction.execute(registry, call, true))
                        .isInstanceOf(AwsEventbridgeException.class)
                        .satisfies(e ->
                                assertThat(chain(e)).doesNotContain("HOSTILE").doesNotContain("jndi"));
            }
        }
    }

    private static void hostileAnswer(String description, Reply reply, boolean expectFailure) {
        try (StubEventbridge stub = new StubEventbridge();
                LogCapture log = new LogCapture()) {
            for (int i = 0; i < 6; i++) {
                // the SDK may retry: every attempt gets the same hostile answer
                stub.reply(reply);
            }
            Map<String, Object> call =
                    Map.of("source", "s", "detailType", "t", "detail", "{}", "deliveryMode", "IMMEDIATE");
            try (AwsEventbridgeRegistry registry = new AwsEventbridgeRegistry(stub.config(), null, null, d -> {})) {
                if (expectFailure) {
                    assertThatThrownBy(() -> PutEventsAction.execute(registry, call, true))
                            .as(description)
                            .satisfies(e -> assertThat(chain(e))
                                    .doesNotContain("HOSTILE")
                                    .doesNotContain("jndi"));
                } else {
                    var outcome = PutEventsAction.execute(registry, call, true);
                    assertThat(outcome.result().confirmationReadable())
                            .as(description)
                            .isFalse();
                }
            }
            assertThat(log.text()).as(description).doesNotContain("HOSTILE");
        }
    }

    @Test
    void hostileAnswersOfTheServerReachNeitherTheMessageNorTheCauseChainNorTheLog() {
        hostileAnswer(
                "hostile error type and message",
                new Reply(
                        400,
                        "HOSTILE-<script>",
                        "{\"__type\":\"HOSTILE-type\",\"message\":\"HOSTILE-message ${jndi:ldap://x}\"}"),
                true);
        hostileAnswer(
                "hostile error code and message of an entry",
                new Reply(
                        200,
                        null,
                        "{\"FailedEntryCount\":1,\"Entries\":[{\"ErrorCode\":\"HOSTILE-code-<b>\",\"ErrorMessage\":\"HOSTILE-text\"}]}"),
                true);
        hostileAnswer(
                "hostile event id",
                new Reply(200, null, "{\"FailedEntryCount\":0,\"Entries\":[{\"EventId\":\"HOSTILE-id-\\u0007\"}]}"),
                false);
        hostileAnswer("a body that is no JSON", new Reply(200, null, "HOSTILE not json at all"), true);
    }
}
