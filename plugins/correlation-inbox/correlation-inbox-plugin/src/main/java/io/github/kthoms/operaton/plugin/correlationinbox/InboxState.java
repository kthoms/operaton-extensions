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

/** Where an inbox entry is in its life. */
public enum InboxState {

    /** Waiting for delivery: a job of the engine will try to correlate it. */
    PENDING,

    /** Correlated to exactly one process instance (or message start event). Final. */
    DELIVERED,

    /** Given up, see {@link DeadReason}. Stays in the table until it is retried or deleted. */
    DEAD
}
