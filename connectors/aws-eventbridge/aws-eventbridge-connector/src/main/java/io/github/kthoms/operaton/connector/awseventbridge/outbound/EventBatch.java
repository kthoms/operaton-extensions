/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge.outbound;

import io.github.kthoms.operaton.connector.awseventbridge.AwsEventbridgeException;
import io.github.kthoms.operaton.connector.awseventbridge.internal.Json;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The events of one {@code PutEvents} call, checked against the {@link Limits} when created so that a bad call fails
 * when the task runs (and rolls the transaction back) rather than after the commit. Immutable.
 */
public final class EventBatch implements Outbound {

    private final List<EventEntry> entries;

    private EventBatch(List<EventEntry> entries) {
        this.entries = entries;
    }

    /**
     * Checks the entries and creates the batch.
     *
     * @throws AwsEventbridgeException when there is no entry or more than {@code maxEntries}, the entries total more
     *     than {@code maxRequestBytes}, an event lists more than {@code maxResources} resources or a resource that is
     *     no ARN, or a detail is not one JSON object within {@code maxDepth}
     */
    public static EventBatch of(List<EventEntry> entries, Limits limits) {
        if (entries == null || entries.isEmpty()) {
            throw new AwsEventbridgeException("PutEvents needs at least one event");
        }
        if (entries.size() > limits.maxEntries()) {
            throw new AwsEventbridgeException("PutEvents carries %d events, the limit is %d (max-entries)"
                    .formatted(entries.size(), limits.maxEntries()));
        }
        long total = 0;
        for (int i = 0; i < entries.size(); i++) {
            EventEntry entry = entries.get(i);
            if (entry.resources().size() > limits.maxResources()) {
                throw new AwsEventbridgeException("event %d lists %d resources, the limit is %d (max-resources)"
                        .formatted(i, entry.resources().size(), limits.maxResources()));
            }
            for (String resource : entry.resources()) {
                if (!resource.startsWith("arn:")
                        || resource.length() > 2048
                        || resource.chars().anyMatch(Character::isWhitespace)) {
                    throw new AwsEventbridgeException("event %d: every resource must be an ARN".formatted(i));
                }
            }
            total += entry.bytes();
            if (total > limits.maxRequestBytes()) {
                throw new AwsEventbridgeException("the events total more than %d bytes at event %d (max-request-bytes)"
                        .formatted(limits.maxRequestBytes(), i));
            }
        }
        for (int i = 0; i < entries.size(); i++) {
            Json.requireObject(entries.get(i).detail(), limits.maxDepth(), "the detail of event " + i);
        }
        return new EventBatch(List.copyOf(entries));
    }

    /** The events in call order. */
    public List<EventEntry> entries() {
        return entries;
    }

    @Override
    public String description() {
        return "PutEvents of " + entries.size() + " event(s)";
    }

    @Override
    public String logSummary() {
        Set<String> parts = new LinkedHashSet<>();
        for (EventEntry entry : entries) {
            parts.add(Remote.shown(entry.eventBus()) + "/" + Remote.shown(entry.source()) + "/"
                    + Remote.shown(entry.detailType()));
        }
        return description() + " (bus/source/detail-type: " + parts + ")";
    }

    @Override
    public String toString() {
        return "EventBatch[" + entries.size() + " events]";
    }
}
