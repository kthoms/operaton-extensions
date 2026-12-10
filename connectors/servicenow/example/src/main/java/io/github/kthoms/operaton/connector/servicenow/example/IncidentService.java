/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.servicenow.example;

import java.util.Map;
import org.operaton.bpm.engine.RuntimeService;
import org.springframework.stereotype.Service;

/** Starts the incident process; the application's own entry point to it (a controller or a message listener would call this). */
@Service
public class IncidentService {

    public static final String PROCESS_KEY = "incident-to-servicenow";

    private final RuntimeService runtimeService;

    public IncidentService(RuntimeService runtimeService) {
        this.runtimeService = runtimeService;
    }

    /**
     * Starts the incident process.
     *
     * @param incidentId business key; also the {@code correlation_id} of the ServiceNow incident, which finds
     *     it again
     * @param title one line shown as the short description
     * @param severity shown in the short description, for example {@code SEV2}
     * @param urgency the ServiceNow urgency choice: {@code 1} (high), {@code 2} (medium) or {@code 3} (low)
     * @param onCallUser the sys_id of the {@code sys_user} record of the engineer on call (the incident's {@code assigned_to})
     * @param description what is known so far; line breaks are kept
     * @return the process instance id
     * @throws IllegalArgumentException when the incident id has characters other than letters, digits, {@code _}
     *     and {@code -}, or the urgency is not 1, 2 or 3
     */
    public String report(
            String incidentId, String title, String severity, String urgency, String onCallUser, String description) {
        if (incidentId == null || !incidentId.matches("[A-Za-z0-9_-]+")) {
            throw new IllegalArgumentException(
                    "The incident id must consist of letters, digits, '_' and '-': it is a query value in ServiceNow");
        }
        if (urgency == null || !urgency.matches("[123]")) {
            throw new IllegalArgumentException("The urgency must be 1, 2 or 3");
        }
        return runtimeService
                .startProcessInstanceByKey(
                        PROCESS_KEY,
                        incidentId,
                        Map.of(
                                "incidentId", incidentId,
                                "title", title,
                                "severity", severity,
                                "urgency", urgency,
                                "onCallUser", onCallUser,
                                "description", description))
                .getId();
    }
}
