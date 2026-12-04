/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.a2a.example;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * One application in two roles: the {@code product-brief} process delegates its research step to a remote
 * agent over A2A (outbound connector), and the processes {@code market-research} and {@code expense-approval}
 * are exposed as A2A skills (inbound endpoint). Out of the box the "remote" agent is this application itself,
 * so the example runs without a second system; point the connection at a real agent to replace it.
 */
@SpringBootApplication
public class ProductBriefApplication {

    public static void main(String[] args) {
        SpringApplication.run(ProductBriefApplication.class, args);
    }
}
