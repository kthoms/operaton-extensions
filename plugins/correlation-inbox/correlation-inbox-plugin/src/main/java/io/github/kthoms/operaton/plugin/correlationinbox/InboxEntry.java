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

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

/**
 * A row of the inbox: the message to correlate and how its delivery went. Immutable snapshot; the
 * nullable components are {@code null} when they do not apply.
 *
 * @param id technical id of the entry
 * @param revision version for optimistic locking, counts every change
 * @param messageId the idempotency id: at most one entry exists per message id
 * @param messageName name of the BPMN message
 * @param businessKey business key of the process instance to correlate to, or null
 * @param tenantId tenant of the process instance, or null
 * @param withoutTenant true when only process instances without a tenant may match
 * @param correlationKeys process instance variables that must match
 * @param variables variables handed to the process instance with the message
 * @param state pending, delivered or dead
 * @param deadReason why the entry is dead, null otherwise
 * @param attempts delivery attempts that found no match so far
 * @param createdAt when the entry was submitted
 * @param ttl time to live as submitted, or null
 * @param expiresAt when a pending entry gives up, or null
 * @param nextAttemptAt when the next attempt is due, null once the entry is final
 * @param deliveredAt when the message was correlated, or null
 * @param processInstanceId the process instance (or the one started by a message start event) that received it
 * @param jobId the engine job that delivers the entry while it is pending
 * @param lastError the reason of the last failed attempt or of the death, or null
 */
public record InboxEntry(
        String id,
        int revision,
        String messageId,
        String messageName,
        String businessKey,
        String tenantId,
        boolean withoutTenant,
        Map<String, Object> correlationKeys,
        Map<String, Object> variables,
        InboxState state,
        DeadReason deadReason,
        int attempts,
        Instant createdAt,
        Duration ttl,
        Instant expiresAt,
        Instant nextAttemptAt,
        Instant deliveredAt,
        String processInstanceId,
        String jobId,
        String lastError) {

    /** The same entry with another revision. */
    InboxEntry withRevision(int revision) {
        return new InboxEntry(
                id,
                revision,
                messageId,
                messageName,
                businessKey,
                tenantId,
                withoutTenant,
                correlationKeys,
                variables,
                state,
                deadReason,
                attempts,
                createdAt,
                ttl,
                expiresAt,
                nextAttemptAt,
                deliveredAt,
                processInstanceId,
                jobId,
                lastError);
    }
}
