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

/** MQTT topic filter matching (MQTT 5 section 4.7), used to keep a dead-letter topic out of the subscribed filter. */
final class TopicFilters {

    private static final String SHARE_PREFIX = "$share/";
    private static final String QUEUE_PREFIX = "$queue/"; // EMQX: a shared subscription without a group

    private TopicFilters() {}

    /**
     * The filter of a (possibly shared) subscription: {@code $share/<group>/<filter>} and EMQX's {@code $queue/<filter>}
     * yield {@code <filter>}.
     *
     * @param filter a valid topic filter
     */
    static String withoutShare(String filter) {
        if (filter.startsWith(SHARE_PREFIX)) {
            int end = filter.indexOf('/', SHARE_PREFIX.length());
            if (end >= 0) {
                return filter.substring(end + 1);
            }
        }
        if (filter.startsWith(QUEUE_PREFIX)) {
            return filter.substring(QUEUE_PREFIX.length());
        }
        return filter;
    }

    /**
     * Whether a message published to {@code topic} is delivered to a subscription with {@code filter}: {@code +}
     * stands for exactly one level, {@code #} (last level) for the parent and any number of levels below it, and a
     * topic that starts with {@code $} is not matched by a filter that starts with a wildcard. A {@code $share/<group>/}
     * prefix of the filter is ignored.
     *
     * @param filter a valid topic filter
     * @param topic a topic name (no wildcards)
     */
    static boolean matches(String filter, String topic) {
        String[] filterLevels = withoutShare(filter).split("/", -1);
        String[] topicLevels = topic.split("/", -1);
        if (topic.startsWith("$") && (filterLevels[0].equals("#") || filterLevels[0].equals("+"))) {
            return false;
        }
        for (int i = 0; i < filterLevels.length; i++) {
            String level = filterLevels[i];
            if (level.equals("#")) {
                return true;
            }
            if (i >= topicLevels.length) {
                return false;
            }
            if (!level.equals("+") && !level.equals(topicLevels[i])) {
                return false;
            }
        }
        return filterLevels.length == topicLevels.length;
    }
}
