/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider.example;

import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * "Register customer in CRM": creates the customer in the CRM's REST API. The API token arrives as the input
 * parameter {@code crmApiToken} (<code>${secret('crm/api-token')}</code> in the model), a transient variable that is
 * never stored; the CRM's customer id is the result. An error answer of the CRM fails the job (retry, then incident).
 */
@Component("crmRegistration")
public class CrmRegistration implements JavaDelegate {

    private final RestClient crm;

    public CrmRegistration(@Value("${crm.base-url}") String crmBaseUrl) {
        // HTTP/1.1 (HttpURLConnection): the JDK client's cleartext HTTP/2 upgrade of a POST is not accepted by every
        // server
        this.crm = RestClient.builder()
                .baseUrl(crmBaseUrl)
                .requestFactory(new SimpleClientHttpRequestFactory())
                .build();
    }

    @Override
    public void execute(DelegateExecution execution) {
        String token = (String) execution.getVariable("crmApiToken");
        Map<?, ?> created = crm.post()
                .uri("/api/customers")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of(
                        "name", execution.getVariable("customerName"),
                        "email", execution.getVariable("customerEmail")))
                .retrieve()
                .body(Map.class);
        if (created == null || !(created.get("id") instanceof String id) || id.isBlank()) {
            throw new IllegalStateException("The CRM answered without a customer id for " + execution.getBusinessKey());
        }
        execution.setVariable("crmCustomerId", id);
    }
}
