/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Structure copied from connectors/sms (SmsCallbackController.java) of this repository.
 */
package io.github.kthoms.operaton.connector.n8n.spring;

import io.github.kthoms.operaton.connector.n8n.CallbackConfig;
import io.github.kthoms.operaton.connector.n8n.N8nCallbackHandler;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.io.InputStream;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Servlet endpoint {@code ${operaton.extensions.connector.n8n.callback.path}}: reads the raw body,
 * at most {@link CallbackConfig#MAX_BODY_BYTES} bytes plus one, and passes it with the two signature
 * headers to the {@link N8nCallbackHandler}, which verifies the signature before it parses anything.
 */
@RestController
public class N8nCallbackController {

    private final N8nCallbackHandler handler;

    N8nCallbackController(N8nCallbackHandler handler) {
        this.handler = handler;
    }

    @PostMapping("${operaton.extensions.connector.n8n.callback.path:/operaton-n8n/callback}")
    ResponseEntity<String> receive(HttpServletRequest http) throws IOException {
        // the raw stream, never getParameter*(): that would consume a form body before the signature is checked
        byte[] body;
        try (InputStream in = http.getInputStream()) {
            body = in.readNBytes(CallbackConfig.MAX_BODY_BYTES + 1);
        }
        N8nCallbackHandler.Response response = handler.handle(
                http.getHeader(N8nCallbackHandler.TIMESTAMP_HEADER),
                http.getHeader(N8nCallbackHandler.SIGNATURE_HEADER),
                body);
        return ResponseEntity.status(response.status())
                .contentType(MediaType.APPLICATION_JSON)
                .body(response.body());
    }
}
