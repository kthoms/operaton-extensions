/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.notion.example;

import java.util.Map;
import org.operaton.bpm.engine.RuntimeService;
import org.springframework.stereotype.Service;

/** Starts the escalation process; the application's own entry point to it (a controller or a message listener would call this). */
@Service
public class EscalationService {

    public static final String PROCESS_KEY = "escalation-to-notion";

    private final RuntimeService runtimeService;

    public EscalationService(RuntimeService runtimeService) {
        this.runtimeService = runtimeService;
    }

    /**
     * Starts the escalation process.
     *
     * @param ticketId business key; also the {@code Ticket} property of the Notion page, which finds the page
     *     again when the same escalation is reported twice or a retry repeats the create call
     * @param title one line shown as the page title
     * @param severity the option of the {@code Severity} select property, for example {@code High}
     * @param description what is known so far; becomes the text of the page
     * @return the process instance id
     * @throws IllegalArgumentException when the ticket id is blank
     */
    public String escalate(String ticketId, String title, String severity, String description) {
        if (ticketId == null || ticketId.isBlank()) {
            throw new IllegalArgumentException("The ticket id must not be blank: it identifies the Notion page");
        }
        return runtimeService
                .startProcessInstanceByKey(
                        PROCESS_KEY,
                        ticketId,
                        Map.of(
                                "ticketId", ticketId,
                                "title", title,
                                "severity", severity,
                                "description", description))
                .getId();
    }
}
