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

import java.util.EnumSet;
import java.util.Set;

/**
 * Filters for {@link CorrelationInbox#list} and {@link CorrelationInbox#count}. Filters combine with AND;
 * without a state filter every state is returned. Entries are ordered by submission time, then id. Not
 * thread-safe; build one per call.
 */
public final class InboxQuery {

    private final Set<InboxState> states = EnumSet.noneOf(InboxState.class);
    private String messageName;
    private String messageId;
    private String businessKey;
    private String tenantId;
    private DeadReason deadReason;
    private boolean newestFirst;
    private int limit = 100;
    private int offset;

    public static InboxQuery create() {
        return new InboxQuery();
    }

    public InboxQuery pending() {
        states.add(InboxState.PENDING);
        return this;
    }

    public InboxQuery delivered() {
        states.add(InboxState.DELIVERED);
        return this;
    }

    public InboxQuery dead() {
        states.add(InboxState.DEAD);
        return this;
    }

    /**
     * Dead entries with this reason. Adds the dead state to the requested states; entries of other
     * requested states are returned as well ({@code pending().deadBecause(X)}: the pending entries and the
     * dead ones with reason X).
     */
    public InboxQuery deadBecause(DeadReason reason) {
        this.deadReason = java.util.Objects.requireNonNull(reason, "reason");
        states.add(InboxState.DEAD);
        return this;
    }

    public InboxQuery messageName(String messageName) {
        this.messageName = CorrelationRequest.requireText("messageName", messageName, CorrelationRequest.MAX_NAME);
        return this;
    }

    public InboxQuery messageId(String messageId) {
        this.messageId = CorrelationRequest.requireText("messageId", messageId, CorrelationRequest.MAX_NAME);
        return this;
    }

    public InboxQuery businessKey(String businessKey) {
        this.businessKey = CorrelationRequest.requireText("businessKey", businessKey, CorrelationRequest.MAX_NAME);
        return this;
    }

    public InboxQuery tenantId(String tenantId) {
        this.tenantId = CorrelationRequest.requireText("tenantId", tenantId, CorrelationRequest.MAX_TENANT);
        return this;
    }

    public InboxQuery newestFirst() {
        this.newestFirst = true;
        return this;
    }

    /** At most this many entries (default 100), at least 1. */
    public InboxQuery limit(int limit) {
        if (limit < 1) {
            throw new IllegalArgumentException("limit must be at least 1, was " + limit);
        }
        this.limit = limit;
        return this;
    }

    /** Skips this many entries (default 0). */
    public InboxQuery offset(int offset) {
        if (offset < 0) {
            throw new IllegalArgumentException("offset must not be negative, was " + offset);
        }
        this.offset = offset;
        return this;
    }

    Set<InboxState> states() {
        return states;
    }

    String messageName() {
        return messageName;
    }

    String messageId() {
        return messageId;
    }

    String businessKey() {
        return businessKey;
    }

    String tenantId() {
        return tenantId;
    }

    DeadReason deadReason() {
        return deadReason;
    }

    boolean isNewestFirst() {
        return newestFirst;
    }

    int limit() {
        return limit;
    }

    int offset() {
        return offset;
    }
}
