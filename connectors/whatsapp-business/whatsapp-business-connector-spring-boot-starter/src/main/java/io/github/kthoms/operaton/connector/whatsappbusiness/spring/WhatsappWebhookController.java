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

    private final WhatsappBusinessPlugin plugin;

    WhatsappWebhookController(WhatsappBusinessPlugin plugin) {
        this.plugin = plugin;
    }

    @GetMapping("${operaton.extensions.connector.whatsapp-business.webhook.path:/operaton-whatsapp-business/webhook}")
    ResponseEntity<String> verify(
            @RequestParam(name = "hub.mode", required = false) String mode,
            @RequestParam(name = "hub.verify_token", required = false) String token,
            @RequestParam(name = "hub.challenge", required = false) String challenge) {
        return answer(handler().verify(mode, token, challenge));
    }

    @PostMapping("${operaton.extensions.connector.whatsapp-business.webhook.path:/operaton-whatsapp-business/webhook}")
    ResponseEntity<String> receive(
            @RequestHeader(name = WhatsappWebhookHandler.SIGNATURE_HEADER, required = false) String signature,
            HttpServletRequest http)
            throws IOException {
        byte[] body;
        try (InputStream in = http.getInputStream()) {
            body = in.readNBytes(WhatsappWebhookHandler.MAX_BODY_BYTES + 1);
        }
        return answer(handler().receive(signature, body));
    }

    private WhatsappWebhookHandler handler() {
        return plugin.webhookHandler()
                .orElseThrow(() -> new IllegalStateException(
                        "The WhatsApp Business webhook is not ready: the process engine is not built yet or"
                                + " app-secret and webhook-verify-token are not set"));
    }

    private static ResponseEntity<String> answer(WhatsappWebhookHandler.Response response) {
        return ResponseEntity.status(response.status())
                .contentType(MediaType.TEXT_PLAIN)
                .body(response.body());
    }
}
