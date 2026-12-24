/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;

/**
 * Closing the plugin sends what is still queued: the deliveries wait behind a busy sender thread (every request is held
 * for a while by a forwarder), the plugin is closed at once, and every event must be in the SQS queue behind the bus
 * afterwards, read back with a plain SDK client. Without the drain the queued deliveries fail with "registry closed".
 */
class ShutdownDrainTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int EVENTS = 6;

    @Test
    void deliveriesQueuedWhenTheEngineShutsDownReachEventBridge() throws Exception {
        LocalStackSupport.ensureStarted();
        String bus = LocalStackSupport.createBus("drain");
        String sink = LocalStackSupport.routeToQueue(bus);
        List<String> reported = new CopyOnWriteArrayList<>();
        try (DelayingProxy proxy = new DelayingProxy(LocalStackSupport.endpoint(), Duration.ofMillis(1000))) {
            AwsEventbridgePlugin plugin = new AwsEventbridgePlugin();
            plugin.setEndpoint(proxy.endpoint());
            plugin.setRegion(LocalStackSupport.config().getRegion());
            plugin.setAccessKey(LocalStackSupport.config().getAccessKey());
            plugin.setSecretKey(LocalStackSupport.config().getSecretKey());
            plugin.setAfterCommitThreads(1);
            plugin.setAfterCommitShutdownTimeoutMillis(60_000);
            plugin.setDeliveryFailureHandler((work, failure) -> reported.add(failure.getMessage()));
            ProcessEngine engine = EngineSupport.standalone(plugin);
            try {
                String id = ProcessSupport.id("drain");
                ProcessSupport.deploy(
                        engine,
                        id,
                        EngineSupport.model(
                                id, true, "eventbridge-put-events", EngineSupport.putEventsInputs(), Map.of(), null));
                for (int i = 0; i < EVENTS; i++) {
                    Map<String, Object> variables =
                            EngineSupport.variables(EngineSupport.putEventsInputs(), new HashMap<>());
                    variables.put("eventBus", bus);
                    variables.put("source", "com.example.drain");
                    variables.put("detailType", "Numbered");
                    variables.put("detail", Map.of("n", i));
                    ProcessSupport.start(engine, id, variables);
                }
                // the first request is held by the forwarder, so the other deliveries are still queued here
                assertThat(proxy.forwarded())
                        .as("most deliveries are still queued")
                        .isLessThan(EVENTS - 2);
            } finally {
                engine.close();
                plugin.close();
            }

            assertThat(reported).as("no delivery was reported as lost").isEmpty();
            TreeSet<Integer> numbers = new TreeSet<>();
            for (String body : LocalStackSupport.drain(sink, EVENTS)) {
                JsonNode event = JSON.readTree(body);
                numbers.add(event.get("detail").get("n").asInt());
            }
            assertThat(numbers).containsExactly(0, 1, 2, 3, 4, 5);
        }
    }
}
