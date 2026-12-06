/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.mcp.example;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * One application in two MCP roles. An AI assistant starts a purchase request through the MCP tool
 * {@code request_purchase} (inbound). The {@code purchase-request} process then asks the finance MCP server
 * whether the amount fits the budget (outbound, the {@code mcp} connector); the finance server is this
 * application's own endpoint ({@code check_budget}), so the example needs no second system. Point the
 * connection {@code finance} at a real MCP server to replace it.
 */
@SpringBootApplication
public class PurchaseRequestApplication {

    public static void main(String[] args) {
        SpringApplication.run(PurchaseRequestApplication.class, args);
    }
}
