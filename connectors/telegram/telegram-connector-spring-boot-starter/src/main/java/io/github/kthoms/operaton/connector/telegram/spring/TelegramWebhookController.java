/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram.spring;

import io.github.kthoms.operaton.connector.telegram.TelegramConnectorPlugin;
import io.github.kthoms.operaton.connector.telegram.inbound.TelegramWebhookHandler;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** Servlet endpoint {@code <base-path>/{bot}}: reads the raw request and hands it to the bot's webhook handler. */
@RestController
class TelegramWebhookController {

    private final TelegramConnectorPlugin plugin;

    TelegramWebhookController(TelegramConnectorPlugin plugin) {
        this.plugin = plugin;
    }

    @PostMapping("${operaton.extensions.connector.telegram.webhook.base-path:/telegram/webhook}/{bot}")
    ResponseEntity<String> receive(
            @PathVariable("bot") String bot,
            @RequestHeader(name = TelegramWebhookHandler.SECRET_HEADER, required = false) String secret,
            HttpServletRequest http)
            throws IOException {
        TelegramWebhookHandler handler = plugin.webhookHandler(bot).orElse(null);
        if (handler == null) {
            return ResponseEntity.status(404).contentType(MediaType.TEXT_PLAIN).body("no webhook for this bot");
        }
        // one byte more than allowed, so that an oversized body is detected without reading all of it
        byte[] body = http.getInputStream().readNBytes(TelegramWebhookHandler.MAX_BODY_BYTES + 1);
        TelegramWebhookHandler.Response response = handler.handle(secret, body);
        return ResponseEntity.status(response.status())
                .contentType(MediaType.TEXT_PLAIN)
                .body(response.message());
    }
}
