/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge.connector;

import io.github.kthoms.operaton.connector.awseventbridge.outbound.EntryFailure;
import io.github.kthoms.operaton.connector.awseventbridge.outbound.PutEventsOutcome;
import io.github.kthoms.operaton.connector.awseventbridge.outbound.PutEventsResult;
import io.github.kthoms.operaton.connector.awseventbridge.outbound.ScheduleOutcome;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.operaton.connect.impl.AbstractConnectorResponse;

/**
 * The response of the connectors. Response parameters: {@code deliveryMode}; for put-events {@code events} (the
 * number of events) and, for {@code IMMEDIATE}, {@code failedEntryCount}, {@code eventIds} (a list with one id per
 * event, {@code null} for an event that was not accepted; absent when AWS confirmed the call without ids) and {@code
 * failedEntries} (a list of maps with {@code index} and {@code errorCode}); for schedule, for {@code IMMEDIATE},
 * {@code scheduleArn} (absent when AWS confirmed the schedule without a plain ARN).
 */
public final class OutboundResponse extends AbstractConnectorResponse {

    private final PutEventsOutcome putEvents;
    private final ScheduleOutcome schedule;

    OutboundResponse(PutEventsOutcome putEvents) {
        this.putEvents = putEvents;
        this.schedule = null;
    }

    OutboundResponse(ScheduleOutcome schedule) {
        this.putEvents = null;
        this.schedule = schedule;
    }

    @Override
    protected void collectResponseParameters(Map<String, Object> responseParameters) {
        if (putEvents != null) {
            responseParameters.put("deliveryMode", putEvents.mode().name());
            responseParameters.put("events", putEvents.events());
            PutEventsResult result = putEvents.result();
            if (result != null) {
                responseParameters.put("failedEntryCount", result.failures().size());
                if (result.confirmationReadable()) {
                    responseParameters.put("eventIds", result.eventIds());
                }
                if (!result.failures().isEmpty()) {
                    List<Map<String, Object>> failures = new ArrayList<>();
                    for (EntryFailure failure : result.failures()) {
                        Map<String, Object> entry = new LinkedHashMap<>();
                        entry.put("index", failure.index());
                        entry.put("errorCode", failure.errorCode());
                        failures.add(entry);
                    }
                    responseParameters.put("failedEntries", failures);
                }
            }
        } else {
            responseParameters.put("deliveryMode", schedule.mode().name());
            if (schedule.result() != null && schedule.result().scheduleArn() != null) {
                responseParameters.put("scheduleArn", schedule.result().scheduleArn());
            }
        }
    }
}
