/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.shopify.example;

import io.github.kthoms.operaton.connector.shopify.ShopifyRegistry;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * Receives Shopify's {@code orders/create} webhook and starts the order fulfilment. Nothing is stored before
 * the call is known to come from Shopify: the body is read up to {@link #MAX_BODY_BYTES} (a larger one is
 * answered with 413), its {@code X-Shopify-Hmac-Sha256} signature is checked with the connector's {@code
 * verifyWebhook} operation and the shop's client secret, and a forged call is answered with 401 without
 * starting a process instance. The bytes are verified exactly as received, because the signature covers
 * exactly those bytes. An authentic call starts the process with the order's global id and is answered with
 * 200 before any Shopify call is made (those run in their own jobs).
 *
 * <p>The signature proves that Shopify sent the body, not that this is the first time it arrives: Shopify
 * retries a delivery, and whoever captured a genuine delivery can send it again with any {@code
 * X-Shopify-Webhook-Id}, which the signature does not cover. The {@code X-Shopify-Topic} header is not signed either, so it is checked
 * against the expected topic and the body's id must be an order's global id. The business key is built from the
 * signed order id ({@code orders/create:gid://shopify/Order/…}), and a
 * second delivery for the same order is acknowledged as a duplicate without starting a second fulfilment.
 * The check and the start run under one lock, so two deliveries arriving at once in this application start
 * one instance; several instances of the application behind a load balancer need a shared unique constraint
 * instead (for example a table with the business key as primary key, written in the start transaction).
 */
@RestController
public class OrderWebhookController {

    static final String PROCESS = "order-fulfilment";
    static final String TOPIC = "orders/create";
    static final String ORDER_GID_PREFIX = "gid://shopify/Order/";

    /** Larger than any order webhook Shopify sends; a larger body is refused before it is read in full. */
    static final int MAX_BODY_BYTES = 1024 * 1024;

    private static final Logger LOG = LoggerFactory.getLogger(OrderWebhookController.class);

    private final Object startLock = new Object();
    private final ShopifyRegistry shops;
    private final RuntimeService runtimeService;
    private final HistoryService historyService;

    public OrderWebhookController(ShopifyRegistry shops, RuntimeService runtimeService, HistoryService historyService) {
        this.shops = shops;
        this.runtimeService = runtimeService;
        this.historyService = historyService;
    }

    @PostMapping(path = "/webhooks/shopify/orders-create", consumes = "application/json")
    public ResponseEntity<String> ordersCreate(
            HttpServletRequest request,
            @RequestHeader("X-Shopify-Hmac-Sha256") String hmac,
            @RequestHeader("X-Shopify-Shop-Domain") String shopDomain,
            @RequestHeader(value = "X-Shopify-Topic", required = false) String topic)
            throws IOException {
        if (request.getContentLengthLong() > MAX_BODY_BYTES) {
            return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE).body("too large");
        }
        byte[] body;
        try (InputStream in = request.getInputStream()) {
            body = in.readNBytes(MAX_BODY_BYTES + 1);
        }
        if (body.length > MAX_BODY_BYTES) {
            return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE).body("too large");
        }
        Map<String, Object> check = new HashMap<>();
        check.put("operation", "verifyWebhook");
        check.put("body", body);
        check.put("hmac", hmac);
        check.put("shopDomain", shopDomain);
        check.put("failOnInvalid", false);
        Map<String, Object> verdict = shops.execute(check, true);
        if (!Boolean.TRUE.equals(verdict.get("valid"))) {
            // the reason names the failed check, never the body or the secret
            LOG.warn("Rejected an orders/create webhook: {}", verdict.get("reason"));
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("rejected");
        }
        // the signature covers the body only: refuse a genuine delivery of another topic or resource
        if (!TOPIC.equals(topic)) {
            LOG.warn("Refused a webhook of topic {} on the {} endpoint", topic, TOPIC);
            return ResponseEntity.badRequest().body("unexpected topic");
        }
        Object orderId = verdict.get("resourceId");
        if (!(orderId instanceof String id) || !id.startsWith(ORDER_GID_PREFIX)) {
            return ResponseEntity.badRequest().body("no order admin_graphql_api_id in the body");
        }
        String businessKey = TOPIC + ":" + orderId;
        synchronized (startLock) {
            if (historyService
                            .createHistoricProcessInstanceQuery()
                            .processDefinitionKey(PROCESS)
                            .processInstanceBusinessKey(businessKey)
                            .count()
                    > 0) {
                LOG.info("A repeated orders/create delivery of {} was not started again", orderId);
                return ResponseEntity.ok("duplicate");
            }
            runtimeService.startProcessInstanceByKey(PROCESS, businessKey, Map.of("orderId", orderId));
        }
        return ResponseEntity.ok("accepted");
    }
}
