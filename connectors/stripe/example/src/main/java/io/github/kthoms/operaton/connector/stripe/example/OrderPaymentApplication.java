/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.stripe.example;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * A webshop's order payment: customer, payment intent, wait for the payment, optional refund. The Stripe accounts
 * and delegates come from the connector's Spring Boot starter; see {@code application.yaml}.
 */
@SpringBootApplication
public class OrderPaymentApplication {

    public static void main(String[] args) {
        SpringApplication.run(OrderPaymentApplication.class, args);
    }
}
