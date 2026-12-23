/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.docusign.spring;

import io.github.kthoms.operaton.connector.docusign.DocusignConnectHandler;
import io.github.kthoms.operaton.connector.docusign.DocusignException;
import io.github.kthoms.operaton.connector.docusign.DocusignPlugin;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Servlet endpoint for DocuSign Connect: reads the raw request body (never {@code getParameter*()}, which would
 * consume it) up to one byte over the cap and hands it to the {@link DocusignConnectHandler}, which verifies the
 * signature before it parses anything.
 */
@RestController
public class DocusignConnectController {

    private static final Logger LOG = LoggerFactory.getLogger(DocusignConnectController.class);

    private final DocusignPlugin plugin;

    DocusignConnectController(DocusignPlugin plugin) {
        this.plugin = plugin;
    }

    @PostMapping(path = "${operaton.extensions.connector.docusign.connect.path:/operaton-docusign/connect}")
    ResponseEntity<String> receive(HttpServletRequest http) throws IOException {
        DocusignConnectHandler handler;
        try {
            handler = plugin.connectHandler();
        } catch (DocusignException e) {
            LOG.warn("DocuSign Connect delivery answered 503, the event is not processed: {}", e.getMessage());
            return json(503, "{\"result\":\"unavailable\",\"detail\":\"the Connect handler is not ready\"}");
        }
        Map<String, List<String>> headers = new LinkedHashMap<>();
        for (String name : Collections.list(http.getHeaderNames())) {
            headers.put(name, Collections.list(http.getHeaders(name)));
        }
        byte[] body;
        try (InputStream in = http.getInputStream()) {
            body = in.readNBytes(handler.maxBodyBytes() + 1);
        }
        DocusignConnectHandler.Response response = handler.handle(headers, body);
        return json(response.status(), response.body());
    }

    private static ResponseEntity<String> json(int status, String body) {
        return ResponseEntity.status(status)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body);
    }
}
