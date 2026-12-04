/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webhook.spring;

import io.github.kthoms.operaton.connector.webhook.WebhookHandler;
import io.github.kthoms.operaton.connector.webhook.WebhookRequest;
import io.github.kthoms.operaton.connector.webhook.WebhookResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.Collections;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/** Servlet endpoint {@code <base-path>/{route}}; reads the raw request and delegates to the {@link WebhookHandler}. */
@RestController
public class WebhookController {

    private final WebhookHandler handler;

    WebhookController(WebhookHandler handler) {
        this.handler = handler;
    }

    @PostMapping("${operaton.extensions.connector.webhook.base-path:/operaton-webhooks}/{route}")
    ResponseEntity<String> receive(@PathVariable("route") String routeId, HttpServletRequest http) throws IOException {
        WebhookRequest.Builder request = WebhookRequest.builder(routeId).method(http.getMethod());
        for (String name : Collections.list(http.getHeaderNames())) {
            for (String value : Collections.list(http.getHeaders(name))) {
                request.header(name, value);
            }
        }
        try {
            request.rawQuery(http.getQueryString());
        } catch (IllegalArgumentException e) {
            return respond(WebhookResponse.error(
                    400, "malformed_query", routeId, "the query string is malformed", null, Map.of()));
        }
        // the raw stream, never getParameter*(): that would consume a form body before the signature is checked
        request.body(handler.readBody(routeId, http.getInputStream()));
        return respond(handler.handle(request.build()));
    }

    private static ResponseEntity<String> respond(WebhookResponse response) {
        ResponseEntity.BodyBuilder builder =
                ResponseEntity.status(response.status()).contentType(MediaType.APPLICATION_JSON);
        response.headers().forEach(builder::header);
        return builder.body(response.body());
    }
}
