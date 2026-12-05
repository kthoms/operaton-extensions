/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.spring;

import io.github.kthoms.operaton.connector.cloudevents.inbound.CloudEventsHandler;
import io.github.kthoms.operaton.connector.cloudevents.inbound.DeliveryRequest;
import io.github.kthoms.operaton.connector.cloudevents.inbound.DeliveryResponse;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.Collections;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

/**
 * Servlet endpoint {@code <inbound.path>}; reads the raw request and delegates to the {@link CloudEventsHandler}. Every
 * HTTP method is routed to the handler, which answers {@code POST} and {@code OPTIONS} and refuses the rest with 405.
 */
@RestController
public class CloudEventsController {

    private final CloudEventsHandler handler;

    CloudEventsController(CloudEventsHandler handler) {
        this.handler = handler;
    }

    // OPTIONS must be listed: otherwise Spring answers it itself and the webhook validation handshake never arrives
    @RequestMapping(
            path = "${operaton.extensions.connector.cloudevents.inbound.path:/operaton-cloudevents}",
            method = {
                RequestMethod.GET,
                RequestMethod.HEAD,
                RequestMethod.POST,
                RequestMethod.PUT,
                RequestMethod.PATCH,
                RequestMethod.DELETE,
                RequestMethod.OPTIONS
            })
    ResponseEntity<String> receive(HttpServletRequest http) throws IOException {
        DeliveryRequest.Builder request = DeliveryRequest.builder().method(http.getMethod());
        for (String name : Collections.list(http.getHeaderNames())) {
            for (String value : Collections.list(http.getHeaders(name))) {
                request.header(name, value);
            }
        }
        // the raw stream, never getParameter*(): that would consume a form body
        if ("POST".equalsIgnoreCase(http.getMethod())) {
            request.body(handler.readBody(http.getInputStream()));
        }
        return respond(handler.handle(request.build()));
    }

    private static ResponseEntity<String> respond(DeliveryResponse response) {
        ResponseEntity.BodyBuilder builder =
                ResponseEntity.status(response.status()).contentType(MediaType.APPLICATION_JSON);
        response.headers().forEach(builder::header);
        return builder.body(response.body());
    }
}
