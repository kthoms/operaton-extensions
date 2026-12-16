/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.zendesk.example;

import java.util.Locale;
import java.util.Map;
import org.operaton.bpm.engine.RuntimeService;
import org.springframework.stereotype.Service;

/** Reports customer complaints. */
@Service
public class ComplaintService {

    public static final String PROCESS_KEY = "complaint-ticket";

    private final RuntimeService runtimeService;

    public ComplaintService(RuntimeService runtimeService) {
        this.runtimeService = runtimeService;
    }

    /**
     * Starts the complaint process.
     *
     * @param complaintId business key; also the Zendesk tag {@code complaint-<id>} that finds the ticket again
     * @param customerEmail the requester of the ticket
     * @param customerName the name of the requester
     * @param subject one line shown as the ticket subject
     * @param text what the customer wrote; the first comment of the ticket
     * @return the process instance id
     * @throws IllegalArgumentException when the complaint id has characters other than letters, digits,
     *     {@code _} and {@code -}: it is part of a Zendesk search query and of a Zendesk tag
     */
    public String report(String complaintId, String customerEmail, String customerName, String subject, String text) {
        if (complaintId == null || !complaintId.matches("[A-Za-z0-9_-]+")) {
            throw new IllegalArgumentException("The complaint id must consist of letters, digits, '_' and '-': it is"
                    + " part of a Zendesk search query and a Zendesk tag");
        }
        return runtimeService
                .startProcessInstanceByKey(
                        PROCESS_KEY,
                        complaintId,
                        Map.of(
                                "complaintId", complaintId,
                                // Zendesk lower-cases tags
                                "complaintTag", "complaint-" + complaintId.toLowerCase(Locale.ROOT),
                                "customerEmail", customerEmail,
                                "customerName", customerName,
                                "subject", subject,
                                "text", text))
                .getId();
    }
}
