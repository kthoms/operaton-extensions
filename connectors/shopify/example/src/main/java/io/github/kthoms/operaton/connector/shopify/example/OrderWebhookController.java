/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.shopify.example;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.history.HistoricProcessInstance;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * Receives Shopify's {@code orders/create} webhook and starts the order fulfilment with the raw body. The
 * body is kept as the bytes Shopify sent, because the signature covers exactly those bytes; the first task
 * of the process verifies it within this request, so a forged call is answered with 401 and an authentic
 * one with 200 before any Shopify call is made (those run in their own jobs). The webhook id is the
 * business key: Shopify sends the same id again when it retries a delivery, and a delivery whose id was
 * already verified is acknowledged without starting a second fulfilment.
 */
@RestController
public class OrderWebhookController {

    static final String PROCESS = "order-fulfilment";

    private final RuntimeService runtimeService;
    private final HistoryService historyService;

    public OrderWebhookController(RuntimeService runtimeService, HistoryService historyService) {
        this.runtimeService = runtimeService;
        this.historyService = historyService;
    }

    @PostMapping(path = "/webhooks/shopify/orders-create", consumes = "application/json")
    public ResponseEntity<String> ordersCreate(
            @RequestBody byte[] body,
            @RequestHeader("X-Shopify-Hmac-Sha256") String hmac,
            @RequestHeader("X-Shopify-Shop-Domain") String shopDomain,
            @RequestHeader("X-Shopify-Webhook-Id") String webhookId) {
        if (alreadyVerified(webhookId)) {
            return ResponseEntity.ok("duplicate");
        }
        Map<String, Object> variables = new HashMap<>();
        variables.put("webhookBody", body);
        variables.put("webhookHmac", hmac);
        variables.put("webhookShopDomain", shopDomain);
        ProcessInstance instance = runtimeService.startProcessInstanceByKey(PROCESS, webhookId, variables);
        if (verified(instance.getId())) {
            return ResponseEntity.ok("accepted");
        }
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("rejected");
    }

    /** Whether an earlier delivery with this webhook id passed the signature check. */
    private boolean alreadyVerified(String webhookId) {
        List<String> ids = historyService
                .createHistoricProcessInstanceQuery()
                .processDefinitionKey(PROCESS)
                .processInstanceBusinessKey(webhookId)
                .list()
                .stream()
                .map(HistoricProcessInstance::getId)
                .toList();
        return !ids.isEmpty()
                && historyService
                                .createHistoricVariableInstanceQuery()
                                .processInstanceIdIn(ids.toArray(String[]::new))
                                .variableValueEquals("shopifyWebhookValid", true)
                                .count()
                        > 0;
    }

    private boolean verified(String processInstanceId) {
        return historyService
                        .createHistoricVariableInstanceQuery()
                        .processInstanceId(processInstanceId)
                        .variableValueEquals("shopifyWebhookValid", true)
                        .count()
                > 0;
    }
}
