/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.sms.spring;

import io.github.kthoms.operaton.connector.sms.callback.CallbackRequest;
import io.github.kthoms.operaton.connector.sms.callback.SmsCallbackHandler;
import io.github.kthoms.operaton.connector.sms.callback.SmsCallbackHttpServer;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

/** Servlet endpoint {@code <base-path>/{config}}: reads the raw request and passes it to the {@link SmsCallbackHandler}. */
@RestController
public class SmsCallbackController {

    private final SmsCallbackHandler handler;

    SmsCallbackController(SmsCallbackHandler handler) {
        this.handler = handler;
    }

    @RequestMapping(
            path = "${operaton.extensions.connector.sms.callback.base-path:/operaton-sms/callbacks}/{config}",
            method = {RequestMethod.GET, RequestMethod.POST})
    ResponseEntity<String> receive(@PathVariable("config") String config, HttpServletRequest http) throws IOException {
        Map<String, List<String>> headers = new LinkedHashMap<>();
        for (String name : Collections.list(http.getHeaderNames())) {
            headers.put(name, Collections.list(http.getHeaders(name)));
        }
        // the raw stream, never getParameter*(): that would consume a form body before the signature is checked
        byte[] body;
        try (InputStream in = http.getInputStream()) {
            body = in.readNBytes(SmsCallbackHttpServer.MAX_BODY_BYTES + 1);
        }
        SmsCallbackHandler.Response response;
        if (body.length > SmsCallbackHttpServer.MAX_BODY_BYTES) {
            response = new SmsCallbackHandler.Response(
                    413, "{\"result\":\"too_large\",\"detail\":\"the callback body exceeds 64 KiB\"}");
        } else {
            response = handler.handle(new CallbackRequest(
                    config,
                    http.getMethod(),
                    headers,
                    http.getQueryString(),
                    new String(body, StandardCharsets.UTF_8)));
        }
        return ResponseEntity.status(response.status())
                .contentType(MediaType.APPLICATION_JSON)
                .body(response.body());
    }
}
