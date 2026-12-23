/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.whatsappbusiness.spring;

import io.github.kthoms.operaton.connector.whatsappbusiness.WhatsappBusinessPlugin;
import io.github.kthoms.operaton.connector.whatsappbusiness.inbound.WhatsappWebhookHandler;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.io.InputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Servlet endpoint of the Meta webhook: GET answers the verification handshake, POST takes a signed delivery. Reads the
 * raw request stream (never {@code getParameter*()}) and passes it to the {@link WhatsappWebhookHandler}.
 */
@RestController
public class WhatsappWebhookController {

    private static final Logger LOG = LoggerFactory.getLogger(WhatsappWebhookController.class);

    private final WhatsappBusinessPlugin plugin;

    WhatsappWebhookController(WhatsappBusinessPlugin plugin) {
        this.plugin = plugin;
    }

    @GetMapping("${operaton.extensions.connector.whatsapp-business.webhook.path:/operaton-whatsapp-business/webhook}")
    ResponseEntity<String> verify(
            @RequestParam(name = "hub.mode", required = false) String mode,
            @RequestParam(name = "hub.verify_token", required = false) String token,
            @RequestParam(name = "hub.challenge", required = false) String challenge) {
        WhatsappWebhookHandler handler = handler();
        return handler == null ? notReady() : answer(handler.verify(mode, token, challenge));
    }

    @PostMapping("${operaton.extensions.connector.whatsapp-business.webhook.path:/operaton-whatsapp-business/webhook}")
    ResponseEntity<String> receive(
            @RequestHeader(name = WhatsappWebhookHandler.SIGNATURE_HEADER, required = false) String signature,
            HttpServletRequest http)
            throws IOException {
        if (http.getContentLengthLong() > WhatsappWebhookHandler.MAX_BODY_BYTES) {
            // declared too large: refuse before reading anything; chunked bodies (length -1) get the bounded read below
            LOG.warn(
                    "WhatsApp Business: webhook delivery of {} declared bytes refused (limit {})",
                    http.getContentLengthLong(),
                    WhatsappWebhookHandler.MAX_BODY_BYTES);
            return ResponseEntity.status(413).contentType(MediaType.TEXT_PLAIN).body("body too large");
        }
        byte[] body;
        try (InputStream in = http.getInputStream()) {
            body = in.readNBytes(WhatsappWebhookHandler.MAX_BODY_BYTES + 1);
        }
        WhatsappWebhookHandler handler = handler();
        return handler == null ? notReady() : answer(handler.receive(signature, body));
    }

    /** The handler, or {@code null} while the process engine is not built yet. */
    private WhatsappWebhookHandler handler() {
        return plugin.webhookHandler().orElse(null);
    }

    /**
     * The engine is still starting (the handler exists once it is built; the start fails when app-secret or
     * webhook-verify-token is missing): Meta retries a 503.
     */
    private static ResponseEntity<String> notReady() {
        LOG.warn("WhatsApp Business: webhook request answered 503, the process engine is not built yet");
        return ResponseEntity.status(503).contentType(MediaType.TEXT_PLAIN).body("not ready, retry");
    }

    private static ResponseEntity<String> answer(WhatsappWebhookHandler.Response response) {
        return ResponseEntity.status(response.status())
                .contentType(MediaType.TEXT_PLAIN)
                .body(response.body());
    }
}
