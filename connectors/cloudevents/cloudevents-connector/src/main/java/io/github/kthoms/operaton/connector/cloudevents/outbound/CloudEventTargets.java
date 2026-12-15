/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.outbound;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The named targets of one engine, each with its sender, the handler for after-commit failures and the
 * {@link AfterCommitDispatcher} that sends {@code AFTER_COMMIT} events. Owns the dispatcher's threads: {@link #close()}
 * it when the engine is closed. Thread-safe.
 */
public final class CloudEventTargets implements AutoCloseable {

    private final Map<String, CloudEventSender> senders;
    private final String defaultTarget;
    private final DeliveryFailureHandler failureHandler;
    private final AfterCommitDispatcher dispatcher;

    /**
     * @param targets the targets; names must be unique
     * @param defaultTarget the target used when a task names none; optional when exactly one target is configured,
     *     required to be one of the targets otherwise when set
     * @param failureHandler what to do when an after-commit delivery fails
     * @throws IllegalArgumentException for no target, a duplicate name or an unknown default
     */
    public CloudEventTargets(
            Collection<CloudEventTarget> targets, String defaultTarget, DeliveryFailureHandler failureHandler) {
        this(targets, defaultTarget, failureHandler, new AfterCommitDispatcher());
    }

    /**
     * @param targets the targets; names must be unique
     * @param defaultTarget the target used when a task names none
     * @param failureHandler what to do when an after-commit delivery fails
     * @param dispatcher the sender threads of {@code AFTER_COMMIT} deliveries; owned by this object from now on
     *     ({@link #close()} closes it, also when the arguments are invalid)
     * @throws IllegalArgumentException for no target, a duplicate name or an unknown default
     */
    public CloudEventTargets(
            Collection<CloudEventTarget> targets,
            String defaultTarget,
            DeliveryFailureHandler failureHandler,
            AfterCommitDispatcher dispatcher) {
        this.dispatcher = Objects.requireNonNull(dispatcher, "dispatcher");
        Map<String, CloudEventSender> built = new LinkedHashMap<>();
        try {
            this.senders = buildSenders(targets, defaultTarget, built);
        } catch (RuntimeException e) {
            built.values().forEach(CloudEventSender::close);
            dispatcher.close();
            throw e;
        }
        this.defaultTarget = resolveDefault(this.senders, defaultTarget);
        this.failureHandler = Objects.requireNonNull(failureHandler, "failureHandler");
    }

    private static Map<String, CloudEventSender> buildSenders(
            Collection<CloudEventTarget> targets, String defaultTarget, Map<String, CloudEventSender> byName) {
        for (CloudEventTarget target : targets) {
            CloudEventSender sender = new CloudEventSender(target);
            CloudEventSender previous = byName.put(target.name(), sender);
            if (previous != null) {
                // the map keeps the later sender; the earlier one is replaced and must be closed here
                previous.close();
                throw new IllegalArgumentException("CloudEvents target '%s' is defined twice".formatted(target.name()));
            }
        }
        if (byName.isEmpty()) {
            throw new IllegalArgumentException("at least one CloudEvents target is required");
        }
        if (defaultTarget != null && !defaultTarget.isBlank() && !byName.containsKey(defaultTarget)) {
            throw new IllegalArgumentException("the default CloudEvents target '%s' is not configured; known: %s"
                    .formatted(defaultTarget, byName.keySet()));
        }
        return Map.copyOf(byName);
    }

    private static String resolveDefault(Map<String, CloudEventSender> senders, String defaultTarget) {
        if (defaultTarget != null && !defaultTarget.isBlank()) {
            return defaultTarget;
        }
        return senders.size() == 1 ? senders.keySet().iterator().next() : null;
    }

    /** The target names. */
    public Set<String> names() {
        return senders.keySet();
    }

    /** The sender threads of {@code AFTER_COMMIT} deliveries. */
    public AfterCommitDispatcher dispatcher() {
        return dispatcher;
    }

    /**
     * Stops the after-commit sender threads (waiting for pending sends, bounded; abandoned events are reported), then
     * releases the HTTP clients' threads. Idempotent.
     */
    @Override
    public void close() {
        try {
            dispatcher.close();
        } catch (RuntimeException | Error primary) {
            // the resources are released whatever the drain threw; a failure of that does not hide the first one
            try {
                senders.values().forEach(CloudEventSender::close);
            } catch (RuntimeException | Error secondary) {
                primary.addSuppressed(secondary);
            }
            throw primary;
        }
        senders.values().forEach(CloudEventSender::close);
    }

    /** The handler for failed after-commit deliveries. */
    public DeliveryFailureHandler failureHandler() {
        return failureHandler;
    }

    /**
     * The sender of a target.
     *
     * @param name the target name, {@code null} or blank for the default target
     * @throws IllegalArgumentException when the name is unknown, or none is given and there is no default
     */
    public CloudEventSender get(String name) {
        String effective = name == null || name.isBlank() ? defaultTarget : name;
        if (effective == null) {
            throw new IllegalArgumentException(
                    "no CloudEvents target named and no default target; configured targets: %s"
                            .formatted(senders.keySet()));
        }
        CloudEventSender sender = senders.get(effective);
        if (sender == null) {
            throw new IllegalArgumentException(
                    "unknown CloudEvents target '%s'; configured targets: %s".formatted(effective, senders.keySet()));
        }
        return sender;
    }
}
