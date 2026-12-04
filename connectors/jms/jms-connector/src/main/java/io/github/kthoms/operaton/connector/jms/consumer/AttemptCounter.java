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
package io.github.kthoms.operaton.connector.jms.consumer;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Counts unexpected failures per message id, so that a message that keeps failing for a reason that is not an engine
 * failure becomes poison after a limit instead of being redelivered forever. Bounded: the oldest ids are forgotten
 * when more than {@code capacity} messages are tracked (such a message then starts counting again). Thread-safe.
 */
final class AttemptCounter {

    private final Map<String, Integer> counts;

    AttemptCounter(int capacity) {
        if (capacity < 1) {
            throw new IllegalArgumentException("capacity must be at least 1");
        }
        this.counts = new LinkedHashMap<>(16, 0.75f, false) {
            private static final long serialVersionUID = 1L;

            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Integer> eldest) {
                return size() > capacity;
            }
        };
    }

    /** Counts one more failure of the message and returns the number of failures so far (at least 1). */
    synchronized int failed(String messageId) {
        return counts.merge(messageId, 1, Integer::sum);
    }

    /** Forgets the message (it succeeded or became poison). */
    synchronized void forget(String messageId) {
        counts.remove(messageId);
    }

    synchronized int tracked() {
        return counts.size();
    }
}
