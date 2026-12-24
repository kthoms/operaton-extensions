/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge.outbound;

import io.github.kthoms.operaton.connector.awseventbridge.AwsEventbridgeConfig;
import io.github.kthoms.operaton.connector.awseventbridge.AwsEventbridgeException;
import io.github.kthoms.operaton.connector.awseventbridge.AwsEventbridgeRegistry;
import io.github.kthoms.operaton.connector.awseventbridge.internal.Params;
import io.github.kthoms.operaton.connector.awseventbridge.internal.Values;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Turns the parameters of an {@code eventbridge-put-events} call (connector input parameters, or the input parameters of
 * the service task for the delegate) into events and puts them. Stateless and thread-safe.
 *
 * <table>
 *   <caption>Parameters</caption>
 *   <tr><td>{@code eventBus}</td><td>event bus name or ARN; default: the configured default bus, else the account's
 *       default bus</td></tr>
 *   <tr><td>{@code source}</td><td>required for a single event</td></tr>
 *   <tr><td>{@code detailType}</td><td>required for a single event</td></tr>
 *   <tr><td>{@code detail}</td><td>required for a single event: a JSON object as text, a map, or a Spin JSON value</td></tr>
 *   <tr><td>{@code resources}</td><td>list of ARNs, optional</td></tr>
 *   <tr><td>{@code time}</td><td>Instant, Date or ISO-8601 text with an offset, optional</td></tr>
 *   <tr><td>{@code traceHeader}</td><td>X-Ray trace header, optional</td></tr>
 *   <tr><td>{@code events}</td><td>several events instead of the single-event parameters: a list of maps with the keys
 *       {@code eventBus}, {@code source}, {@code detailType}, {@code detail}, {@code resources}, {@code time},
 *       {@code traceHeader}; at most {@code max-entries}</td></tr>
 *   <tr><td>{@code deliveryMode}</td><td>{@code AFTER_COMMIT} (default) or {@code IMMEDIATE}</td></tr>
 *   <tr><td>{@code entryFailure}</td><td>{@code FAIL} (default) or {@code REPORT}; only with {@code IMMEDIATE}</td></tr>
 * </table>
 */
public final class PutEventsAction {

    public static final String ID = "eventbridge-put-events";

    public static final String EVENT_BUS = "eventBus";
    public static final String SOURCE = "source";
    public static final String DETAIL_TYPE = "detailType";
    public static final String DETAIL = "detail";
    public static final String RESOURCES = "resources";
    public static final String TIME = "time";
    public static final String TRACE_HEADER = "traceHeader";
    public static final String EVENTS = "events";
    public static final String DELIVERY_MODE = "deliveryMode";
    public static final String ENTRY_FAILURE = "entryFailure";

    /** The parameters of one event, in documentation order. */
    public static final List<String> EVENT_PARAMETERS =
            List.of(EVENT_BUS, SOURCE, DETAIL_TYPE, DETAIL, RESOURCES, TIME, TRACE_HEADER);

    /** All parameter names, in documentation order. */
    public static final List<String> PARAMETERS = List.of(
            EVENT_BUS,
            SOURCE,
            DETAIL_TYPE,
            DETAIL,
            RESOURCES,
            TIME,
            TRACE_HEADER,
            EVENTS,
            DELIVERY_MODE,
            ENTRY_FAILURE);

    private static final Set<String> KNOWN = Set.copyOf(PARAMETERS);
    private static final Set<String> KNOWN_EVENT = Set.copyOf(EVENT_PARAMETERS);

    private PutEventsAction() {}

    /**
     * Builds and puts (or registers for after the commit) the events.
     *
     * @param registry the settings and the sender
     * @param parameters the parameters, see the class documentation
     * @param strict whether unknown parameters are an error (the connector) or ignored (the delegate, whose parameters
     *     are read from the task's local variables)
     * @throws AwsEventbridgeException for a missing or malformed parameter, a limit that is exceeded, or a failed
     *     {@link DeliveryMode#IMMEDIATE} call (an {@link AwsDeliveryException})
     */
    public static PutEventsOutcome execute(
            AwsEventbridgeRegistry registry, Map<String, Object> parameters, boolean strict) {
        Objects.requireNonNull(registry, "registry");
        Params params = new Params(ID, parameters);
        if (strict) {
            params.requireKnown(KNOWN);
        }
        DeliveryMode mode = params.enumValue(DELIVERY_MODE, DeliveryMode.class, DeliveryMode.AFTER_COMMIT);
        EntryFailureMode onEntryFailure =
                params.enumValue(ENTRY_FAILURE, EntryFailureMode.class, EntryFailureMode.FAIL);
        if (mode == DeliveryMode.AFTER_COMMIT && params.has(ENTRY_FAILURE)) {
            throw new AwsEventbridgeException(ID + ": parameter '" + ENTRY_FAILURE
                    + "' needs deliveryMode IMMEDIATE (entries that fail after the commit go to the failure handler)");
        }
        EventBatch batch = buildBatch(registry, params);
        if (mode == DeliveryMode.AFTER_COMMIT) {
            registry.sender().sendAfterCommit(batch);
            return new PutEventsOutcome(mode, batch.entries().size(), null);
        }
        PutEventsResult result = registry.sender().putEventsNow(batch);
        if (!result.failures().isEmpty() && onEntryFailure == EntryFailureMode.FAIL) {
            throw EventSender.partialFailure(result);
        }
        return new PutEventsOutcome(mode, batch.entries().size(), result);
    }

    /** Builds the events without sending them. */
    public static EventBatch buildBatch(AwsEventbridgeRegistry registry, Params params) {
        Limits limits = Limits.of(registry.config());
        AwsEventbridgeConfig config = registry.config();
        String defaultBus = config.getDefaultEventBus();
        List<EventEntry> entries = new ArrayList<>();
        List<Object> events = params.list(EVENTS, limits.maxEntries());
        if (events != null) {
            for (String single : EVENT_PARAMETERS) {
                if (params.has(single)) {
                    throw new AwsEventbridgeException(ID + ": parameter '" + EVENTS
                            + "' cannot be combined with the single-event parameter '" + single + "'");
                }
            }
            for (int i = 0; i < events.size(); i++) {
                Map<String, Object> map = Params.asMap(ID, EVENTS + "[" + i + "]", events.get(i));
                if (map == null) {
                    throw new AwsEventbridgeException(ID + ": " + EVENTS + "[" + i + "] must not be null");
                }
                Params entry = new Params(ID + " " + EVENTS + "[" + i + "]", map);
                entry.requireKnown(KNOWN_EVENT);
                entries.add(entry(entry, limits, defaultBus, config));
            }
        } else {
            entries.add(entry(params, limits, defaultBus, config));
        }
        try {
            return EventBatch.of(entries, limits);
        } catch (IllegalArgumentException e) {
            throw new AwsEventbridgeException(ID + ": " + e.getMessage(), Remote.redacted(e));
        }
    }

    private static EventEntry entry(Params params, Limits limits, String defaultBus, AwsEventbridgeConfig config) {
        String bus = params.text(EVENT_BUS);
        // a per-call bus is input: the same shape as the configured default, and the allowlist when there is one; the
        // value is never echoed
        if (bus != null && !AwsEventbridgeConfig.isEventBusName(bus)) {
            throw new AwsEventbridgeException(ID + ": parameter '" + EVENT_BUS + "' is not an event bus name or ARN");
        }
        if (bus != null && !config.isEventBusAllowed(bus)) {
            throw new AwsEventbridgeException(ID + ": the event bus is not on allowed-event-buses");
        }
        List<Object> resourceElements = params.list(RESOURCES, limits.maxResources());
        List<String> resources = new ArrayList<>();
        if (resourceElements != null) {
            for (Object element : resourceElements) {
                String text = element == null ? null : element.toString().trim();
                if (text == null || text.isEmpty()) {
                    throw new AwsEventbridgeException("parameter '" + RESOURCES + "' must not hold an empty element");
                }
                resources.add(text);
            }
        }
        Instant time = params.instant(TIME);
        String detail = Values.toText(DETAIL, params.raw(DETAIL));
        try {
            return new EventEntry(
                    bus != null ? bus : defaultBus,
                    params.requiredText(SOURCE),
                    params.requiredText(DETAIL_TYPE),
                    detail,
                    resources,
                    time,
                    params.text(TRACE_HEADER));
        } catch (IllegalArgumentException e) {
            throw new AwsEventbridgeException(ID + ": " + e.getMessage(), Remote.redacted(e));
        }
    }
}
