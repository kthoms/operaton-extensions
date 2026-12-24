/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments.spring;

import io.github.kthoms.operaton.connector.payments.PaymentsPlugin;
import io.github.kthoms.operaton.connector.payments.inbound.PaymentsNotificationHandler;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Servlet endpoint of the provider notifications: {@code POST <path>/<connection>}. Reads the raw request stream (never
 * {@code getParameter*()}, which would consume a form body) and passes it with the headers to the {@link
 * PaymentsNotificationHandler}.
 */
@RestController
public class PaymentsNotificationController {

    private static final Logger LOG = LoggerFactory.getLogger(PaymentsNotificationController.class);

    private final PaymentsPlugin plugin;

    PaymentsNotificationController(PaymentsPlugin plugin) {
        this.plugin = plugin;
    }

    @PostMapping(
            "${operaton.extensions.connector.payments.notification.path:/operaton-payments/notifications}/{connection}")
    ResponseEntity<String> receive(@PathVariable("connection") String connection, HttpServletRequest http)
            throws IOException {
        if (http.getContentLengthLong() > PaymentsNotificationHandler.MAX_BODY_BYTES) {
            // declared too large: refuse before reading anything; chunked bodies (length -1) get the bounded read below
            LOG.warn(
                    "Payments: notification of {} declared bytes refused (limit {})",
                    http.getContentLengthLong(),
                    PaymentsNotificationHandler.MAX_BODY_BYTES);
            return ResponseEntity.status(413).contentType(MediaType.TEXT_PLAIN).body("body too large");
        }
        byte[] body;
        try (InputStream in = http.getInputStream()) {
            body = in.readNBytes(PaymentsNotificationHandler.MAX_BODY_BYTES + 1);
        }
        PaymentsNotificationHandler handler = plugin.notificationHandler().orElse(null);
        if (handler == null) {
            LOG.warn("Payments: notification answered 503, the process engine is not built yet");
            return ResponseEntity.status(503).contentType(MediaType.TEXT_PLAIN).body("not ready, retry");
        }
        Map<String, List<String>> headers = new LinkedHashMap<>();
        for (String name : Collections.list(http.getHeaderNames())) {
            headers.put(name, new ArrayList<>(Collections.list(http.getHeaders(name))));
        }
        PaymentsNotificationHandler.Response response = handler.handle(connection, headers, body);
        return ResponseEntity.status(response.status())
                .contentType(MediaType.TEXT_PLAIN)
                .body(response.body());
    }
}
