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
package io.github.kthoms.operaton.plugin.correlationinbox;

/** Why an inbox entry is {@link InboxState#DEAD}. */
public enum DeadReason {

    /** The time to live passed before a process instance was waiting for the message. */
    EXPIRED,

    /** More than one execution or message start event matched: the message is not delivered to a guess. */
    AMBIGUOUS,

    /** The configured number of delivery attempts found no match. */
    MAX_ATTEMPTS,

    /** The delivery job of a pending entry was deleted (for example in Cockpit); {@code retry} schedules a new one. */
    JOB_DELETED
}
