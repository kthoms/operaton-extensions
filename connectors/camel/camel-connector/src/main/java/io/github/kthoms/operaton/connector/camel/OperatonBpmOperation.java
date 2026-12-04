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
package io.github.kthoms.operaton.connector.camel;

import java.util.Arrays;

/** The operations of an {@code operaton-bpm:<operation>} endpoint URI. */
public enum OperatonBpmOperation {
    /** Producer: start a process instance. */
    START("start"),
    /** Producer: correlate a message. */
    MESSAGE("message"),
    /** Producer: signal a waiting activity or broadcast a signal. */
    SIGNAL("signal"),
    /** Consumer: poll and work external tasks of a topic. */
    POLL_EXTERNAL_TASKS("poll-externalTasks"),
    /** Producer: complete, fail or BPMN-error an external task that was polled with {@code async=true}. */
    ASYNC_EXTERNAL_TASK("async-externalTask");

    private final String identifier;

    OperatonBpmOperation(String identifier) {
        this.identifier = identifier;
    }

    public String identifier() {
        return identifier;
    }

    /** @throws IllegalArgumentException for an unknown operation */
    public static OperatonBpmOperation byIdentifier(String identifier) {
        return Arrays.stream(values())
                .filter(operation -> operation.identifier.equals(identifier))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown operation '" + identifier
                        + "' in an operaton-bpm URI; supported: "
                        + Arrays.stream(values())
                                .map(OperatonBpmOperation::identifier)
                                .toList()));
    }
}
