/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.keycloakadmin.example;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * ACME's IT service: the processes {@code employee-onboarding} and {@code employee-offboarding} keep the
 * Keycloak accounts of the employees in step with HR.
 */
@SpringBootApplication
public class EmployeeAccountsApplication {

    public static void main(String[] args) {
        SpringApplication.run(EmployeeAccountsApplication.class, args);
    }
}
