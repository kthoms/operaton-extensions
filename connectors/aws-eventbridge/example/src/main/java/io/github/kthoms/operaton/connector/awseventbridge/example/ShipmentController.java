/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge.example;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.regex.Pattern;
import org.operaton.bpm.engine.RuntimeService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * Starts the {@code order-shipment} process: {@code POST /shipments} with {@code {"orderId": "o-1", "carrier":
 * "parcel-post"}}. The delivery check is due {@value #CHECK_AFTER_DAYS} days from now.
 */
@RestController
public class ShipmentController {

    static final int CHECK_AFTER_DAYS = 3;

    /** The order id becomes part of the schedule name, which EventBridge Scheduler limits to these characters. */
    private static final Pattern ORDER_ID = Pattern.compile("[0-9A-Za-z._-]{1,40}");

    private final RuntimeService runtimeService;

    public ShipmentController(RuntimeService runtimeService) {
        this.runtimeService = runtimeService;
    }

    /** A shipment to start. */
    public record Shipment(String orderId, String carrier) {}

    /**
     * Starts the process for the shipment and returns the id of the process instance.
     *
     * @param shipment the order id (letters, digits, dot, underscore, hyphen, up to 40) and the carrier
     * @return the process instance id
     */
    @PostMapping("/shipments")
    public Map<String, String> start(@RequestBody Shipment shipment) {
        if (shipment.orderId() == null || !ORDER_ID.matcher(shipment.orderId()).matches()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "orderId must be 1 to 40 letters, digits, dots, underscores or hyphens");
        }
        if (shipment.carrier() == null
                || shipment.carrier().isBlank()
                || shipment.carrier().length() > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "carrier must be 1 to 100 characters");
        }
        String checkAt = Instant.now()
                .plus(Duration.ofDays(CHECK_AFTER_DAYS))
                .truncatedTo(ChronoUnit.SECONDS)
                .toString();
        String instanceId = runtimeService
                .startProcessInstanceByKey(
                        "order-shipment",
                        shipment.orderId(),
                        Map.of("orderId", shipment.orderId(), "carrier", shipment.carrier(), "checkAt", checkAt))
                .getId();
        return Map.of("processInstanceId", instanceId);
    }
}
