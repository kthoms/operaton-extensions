/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.a2a.spring;

import io.github.kthoms.operaton.connector.a2a.server.A2aHttpResponse;
import io.github.kthoms.operaton.connector.a2a.server.A2aServer;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

/**
 * Servlet endpoints of the A2A agent: the Agent Card at {@code /.well-known/agent-card.json} and the
 * JSON-RPC endpoint at {@code operaton.extensions.connector.a2a.server.path}. It reads the raw request
 * and delegates to the {@link A2aServer}.
 */
@RestController
public class A2aServerController {

    private final A2aServer server;
    private final String path;
    private final int maxRequestBytes;

    /**
     * Reads the path and the request size bound once: the auto-configuration validated them at startup, and a later
     * change of the bound properties bean must not lift the bound.
     */
    A2aServerController(A2aServer server, A2aConnectorProperties.Server config) {
        this.server = server;
        this.path = config.getPath();
        this.maxRequestBytes = config.getMaxRequestBytes();
    }

    @GetMapping(value = "/.well-known/agent-card.json")
    ResponseEntity<String> agentCard(HttpServletRequest http) {
        String endpoint = ServletUriComponentsBuilder.fromContextPath(http)
                .path(path)
                .build()
                .toUriString();
        return respond(server.agentCard(endpoint));
    }

    @PostMapping("${operaton.extensions.connector.a2a.server.path:/a2a}")
    ResponseEntity<String> rpc(HttpServletRequest http) throws IOException {
        byte[] body = http.getInputStream().readNBytes(maxRequestBytes + 1);
        if (body.length > maxRequestBytes) {
            return ResponseEntity.status(413)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(
                            "{\"error\":{\"code\":413,\"status\":\"INVALID_ARGUMENT\",\"message\":\"The request is larger than "
                                    + maxRequestBytes + " bytes\"}}");
        }
        Map<String, List<String>> headers = new LinkedHashMap<>();
        for (String name : Collections.list(http.getHeaderNames())) {
            headers.put(name, Collections.list(http.getHeaders(name)));
        }
        return respond(server.handle(new String(body, StandardCharsets.UTF_8), headers));
    }

    private static ResponseEntity<String> respond(A2aHttpResponse response) {
        ResponseEntity.BodyBuilder builder =
                ResponseEntity.status(response.status()).contentType(MediaType.APPLICATION_JSON);
        response.headers().forEach(builder::header);
        return builder.body(response.body());
    }
}
