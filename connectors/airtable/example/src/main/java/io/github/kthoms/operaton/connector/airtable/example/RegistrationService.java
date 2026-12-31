/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.airtable.example;

import java.util.HashMap;
import java.util.Map;
import org.operaton.bpm.engine.RuntimeService;
import org.springframework.stereotype.Service;

/**
 * Starts the registration of one attendee for one session of an event whose attendees and sessions
 * are kept in an Airtable base. The email address is the business key and the field the attendee
 * is upserted by, so a registration that is submitted twice (a double click, a retried web form)
 * updates the same attendee record instead of creating a second one.
 */
@Service
public class RegistrationService {

    /** A registration: who wants to attend which session. */
    public record Registration(String email, String name, String session) {}

    private final RuntimeService runtimeService;

    public RegistrationService(RuntimeService runtimeService) {
        this.runtimeService = runtimeService;
    }

    /** @return the id of the started process instance */
    public String submit(Registration registration) {
        Map<String, Object> variables = new HashMap<>();
        variables.put("email", registration.email());
        variables.put("name", registration.name());
        variables.put("session", registration.session());
        return runtimeService
                .startProcessInstanceByKey("event-registration", registration.email(), variables)
                .getId();
    }
}
