/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyarchives3;

import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

/**
 * Selects the finished process instances a batch archives: either explicit ids, or a query on
 * finished instances (all given criteria apply). Immutable; create it with {@link #builder()}.
 *
 * <p>A request without ids and without criteria selects <em>every</em> finished process instance
 * of the engine; set a {@link Builder#limit(int) limit} or criteria to archive less.
 */
public final class ArchiveRequest {

    private final Set<String> processInstanceIds;
    private final Instant finishedAfter;
    private final Instant finishedBefore;
    private final Set<String> processDefinitionKeys;
    private final Set<String> tenantIds;
    private final int limit;

    private ArchiveRequest(Builder builder) {
        this.processInstanceIds = Set.copyOf(builder.processInstanceIds);
        this.finishedAfter = builder.finishedAfter;
        this.finishedBefore = builder.finishedBefore;
        this.processDefinitionKeys = Set.copyOf(builder.processDefinitionKeys);
        this.tenantIds = Set.copyOf(builder.tenantIds);
        this.limit = builder.limit;
        if (!processInstanceIds.isEmpty()
                && (finishedAfter != null
                        || finishedBefore != null
                        || !processDefinitionKeys.isEmpty()
                        || !tenantIds.isEmpty()
                        || limit > 0)) {
            throw new IllegalArgumentException(
                    "An archive request names either process instance ids or query criteria (including a limit), not both");
        }
    }

    /** Starts a request builder. */
    public static Builder builder() {
        return new Builder();
    }

    /** The explicit process instance ids; empty when the request is a query. */
    public Set<String> processInstanceIds() {
        return processInstanceIds;
    }

    /** Only instances that finished at or after this instant, or {@code null}. */
    public Instant finishedAfter() {
        return finishedAfter;
    }

    /** Only instances that finished at or before this instant, or {@code null}. */
    public Instant finishedBefore() {
        return finishedBefore;
    }

    /** Only instances of these process definition keys; empty means all. */
    public Set<String> processDefinitionKeys() {
        return processDefinitionKeys;
    }

    /** Only instances of these tenants; empty means all. */
    public Set<String> tenantIds() {
        return tenantIds;
    }

    /** The maximum number of instances the batch takes, oldest finished first; {@code 0} means no limit. */
    public int limit() {
        return limit;
    }

    /** Builder of {@link ArchiveRequest}; not thread-safe. */
    public static final class Builder {
        private final Set<String> processInstanceIds = new LinkedHashSet<>();
        private Instant finishedAfter;
        private Instant finishedBefore;
        private final Set<String> processDefinitionKeys = new LinkedHashSet<>();
        private final Set<String> tenantIds = new LinkedHashSet<>();
        private int limit;

        private Builder() {}

        /** Archives exactly these process instances. */
        public Builder processInstanceIds(Collection<String> ids) {
            Objects.requireNonNull(ids, "ids");
            ids.forEach(id -> {
                if (id == null || id.isBlank()) {
                    throw new IllegalArgumentException("A process instance id must not be blank");
                }
            });
            this.processInstanceIds.addAll(ids);
            return this;
        }

        /** Only instances that finished at or after the instant. */
        public Builder finishedAfter(Instant instant) {
            this.finishedAfter = Objects.requireNonNull(instant, "instant");
            return this;
        }

        /** Only instances that finished at or before the instant. */
        public Builder finishedBefore(Instant instant) {
            this.finishedBefore = Objects.requireNonNull(instant, "instant");
            return this;
        }

        /** Only instances of these process definition keys. */
        public Builder processDefinitionKeys(Collection<String> keys) {
            this.processDefinitionKeys.addAll(Objects.requireNonNull(keys, "keys"));
            return this;
        }

        /** Only instances of these tenants. */
        public Builder tenantIds(Collection<String> ids) {
            this.tenantIds.addAll(Objects.requireNonNull(ids, "ids"));
            return this;
        }

        /** Takes at most this many instances, oldest finished first. */
        public Builder limit(int limit) {
            if (limit < 0) {
                throw new IllegalArgumentException("limit must not be negative, was " + limit);
            }
            this.limit = limit;
            return this;
        }

        /**
         * Builds the request.
         *
         * @return the request
         * @throws IllegalArgumentException if ids and query criteria (or a limit) are mixed
         */
        public ArchiveRequest build() {
            return new ArchiveRequest(this);
        }
    }
}
