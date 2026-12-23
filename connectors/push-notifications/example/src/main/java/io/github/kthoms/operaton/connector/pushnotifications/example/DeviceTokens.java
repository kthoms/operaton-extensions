/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pushnotifications.example;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.stereotype.Component;

/**
 * The shop's register of the devices of its customers: the device tokens the apps reported. A real shop keeps this in
 * its customer database; an in-memory map stands in for it here. Thread-safe.
 */
@Component
public class DeviceTokens {

    private final Map<String, List<String>> tokensByCustomer = new ConcurrentHashMap<>();

    /** Registers a device of a customer. */
    public void register(String customerId, String token) {
        tokensByCustomer
                .computeIfAbsent(customerId, id -> new CopyOnWriteArrayList<>())
                .add(token);
    }

    /** The devices of a customer; an {@link ArrayList}, so it can be a process variable. */
    public ArrayList<String> of(String customerId) {
        return new ArrayList<>(tokensByCustomer.getOrDefault(customerId, List.of()));
    }

    /** Forgets devices that the push provider reported as no longer registered. */
    public void remove(String customerId, Collection<String> tokens) {
        List<String> registered = tokensByCustomer.get(customerId);
        if (registered == null) {
            throw new IllegalStateException("Customer " + customerId + " has no registered devices to remove from");
        }
        registered.removeAll(tokens);
    }
}
