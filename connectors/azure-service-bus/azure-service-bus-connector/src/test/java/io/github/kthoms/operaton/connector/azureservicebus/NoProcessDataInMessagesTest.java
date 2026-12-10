/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureservicebus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.azureservicebus.AzureConnection.Destination;
import io.github.kthoms.operaton.connector.azureservicebus.internal.Params;
import io.github.kthoms.operaton.connector.azureservicebus.internal.Values;
import io.github.kthoms.operaton.connector.azureservicebus.outbound.DeliveryFailureHandler;
import io.github.kthoms.operaton.connector.azureservicebus.outbound.OutboundMessage;
import io.github.kthoms.operaton.connector.azureservicebus.outbound.ServiceBusSendAction;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Class-level check: a marker value that stands for process data (payload, property names and values, ids, parameter
 * values) must not appear in the message of any exception at any site that builds one. Incident messages are stored in
 * the engine database and shown in Cockpit.
 */
class NoProcessDataInMessagesTest {

    static final String MARKER = "SECRET-MARKER-4711";

    private static final Destination QUEUE = Destination.queue("q");

    private static void assertClean(Throwable failure, int site) {
        assertThat(String.valueOf(failure.getMessage()))
                .as("site %d: %s", site, failure.getClass().getName())
                .doesNotContain(MARKER);
    }

    /** Every failing input is fed once; the table is the list of message-building sites. */
    @Test
    void noSiteQuotesProcessData() {
        List<Runnable> sites = new ArrayList<>();
        sites.add(() -> new OutboundMessage(QUEUE, MARKER.repeat(20), "b", Map.of(), null, null, null, null, null));
        sites.add(() -> new OutboundMessage(QUEUE, "i", "b", Map.of(" ", MARKER), null, null, null, null, null));
        sites.add(() -> new OutboundMessage(QUEUE, "i", "b", Map.of(), MARKER.repeat(20), null, null, null, null));
        sites.add(() -> new OutboundMessage(QUEUE, "i", "b", Map.of(), null, MARKER.repeat(20), null, null, null));
        sites.add(() -> new OutboundMessage(QUEUE, "i", "b", Map.of(), null, null, MARKER.repeat(20), null, null));
        sites.add(() -> new OutboundMessage(QUEUE, "i", "b", Map.of(), null, null, null, MARKER.repeat(20), null));
        sites.add(() -> new OutboundMessage(QUEUE, "i", "b", Map.of(), null, null, null, null, Duration.ofSeconds(-1)));
        sites.add(() -> new Params("x", Map.of("p", MARKER)).bool("p", false));
        sites.add(() -> new Params("x", Map.of("p", MARKER)).integer("p"));
        sites.add(() -> new Params("x", Map.of("p", MARKER)).map("p"));
        sites.add(() -> new Params("x", Map.of("p", MARKER)).enumValue("p", Thread.State.class, null));
        sites.add(() -> Values.toText(new Object() {
            public String getBroken() {
                throw new IllegalStateException(MARKER);
            }
        }));
        sites.add(() ->
                ServiceBusSendAction.buildMessage(Map.of("queue", "q", "message", "b", "timeToLive", MARKER), null));
        sites.add(() ->
                ServiceBusSendAction.buildMessage(Map.of("queue", "q", "message", "b", "properties", MARKER), null));
        sites.add(() ->
                ServiceBusSendAction.buildMessage(Map.of("queue", MARKER, "topic", MARKER, "message", "b"), null));
        sites.add(() -> {
            Map<String, Object> properties = new HashMap<>();
            properties.put(MARKER, null);
            ServiceBusSendAction.buildMessage(Map.of("queue", "q", "message", "b", "properties", properties), null);
        });
        sites.add(() -> {
            AzureConnectionConfig config = new AzureConnectionConfig();
            config.setConnectionString("Endpoint=sb://localhost;SharedAccessKey=" + MARKER + ";bad");
            try (AzureConnectionRegistry registry =
                    new AzureConnectionRegistry(Map.of("a", config), null, DeliveryFailureHandler.logging())) {
                registry.connection("a");
            }
        });
        sites.add(() -> {
            AzureConnectionConfig config = new AzureConnectionConfig();
            config.setFullyQualifiedNamespace(MARKER + "/x");
            new AzureConnectionRegistry(Map.of("a", config), null, DeliveryFailureHandler.logging());
        });

        int site = 0;
        for (Runnable runnable : sites) {
            int current = site++;
            assertThatThrownBy(runnable::run).satisfies(failure -> assertClean(failure, current));
        }
        assertThat(sites).hasSizeGreaterThan(15);
    }
}
