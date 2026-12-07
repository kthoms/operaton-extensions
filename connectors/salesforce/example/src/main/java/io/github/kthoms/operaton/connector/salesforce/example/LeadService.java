/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.salesforce.example;

import java.time.Clock;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import org.operaton.bpm.engine.RuntimeService;
import org.springframework.stereotype.Service;

/**
 * Starts the qualification of one web form submission; the form id is the business key and the
 * external id of the lead in Salesforce, so a re-submitted form updates the same lead.
 */
@Service
public class LeadService {

    /** A web form submission: who asks for which product with which budget. */
    public record WebForm(
            String formId,
            String firstName,
            String lastName,
            String email,
            String company,
            int employees,
            String product,
            long budget) {}

    private final RuntimeService runtimeService;

    public LeadService(RuntimeService runtimeService) {
        this.runtimeService = runtimeService;
    }

    /** @return the id of the started process instance */
    public String submit(WebForm form) {
        Map<String, Object> variables = new HashMap<>();
        variables.put("formId", form.formId());
        variables.put("firstName", form.firstName());
        variables.put("lastName", form.lastName());
        variables.put("email", form.email());
        variables.put("company", form.company());
        variables.put("employees", form.employees());
        variables.put("product", form.product());
        variables.put("budget", form.budget());
        // sales expects to close a qualified web lead within 90 days
        variables.put(
                "expectedCloseDate",
                LocalDate.now(Clock.systemUTC()).plusDays(90).toString());
        return runtimeService
                .startProcessInstanceByKey("lead-qualification", form.formId(), variables)
                .getId();
    }
}
