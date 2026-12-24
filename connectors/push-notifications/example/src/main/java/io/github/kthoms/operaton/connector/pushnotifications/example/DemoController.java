/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pushnotifications.example;

import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * The entry point of the demo: the shop's device register and the order system are plain beans, so this controller lets
 * a person register devices and ship orders with curl. Unauthenticated: for local runs only.
 */
@RestController
@RequestMapping("/demo")
public class DemoController {

    private final DeviceTokens deviceTokens;
    private final OrderShipments shipments;

    public DemoController(DeviceTokens deviceTokens, OrderShipments shipments) {
        this.deviceTokens = deviceTokens;
        this.shipments = shipments;
    }

    /** Request body of {@link #registerDevice}. */
    public record DeviceRegistration(String customer, String token) {}

    /** Registers a device token of a customer in the shop's register. */
    @PostMapping("/devices")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> registerDevice(@RequestBody DeviceRegistration registration) {
        try {
            deviceTokens.register(registration.customer(), registration.token());
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        } catch (DeviceTokens.RegisterRefusedException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, e.getMessage());
        }
        return Map.of("customer", registration.customer(), "devices", deviceTokens.of(registration.customer()));
    }

    /** The registered devices of a customer. */
    @GetMapping("/devices/{customer}")
    public List<String> devices(@PathVariable String customer) {
        return deviceTokens.of(customer);
    }

    /** Ships an order: starts the notification process for the customer's registered devices. */
    @PostMapping("/orders/{orderId}/shipped")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, String> shipped(@PathVariable String orderId, @RequestParam String customer) {
        var instance = shipments.shipped(orderId, customer);
        return Map.of("processInstanceId", instance.getId(), "orderId", orderId, "customer", customer);
    }
}
