/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcppubsub;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.gcppubsub.inbound.InboundMessage;
import io.github.kthoms.operaton.connector.gcppubsub.inbound.MessageSource;
import io.github.kthoms.operaton.connector.gcppubsub.internal.Params;
import io.github.kthoms.operaton.connector.gcppubsub.internal.Values;
import io.github.kthoms.operaton.connector.gcppubsub.outbound.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.gcppubsub.outbound.GcpDeliveryException;
import io.github.kthoms.operaton.connector.gcppubsub.outbound.OutboundMessage;
import io.github.kthoms.operaton.connector.gcppubsub.outbound.PubSubPublishAction;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Class-level check: a marker value that stands for process data (payload, attribute names and values, ordering key,
 * parameter values) must not appear in the message of any exception, at any site that
 * builds one. Incident messages are stored in the engine database and shown in Cockpit.
 */
class NoProcessDataInMessagesTest {

    static final String MARKER = "SECRET-MARKER-4711";

    private static void assertClean(Throwable failure) {
        assertClean(failure, -1);
    }

    private static void assertClean(Throwable failure, int site) {
        // the message is what an incident stores and Cockpit shows; the cause stays chained for the stack trace
        assertThat(String.valueOf(failure.getMessage()))
                .as("site %d: %s", site, failure.getClass().getName())
                .doesNotContain(MARKER);
    }

    private static GcpConnection connection(GcpConnectionRegistry registry) {
        return registry.connection("a");
    }

    private static GcpConnectionRegistry registry() {
        GcpConnectionConfig config = new GcpConnectionConfig();
        config.setEmulatorHost("localhost:1");
        config.setProjectId("p");
        return new GcpConnectionRegistry(Map.of("a", config), null, DeliveryFailureHandler.logging());
    }

    /** Every failing input is fed once; the table is the list of message-building sites. */
    @Test
    void noSiteQuotesProcessData() {
        List<Runnable> sites = new ArrayList<>();
        String topic = "projects/p/topics/t";
        sites.add(() -> new OutboundMessage(topic, "b", Map.of(MARKER, "x".repeat(2000)), null));
        sites.add(() -> new OutboundMessage(topic, "b", Map.of("goog" + MARKER, "v"), null));
        sites.add(() -> new OutboundMessage(topic, "b", Map.of("k", MARKER.repeat(100)), null));
        sites.add(() -> new OutboundMessage(topic, "b", Map.of(MARKER.repeat(20), "v"), null));
        sites.add(() -> new OutboundMessage(topic, "b", Map.of(), MARKER.repeat(100)));
        sites.add(() -> new OutboundMessage(topic, MARKER.repeat(1_000_000), Map.of(), null));
        sites.add(() -> new OutboundMessage(MARKER, "b", Map.of(), null));
        sites.add(() -> {
            Map<String, String> many = new HashMap<>();
            for (int i = 0; i < 101; i++) {
                many.put(MARKER + i, "v");
            }
            new OutboundMessage(topic, "b", many, null);
        });
        sites.add(() -> new Params("x", Map.of("p", MARKER)).bool("p", false));
        sites.add(() -> new Params("x", Map.of("p", MARKER)).integer("p"));
        sites.add(() -> new Params("x", Map.of("p", MARKER)).map("p"));
        sites.add(() -> new Params("x", Map.of("p", MARKER)).enumValue("p", Thread.State.class, null));
        sites.add(() -> Values.toText(new Object() {
            public String getBroken() {
                throw new IllegalStateException(MARKER);
            }
        }));
        sites.add(() -> MessageSource.parse("$.a").extract(message("{\"x\": " + MARKER + "}")));
        sites.add(() -> MessageSource.parse("$.a").extract(message("{\"" + MARKER + "\":1}")));
        sites.add(() -> MessageSource.parse("attribute:a")
                .extract(new InboundMessage(
                        "projects/p/subscriptions/s", "m", "{}", Map.of("b", MARKER), null, Instant.EPOCH)));
        sites.add(() -> PubSubPublishAction.buildMessage(
                connection(REGISTRY), Map.of("topic", "x/" + MARKER, "message", "m"), null));
        sites.add(() -> PubSubPublishAction.buildMessage(
                connection(REGISTRY), Map.of("topic", "t", "message", "m", "attributes", MARKER), null));
        sites.add(() -> connection(REGISTRY).topic("a/" + MARKER));
        sites.add(() -> connection(REGISTRY).subscription("projects/" + MARKER + "/topics/t"));

        assertThat(sites).isNotEmpty();
        for (int i = 0; i < sites.size(); i++) {
            int index = i;
            Throwable thrown = null;
            try {
                sites.get(i).run();
            } catch (RuntimeException e) {
                thrown = e;
            }
            assertThat(thrown).as("site %d must fail", index).isNotNull();
            assertClean(thrown, index);
        }
    }

    static final GcpConnectionRegistry REGISTRY = registry();

    @Test
    void aFailedPublishNamesStatusAndTopicButNotThePayload() {
        GcpConnection connection = connection(REGISTRY);
        OutboundMessage message =
                new OutboundMessage(connection.topic("t").toString(), MARKER, Map.of(MARKER, MARKER), MARKER);

        assertThatThrownBy(() -> REGISTRY.sender().sendNow(connection, message))
                .isInstanceOf(GcpDeliveryException.class)
                .satisfies(NoProcessDataInMessagesTest::assertClean);
        assertThat(message.toString()).doesNotContain(MARKER);
    }

    private static InboundMessage message(String body) {
        return new InboundMessage("projects/p/subscriptions/s", "m", body, Map.of(), null, Instant.EPOCH);
    }
}
