/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awseventbridge.example;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * An order shipment driven through the Amazon EventBridge connector: starting a shipment schedules a one-off delivery
 * check with EventBridge Scheduler and, after the engine transaction committed, puts an {@code OrderShipped} event on
 * the event bus {@code orders}.
 */
@SpringBootApplication
public class ExampleApplication {

    public static void main(String[] args) {
        SpringApplication.run(ExampleApplication.class, args);
    }
}
