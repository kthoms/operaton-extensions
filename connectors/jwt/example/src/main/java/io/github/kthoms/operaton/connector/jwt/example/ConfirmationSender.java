/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.jwt.example;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Sends the confirmation to the partner, authenticated with the token the {@code jwt-sign} task
 * issued ({@code Authorization: Bearer ...}). A failed delivery throws, so the job fails, is retried
 * and ends as an incident; the token is never written to the log or the exception.
 */
@Component("confirmationSender")
public class ConfirmationSender implements JavaDelegate {

    private final HttpClient http =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final ObjectMapper json = new ObjectMapper();
    private final URI confirmationUrl;

    public ConfirmationSender(@Value("${partner.confirmation-url}") String confirmationUrl) {
        this.confirmationUrl = URI.create(confirmationUrl);
    }

    @Override
    public void execute(DelegateExecution execution) throws IOException, InterruptedException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("orderId", execution.getVariable("orderId"));
        body.put("status", "confirmed");
        body.put("callbackId", execution.getVariable("callbackId"));
        HttpRequest request = HttpRequest.newBuilder(confirmationUrl)
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + execution.getVariable("confirmationToken"))
                .POST(HttpRequest.BodyPublishers.ofString(toJson(body)))
                .build();
        HttpResponse<Void> response = http.send(request, HttpResponse.BodyHandlers.discarding());
        if (response.statusCode() / 100 != 2) {
            throw new IllegalStateException("The partner refused the confirmation of order "
                    + execution.getVariable("orderId") + ": HTTP " + response.statusCode());
        }
    }

    private String toJson(Map<String, Object> body) {
        try {
            return json.writeValueAsString(body);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("The confirmation cannot be written as JSON", e);
        }
    }
}
