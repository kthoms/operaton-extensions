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

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** MQTT 5 section 4.7 topic filter matching, as a table. */
class TopicFiltersTest {

    private static final Object[][] TABLE = {
        // filter, topic, matches
        {"a/b", "a/b", true},
        {"a/b", "a/c", false},
        {"a/b", "a", false},
        {"a", "a/b", false},
        {"a/+", "a/b", true},
        {"a/+", "a/b/c", false},
        {"a/+", "a", false},
        {"a/+", "a/", true},
        {"+/b", "a/b", true},
        {"+/+", "a/b", true},
        {"+", "a", true},
        {"+", "a/b", false},
        {"#", "a", true},
        {"#", "a/b/c", true},
        {"a/#", "a", true},
        {"a/#", "a/b", true},
        {"a/#", "a/b/c", true},
        {"a/#", "b/c", false},
        {"a/b/#", "a/b", true},
        {"a/b/#", "a/c", false},
        {"a/+/c/#", "a/x/c/d/e", true},
        {"a/+/c/#", "a/x/d", false},
        {"/", "/", true},
        {"/#", "/a", true},
        {"+/+", "/a", true},
        // a topic that starts with $ is not matched by a filter that starts with a wildcard
        {"#", "$SYS/broker", false},
        {"+/broker", "$SYS/broker", false},
        {"$SYS/#", "$SYS/broker", true},
        {"$SYS/+", "$SYS/broker", true},
        // shared subscriptions match on the filter after the group
        {"$share/g/a/#", "a/b", true},
        {"$share/g/a/#", "b/a", false},
        {"$share/group/+/dlt", "x/dlt", true},
        {"$share/g/#", "$SYS/x", false},
        // EMQX shared subscription without a group
        {"$queue/plant/#", "plant/dl", true},
        {"$queue/plant/#", "other/dl", false},
        {"$queue/#", "$SYS/x", false},
    };

    @Test
    void tableOfFiltersAndTopics() {
        for (Object[] row : TABLE) {
            String filter = (String) row[0];
            String topic = (String) row[1];
            assertThat(TopicFilters.matches(filter, topic))
                    .as("filter '%s' matches topic '%s'", filter, topic)
                    .isEqualTo(row[2]);
        }
    }

    @Test
    void theGroupOfASharedFilterIsStripped() {
        assertThat(TopicFilters.withoutShare("$share/g/a/b")).isEqualTo("a/b");
        assertThat(TopicFilters.withoutShare("$share/g/#")).isEqualTo("#");
        assertThat(TopicFilters.withoutShare("a/b")).isEqualTo("a/b");
        assertThat(TopicFilters.withoutShare("$queue/a/b")).isEqualTo("a/b");
        assertThat(TopicFilters.withoutShare("$SYS/#")).isEqualTo("$SYS/#");
    }
}
