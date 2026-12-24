/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.awseventbridge.StubEventbridge.Reply;
import io.github.kthoms.operaton.connector.awseventbridge.outbound.EventBatch;
import io.github.kthoms.operaton.connector.awseventbridge.outbound.EventEntry;
import io.github.kthoms.operaton.connector.awseventbridge.outbound.Limits;
import io.github.kthoms.operaton.connector.awseventbridge.outbound.ScheduleResult;
import io.github.kthoms.operaton.connector.awseventbridge.outbound.ScheduleSpec;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Every ARN of the connector (target and role of a schedule, a resource of an event, the ARN in the answer of AWS)
 * passes one check: no whitespace and no ISO control character at all, not only whitespace.
 */
class ArnCheckTest {

    private static final String GOOD = "arn:aws:sqs:eu-central-1:123456789012:delivery-checks";

    /** NUL, ESC, DEL, C1 control (NEL), the line breaks, tab, a space and the Unicode line separator. */
    private static final String[] HOSTILE = {
        "arn:aws:sqs:eu:1:q\0", "arn:aws:sqs:eu:1:q\u001b[31m", "arn:aws:sqs:eu:1:q\n", "arn:aws:sqs:eu:1:q\r",
        "arn:aws:sqs:eu:1:q\t", "arn:aws:sqs:eu:1:q\u007f", "arn:aws:sqs:eu:1:q\u0085", "arn:aws:sqs:eu:1:q x",
        "arn:aws:sqs:eu:1:q\u2028", "\0arn:aws:sqs:eu:1:q"
    };

    private static ScheduleSpec spec(String target, String role) {
        return ScheduleSpec.of(
                "n",
                null,
                Instant.now(),
                target,
                role,
                null,
                null,
                ScheduleSpec.AfterCompletion.DELETE,
                Limits.defaults());
    }

    @ParameterizedTest
    @ValueSource(strings = {GOOD, "arn:aws:iam::123456789012:role/path/scheduler-invoke", "arn:aws:s3:::bucket"})
    void aPlainArnIsAccepted(String arn) {
        assertThatCode(() -> spec(arn, arn)).doesNotThrowAnyException();
        assertThatCode(() -> EventBatch.of(List.of(entryWithResource(arn)), Limits.defaults()))
                .doesNotThrowAnyException();
    }

    @Test
    void everyControlCharacterIsRefusedInTheTargetTheRoleAndAResourceWithoutQuotingIt() {
        for (String hostile : HOSTILE) {
            assertThatThrownBy(() -> spec(hostile, GOOD))
                    .as("target %s", escaped(hostile))
                    .hasMessage("the target ARN must be an ARN");
            assertThatThrownBy(() -> spec(GOOD, hostile))
                    .as("role %s", escaped(hostile))
                    .hasMessage("the role ARN must be an ARN");
            assertThatThrownBy(() -> EventBatch.of(List.of(entryWithResource(hostile)), Limits.defaults()))
                    .as("resource %s", escaped(hostile))
                    .isInstanceOf(AwsEventbridgeException.class)
                    .hasMessage("event 0: every resource must be an ARN");
        }
    }

    @Test
    void anArnInTheAnswerOfAwsThatHoldsAControlCharacterIsNotStored() {
        for (String hostile : HOSTILE) {
            try (StubEventbridge stub = new StubEventbridge();
                    LogCapture log = new LogCapture()) {
                String json = hostile.chars()
                        .mapToObj(c -> c < 0x20 || c == 0x7f || c == 0x85 || c == 0x2028
                                ? String.format("\\u%04x", c)
                                : Character.toString(c))
                        .reduce("", String::concat);
                stub.reply(new Reply(200, null, "{\"ScheduleArn\":\"" + json + "\"}"));
                try (AwsEventbridgeRegistry registry = new AwsEventbridgeRegistry(stub.config())) {

                    ScheduleResult result = registry.sender().scheduleNow(spec(GOOD, GOOD));

                    assertThat(result.scheduleArn())
                            .as("answer %s", escaped(hostile))
                            .isNull();
                    assertThat(log.text()).contains("WARN").contains("holds no plain ARN");
                }
            }
        }
    }

    private static EventEntry entryWithResource(String resource) {
        return new EventEntry(null, "s", "t", "{}", List.of(resource), null, null);
    }

    private static String escaped(String text) {
        StringBuilder out = new StringBuilder();
        text.chars().forEach(c -> out.append(c < 0x20 || c >= 0x7f ? String.format("\\u%04x", c) : (char) c));
        return out.toString();
    }
}
