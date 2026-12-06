/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jira.example;

import java.util.Map;
import org.operaton.bpm.engine.RuntimeService;
import org.springframework.stereotype.Service;

/** Reports incidents. */
@Service
public class IncidentService {

    public static final String PROCESS_KEY = "incident-ticket";

    private final RuntimeService runtimeService;

    public IncidentService(RuntimeService runtimeService) {
        this.runtimeService = runtimeService;
    }

    /**
     * Starts the incident process.
     *
     * @param incidentId business key; also the Jira label {@code incident-<id>} that finds the ticket again
     * @param title one line shown as the ticket summary
     * @param severity shown in the summary, for example {@code SEV2}
     * @param priority the Jira priority name, for example {@code High}
     * @param onCallAccountId the Jira account id of the engineer on call
     * @param description what is known so far; line breaks are kept
     * @return the process instance id
     * @throws IllegalArgumentException when the incident id has characters other than letters, digits,
     *     {@code _} and {@code -}: it is part of a JQL query and of a Jira label
     */
    public String report(
            String incidentId,
            String title,
            String severity,
            String priority,
            String onCallAccountId,
            String description) {
        if (incidentId == null || !incidentId.matches("[A-Za-z0-9_-]+")) {
            throw new IllegalArgumentException(
                    "The incident id must consist of letters, digits, '_' and '-': it is part of a JQL query and a Jira label");
        }
        return runtimeService
                .startProcessInstanceByKey(
                        PROCESS_KEY,
                        incidentId,
                        Map.of(
                                "incidentId", incidentId,
                                "title", title,
                                "severity", severity,
                                "priority", priority,
                                "onCallAccountId", onCallAccountId,
                                "description", description))
                .getId();
    }
}
