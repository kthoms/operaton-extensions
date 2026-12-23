/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pushnotifications.example;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * The shop's register of the devices of its customers: the device tokens the apps reported. A real shop keeps this in
 * its customer database; an in-memory map stands in for it here. Thread-safe, bounded: a token is kept once per
 * customer, and the number of tokens per customer and of customers is capped.
 */
@Component
public class DeviceTokens {

    /** Most devices of one customer. */
    public static final int MAX_TOKENS_PER_CUSTOMER = 10;

    /** Most customers in the register. */
    public static final int MAX_CUSTOMERS = 1000;

    /** Longest accepted device token (the connector's own limit). */
    public static final int MAX_TOKEN_LENGTH = 4096;

    private final Map<String, Set<String>> tokensByCustomer = new ConcurrentHashMap<>();

    /** The reason a registration was refused: the demo controller answers 409 for it. */
    public static class RegisterRefusedException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        RegisterRefusedException(String message) {
            super(message);
        }
    }

    /**
     * Registers a device of a customer; a token the customer already has is kept once.
     *
     * @throws IllegalArgumentException the customer id or the token has an invalid format or length
     * @throws RegisterRefusedException a cap (devices per customer, customers) is reached
     */
    public void register(String customerId, String token) {
        if (customerId == null || !customerId.matches("[A-Za-z0-9._-]{1,64}")) {
            throw new IllegalArgumentException("customer must match [A-Za-z0-9._-]{1,64}");
        }
        if (token == null
                || token.isEmpty()
                || token.length() > MAX_TOKEN_LENGTH
                || token.chars().anyMatch(c -> c <= ' ' || c == 0x7f)) {
            throw new IllegalArgumentException(
                    "token must be 1 to " + MAX_TOKEN_LENGTH + " characters without whitespace or control characters");
        }
        synchronized (tokensByCustomer) {
            Set<String> tokens = tokensByCustomer.get(customerId);
            if (tokens == null) {
                if (tokensByCustomer.size() >= MAX_CUSTOMERS) {
                    throw new RegisterRefusedException(
                            "the register is full: at most " + MAX_CUSTOMERS + " customers in this demo");
                }
                tokens = new LinkedHashSet<>();
                tokensByCustomer.put(customerId, tokens);
            }
            if (!tokens.contains(token) && tokens.size() >= MAX_TOKENS_PER_CUSTOMER) {
                throw new RegisterRefusedException(
                        "at most " + MAX_TOKENS_PER_CUSTOMER + " devices per customer in this demo");
            }
            tokens.add(token);
        }
    }

    /** The devices of a customer in registration order; an {@link ArrayList}, so it can be a process variable. */
    public ArrayList<String> of(String customerId) {
        synchronized (tokensByCustomer) {
            Set<String> tokens = tokensByCustomer.get(customerId);
            return tokens == null ? new ArrayList<>() : new ArrayList<>(tokens);
        }
    }

    /** Forgets devices that the push provider reported as no longer registered. */
    public void remove(String customerId, Collection<String> tokens) {
        synchronized (tokensByCustomer) {
            Set<String> registered = tokensByCustomer.get(customerId);
            if (registered == null) {
                throw new IllegalStateException("Customer " + customerId + " has no registered devices to remove from");
            }
            registered.removeAll(tokens);
        }
    }
}
