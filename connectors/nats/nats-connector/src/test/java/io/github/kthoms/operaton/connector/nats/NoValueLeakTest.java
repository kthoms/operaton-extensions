/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.nats;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.nats.connector.PublishAction;
import io.github.kthoms.operaton.connector.nats.connector.RequestAction;
import io.github.kthoms.operaton.connector.nats.consumer.InboundMessage;
import io.github.kthoms.operaton.connector.nats.consumer.ValueSource;
import io.github.kthoms.operaton.connector.nats.internal.Values;
import io.github.kthoms.operaton.connector.nats.publisher.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.nats.publisher.OutboundMessage;
import io.github.kthoms.operaton.connector.nats.server.NatsServers;
import io.github.kthoms.operaton.connector.nats.server.ServerConfig;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Incident messages are stored in the engine database and shown in Cockpit: no message built from process data may
 * contain that data. Every message-building site gets a marker value; no message in the chain of causes shows it.
 */
class NoValueLeakTest {

    private static final String MARKER = "SECRET-MARKER-42";

    /** A bean whose getter fails with a message that quotes the secret, as a library's parse message would. */
    public static class Leaky {
        public String getValue() {
            throw new IllegalStateException(MARKER);
        }
    }

    /**
     * The incident stores the exception's message, and a log or a stack trace shows the whole chain: no message in the
     * chain of causes (suppressed exceptions included) and no line of the printed stack trace shows the marker.
     */
    static void assertNoMarker(Throwable failure) {
        java.util.Set<Throwable> seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        java.util.ArrayDeque<Throwable> queue = new java.util.ArrayDeque<>();
        queue.add(failure);
        while (!queue.isEmpty()) {
            Throwable t = queue.poll();
            if (t == null || !seen.add(t)) {
                continue;
            }
            assertThat(String.valueOf(t.getMessage()))
                    .as("message of " + t.getClass())
                    .doesNotContain(MARKER);
            assertThat(String.valueOf(t.getLocalizedMessage())).doesNotContain(MARKER);
            assertThat(t.toString()).doesNotContain(MARKER);
            if (t.getCause() != null) {
                queue.add(t.getCause());
            }
            queue.addAll(java.util.Arrays.asList(t.getSuppressed()));
        }
        java.io.StringWriter trace = new java.io.StringWriter();
        failure.printStackTrace(new java.io.PrintWriter(trace));
        assertThat(trace.toString()).as("printed stack trace").doesNotContain(MARKER);
    }

    @Test
    void theCheckItselfSeesAMarkerInACauseAndInASuppressedException() {
        assertThatThrownBy(() -> assertNoMarker(new RuntimeException("top", new IllegalStateException(MARKER))))
                .isInstanceOf(AssertionError.class);
        RuntimeException suppressing = new RuntimeException("top");
        suppressing.addSuppressed(new IllegalStateException(MARKER));
        assertThatThrownBy(() -> assertNoMarker(suppressing)).isInstanceOf(AssertionError.class);
    }

    private static void rejects(Runnable site) {
        assertThatThrownBy(site::run).isInstanceOf(RuntimeException.class).satisfies(NoValueLeakTest::assertNoMarker);
    }

    private static final NatsServers SERVERS = new NatsServers(
            Map.of(
                    "main",
                    ServerConfig.builder("main").url("nats://localhost:1").build()),
            null,
            DeliveryFailureHandler.logging());

    @Test
    void outboundMessageValidationNamesNoValue() {
        rejects(() -> OutboundMessage.builder("bad subject " + MARKER).build());
        rejects(() -> OutboundMessage.builder("a.*." + MARKER).build());
        rejects(() -> OutboundMessage.builder("a.b").jetStream(true).stream("bad." + MARKER)
                .build());
        rejects(() ->
                OutboundMessage.builder("a.b").jetStream(true).messageId(" ").build());
        rejects(() ->
                OutboundMessage.builder("a.b").header("bad name " + MARKER, "v").build());
        rejects(() ->
                OutboundMessage.builder("a.b").header("Nats-" + MARKER, "v").build());
        rejects(() ->
                OutboundMessage.builder("a.b").header("X", "line\r\n" + MARKER).build());
        rejects(() -> OutboundMessage.builder("a.b")
                .header("X", "v".repeat(70_000) + MARKER)
                .build());
        rejects(() ->
                OutboundMessage.builder("a.b").header("X", "größe " + MARKER).build());
        rejects(() -> OutboundMessage.builder("a.b")
                .jetStream(true)
                .messageId("größe " + MARKER)
                .build());
        rejects(() -> OutboundMessage.builder("$JS.API." + MARKER).build());
        rejects(() -> OutboundMessage.builder("_INBOX." + MARKER).build());
        rejects(() -> OutboundMessage.builder("a.b").jetStream(true).stream("S")
                .messageId(" ")
                .build());
    }

    @Test
    void publishParametersNameNoValue() {
        for (String parameter : List.of("timeoutMs", "jetStream", "traceparent", "headers")) {
            rejects(() -> PublishAction.buildMessage(Map.of("subject", "a.b", parameter, MARKER), null));
        }
        rejects(() -> PublishAction.buildMessage(Map.of("subject", "a.b", "stream", MARKER), null));
        rejects(() -> PublishAction.buildMessage(Map.of("subject", "a.b", "body", new Leaky()), null));
        rejects(() -> PublishAction.buildMessage(Map.of("subject", MARKER + " x"), null));
        rejects(() -> PublishAction.buildMessage(Map.of("subject", "$JS.API." + MARKER), null));
        rejects(() -> PublishAction.buildMessage(Map.of("subject", "a.b", "timeoutMs", MARKER), null));
        rejects(() ->
                PublishAction.buildMessage(Map.of("subject", "a.b", "headers", Map.of("X", "größe" + MARKER)), null));
        rejects(() -> PublishAction.buildMessage(
                Map.of(
                        "subject",
                        "a.b",
                        "traceparent",
                        "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01",
                        "tracestate",
                        "größe" + MARKER),
                null));
        rejects(() -> PublishAction.buildMessage(
                Map.of("subject", "a.b", "jetStream", true, "messageId", "größe" + MARKER), null));
        rejects(() -> PublishAction.buildMessage(Map.of("subject", "a.b", "headers", Map.of("X", new Leaky())), null));
        rejects(() -> PublishAction.execute(SERVERS, Map.of("subject", "a.b", "deliveryMode", MARKER), null));
    }

    @Test
    void requestParametersNameNoValue() {
        for (String parameter : List.of("timeoutMs", "replyFormat")) {
            rejects(() -> RequestAction.execute(SERVERS, Map.of("subject", "a.b", parameter, MARKER), null));
        }
        rejects(() -> RequestAction.execute(SERVERS, Map.of("server", MARKER, "subject", "a.b"), null));
        rejects(() -> RequestAction.execute(SERVERS, Map.of("subject", "a.b", "body", new Leaky()), null));
        rejects(() -> RequestAction.execute(SERVERS, Map.of("subject", "$KV." + MARKER), null));
        rejects(() -> RequestAction.execute(SERVERS, Map.of("subject", "a.b", "timeoutMs", MARKER), null));
        rejects(() -> RequestAction.execute(
                SERVERS, Map.of("subject", "a.b", "headers", Map.of("X", "größe" + MARKER)), null));
    }

    @Test
    void serverSettingsNameNoCredentialsAndNoUrlUserInfo() {
        rejects(() -> ServerConfig.builder("main")
                .url("opentls://" + MARKER + "@host:4222")
                .build());
        rejects(() ->
                ServerConfig.builder("main").url("nats://h").password(MARKER).build());
    }

    @Test
    void valueConversionNamesNoValue() {
        rejects(() -> Values.toText(new Leaky()));
        rejects(() -> Values.decodeUtf8(new byte[] {(byte) 0xff}));
    }

    @Test
    void inboundMappingFailuresNameNoPayloadOrSubject() {
        InboundMessage notJson = message(MARKER + " not json", "orders." + MARKER);
        rejects(() -> ValueSource.parse("$.a").extract(notJson));
        InboundMessage json = message("{\"other\":\"" + MARKER + "\"}", "orders." + MARKER);
        rejects(() -> ValueSource.parse("$.missing").extract(json));
        rejects(() -> ValueSource.parse("header:Absent").extract(json));
        InboundMessage badJson = message("{\"a\": " + MARKER, "orders.x");
        rejects(() -> ValueSource.parse("$.a").extract(badJson));
        rejects(() -> ValueSource.parse("$.a").extract(message("   ", "orders.x")));
        assertThat(json.describe()).doesNotContain(MARKER);
    }

    private static InboundMessage message(String body, String subject) {
        return new InboundMessage(subject, "ORDERS", "c", 1, 1, 1, 0, null, Map.of(), body);
    }
}
