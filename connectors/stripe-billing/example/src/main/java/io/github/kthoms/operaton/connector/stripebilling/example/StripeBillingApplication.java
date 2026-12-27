/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.stripebilling.example;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * A SaaS subscription lifecycle and an order shipment that captures an authorized payment. The Stripe account and the
 * delegates come from the connector's Spring Boot starter; see {@code application.yaml}.
 */
@SpringBootApplication
public class StripeBillingApplication {

    public static void main(String[] args) {
        SpringApplication.run(StripeBillingApplication.class, args);
    }
}
