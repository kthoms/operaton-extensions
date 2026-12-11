/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.telegram.example;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** Order approvals over Telegram: the process asks in a chat, the press of a button answers it. */
@SpringBootApplication
public class OrderApprovalApplication {

    public static void main(String[] args) {
        SpringApplication.run(OrderApprovalApplication.class, args);
    }
}
