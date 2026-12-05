/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.example;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** The shop's fulfilment service: receives order and payment events, announces shipments and rejections. */
@SpringBootApplication
public class OrderFulfillmentApplication {

    public static void main(String[] args) {
        SpringApplication.run(OrderFulfillmentApplication.class, args);
    }
}
