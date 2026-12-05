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
package io.github.kthoms.operaton.connector.mqtt.consumer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * Rejects subscriptions whose dead letters feed each other: subscription A dead-letters to a topic that subscription B
 * (on the same broker) consumes, and B dead-letters to a topic that A consumes, or any longer cycle. A poison payload
 * would travel around the cycle forever. A subscription that consumes its own dead letters is already refused by
 * {@link MqttSubscription}.
 */
public final class DeadLetterLoops {

    private DeadLetterLoops() {}

    /**
     * @param subscriptions every subscription of the plugin
     * @param brokerName resolves the broker name of a subscription ({@code null} for the default broker) to the
     *     broker's real name
     * @throws IllegalArgumentException naming the subscriptions of a cycle
     */
    public static void check(List<MqttSubscription> subscriptions, UnaryOperator<String> brokerName) {
        // an edge S -> T: a dead letter of S matches the filter of T (on the same broker), and T dead-letters too
        Map<MqttSubscription, List<MqttSubscription>> edges = new HashMap<>();
        for (MqttSubscription s : subscriptions) {
            List<MqttSubscription> targets = new ArrayList<>();
            if (s.deadLetterTopic() != null) {
                for (MqttSubscription t : subscriptions) {
                    if (t != s
                            && t.deadLetterTopic() != null
                            && brokerName.apply(s.broker()).equals(brokerName.apply(t.broker()))
                            && TopicFilters.matches(t.topicFilter(), s.deadLetterTopic())) {
                        targets.add(t);
                    }
                }
            }
            edges.put(s, targets);
        }
        for (MqttSubscription start : subscriptions) {
            List<MqttSubscription> path = new ArrayList<>();
            findCycle(start, start, edges, path, new java.util.HashSet<>());
        }
    }

    private static void findCycle(
            MqttSubscription start,
            MqttSubscription current,
            Map<MqttSubscription, List<MqttSubscription>> edges,
            List<MqttSubscription> path,
            java.util.Set<MqttSubscription> visited) {
        if (!visited.add(current)) {
            return;
        }
        path.add(current);
        for (MqttSubscription next : edges.get(current)) {
            if (next == start) {
                List<String> names = path.stream().map(MqttSubscription::name).toList();
                throw new IllegalArgumentException(
                        "MQTT subscriptions %s dead-letter into each other's topic filters (endless loop for a poison message): %s -> %s"
                                .formatted(names, String.join(" -> ", names), start.name()));
            }
            if (!path.contains(next)) {
                findCycle(start, next, edges, path, visited);
            }
        }
        path.remove(path.size() - 1);
    }
}
