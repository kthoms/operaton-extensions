/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.awseventbridge.StubEventbridge.Reply;
import io.github.kthoms.operaton.connector.awseventbridge.internal.Json;
import io.github.kthoms.operaton.connector.awseventbridge.outbound.PutEventsAction;
import io.github.kthoms.operaton.connector.awseventbridge.outbound.ScheduleAction;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Every place where the connector wraps a library exception keeps it as the cause so that an incident shows the root
 * cause, and the cause is redacted: the complete stack trace text (messages of the whole cause chain included) holds
 * none of the hostile values passed in or sent by the server.
 */
class RedactedCauseTest {

    private static final String HOSTILE = "HOSTILE-<script>-${jndi}-secret";

    record Path(String name, Consumer<Void> run) {
        @Override
        public String toString() {
            return name;
        }
    }

    private static String trace(Throwable thrown) {
        StringWriter text = new StringWriter();
        thrown.printStackTrace(new PrintWriter(text));
        return text.toString();
    }

    private static Map<String, Object> putEvents(String key, Object value) {
        Map<String, Object> call = new LinkedHashMap<>(Map.of("source", "s", "detailType", "t", "detail", "{}"));
        call.put(key, value);
        return call;
    }

    private static Map<String, Object> schedule(String key, Object value) {
        Map<String, Object> call = new LinkedHashMap<>();
        call.put("name", "n");
        call.put(
                "at",
                Instant.now()
                        .plus(1, ChronoUnit.DAYS)
                        .truncatedTo(ChronoUnit.SECONDS)
                        .toString());
        call.put("targetArn", "arn:aws:sqs:us-east-1:123456789012:q");
        call.put("roleArn", "arn:aws:iam::123456789012:role/r");
        call.put("deliveryMode", "IMMEDIATE");
        if (key != null) {
            call.put(key, value);
        }
        return call;
    }

    static Stream<Path> paths() {
        return Stream.of(
                new Path("config endpoint", v -> {
                    AwsEventbridgeConfig config = new AwsEventbridgeConfig();
                    config.setEndpoint("not a url with " + HOSTILE);
                    config.validate();
                }),
                new Path("config failure mode", v -> {
                    AwsEventbridgeConfig config = new AwsEventbridgeConfig();
                    config.setDeliveryFailureMode(HOSTILE);
                    config.validate();
                }),
                new Path("params enum", v -> execute(putEvents("entryFailure", HOSTILE))),
                new Path("params instant", v -> execute(putEvents("time", HOSTILE))),
                new Path("values detail as JSON", v -> execute(putEvents("detail", Map.of(HOSTILE, new Object())))),
                new Path("json not an object", v -> Json.requireObject("{\"" + HOSTILE + "\": ", 4, "detail")),
                new Path("event batch", v -> execute(Map.of("source", HOSTILE, "detailType", HOSTILE, "detail", ""))),
                new Path("putEvents answer", v -> hostileAnswer(new Reply(400, "HOSTILE-<script>", hostileBody()))),
                new Path("putEvents answer without JSON", v -> hostileAnswer(new Reply(200, null, HOSTILE))),
                new Path(
                        "createSchedule conflict",
                        v -> scheduleAnswer(new Reply(409, "ConflictException", hostileBody()))),
                new Path(
                        "createSchedule error",
                        v -> scheduleAnswer(new Reply(400, "ValidationException", hostileBody()))));
    }

    private static String hostileBody() {
        return "{\"__type\":\"HOSTILE-type\",\"message\":\"" + HOSTILE + "\"}";
    }

    private static void execute(Map<String, Object> call) {
        try (AwsEventbridgeRegistry registry = new AwsEventbridgeRegistry(new AwsEventbridgeConfig())) {
            PutEventsAction.execute(registry, call, true);
        }
    }

    private static void hostileAnswer(Reply reply) {
        try (StubEventbridge stub = new StubEventbridge()) {
            for (int i = 0; i < 6; i++) {
                stub.reply(reply);
            }
            try (AwsEventbridgeRegistry registry = new AwsEventbridgeRegistry(stub.config(), null, null, d -> {})) {
                PutEventsAction.execute(registry, putEvents("deliveryMode", "IMMEDIATE"), true);
            }
        }
    }

    private static void scheduleAnswer(Reply reply) {
        try (StubEventbridge stub = new StubEventbridge()) {
            for (int i = 0; i < 6; i++) {
                stub.reply(reply);
            }
            try (AwsEventbridgeRegistry registry = new AwsEventbridgeRegistry(stub.config(), null, null, d -> {})) {
                ScheduleAction.execute(registry, schedule(null, null), true);
            }
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("paths")
    void theCauseIsKeptAndItsStackTraceHoldsNoHostileValue(Path path) {
        assertThatThrownBy(() -> path.run().accept(null))
                .isInstanceOf(AwsEventbridgeException.class)
                .satisfies(e -> {
                    assertThat(e.getCause()).as("cause of " + path).isNotNull();
                    assertThat(trace(e))
                            .as("stack trace of " + path)
                            .doesNotContain("HOSTILE")
                            .doesNotContain("jndi");
                });
    }

    @Test
    void aRedactedCauseKeepsOnlyTheClassNamesOfTheChainAndTheStackTrace() {
        Exception original = new IllegalStateException(HOSTILE, new IllegalArgumentException(HOSTILE));
        var redacted = io.github.kthoms.operaton.connector.awseventbridge.internal.RedactedCause.of(original);

        assertThat(redacted.getMessage()).isEqualTo("java.lang.IllegalStateException");
        assertThat(redacted.getCause().getMessage()).isEqualTo("java.lang.IllegalArgumentException");
        assertThat(redacted.getStackTrace()).isEqualTo(original.getStackTrace());
        assertThat(List.of(trace(redacted))).noneMatch(t -> t.contains("HOSTILE"));
    }

    @Test
    void aSuppressedExceptionIsNotCopied() {
        Exception original = new IllegalStateException("outer");
        original.addSuppressed(new IllegalArgumentException(HOSTILE));

        var redacted = io.github.kthoms.operaton.connector.awseventbridge.internal.RedactedCause.of(original);

        assertThat(redacted.getSuppressed()).isEmpty();
        assertThat(trace(redacted)).doesNotContain("HOSTILE");
    }

    @Test
    void aCycleInTheCauseChainEndsCleanly() {
        Exception a = new IllegalStateException(HOSTILE);
        Exception b = new IllegalArgumentException(HOSTILE);
        a.initCause(b);
        b.initCause(a);

        var redacted = io.github.kthoms.operaton.connector.awseventbridge.internal.RedactedCause.of(a);

        assertThat(redacted.getMessage()).isEqualTo("java.lang.IllegalStateException");
        assertThat(redacted.getCause().getMessage()).isEqualTo("java.lang.IllegalArgumentException");
        assertThat(redacted.getCause().getCause()).isNull();
        assertThat(trace(redacted)).doesNotContain("HOSTILE");
    }

    @Test
    void aVeryDeepCauseChainIsCutWithoutAStackOverflow() {
        Throwable deepest = new IllegalStateException(HOSTILE);
        for (int i = 0; i < 10_000; i++) {
            deepest = new IllegalStateException(HOSTILE, deepest);
        }

        var redacted = io.github.kthoms.operaton.connector.awseventbridge.internal.RedactedCause.of(deepest);

        int links = 0;
        for (Throwable t = redacted; t != null; t = t.getCause()) {
            links++;
        }
        assertThat(links).isEqualTo(16);
        assertThat(trace(redacted)).doesNotContain("HOSTILE");
    }
}
