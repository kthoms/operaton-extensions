/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.archive.example;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** The document submission example: an uploaded ZIP is checked, extracted, reviewed and answered with a bundle. */
@SpringBootApplication
public class DocumentSubmissionApplication {

    public static void main(String[] args) {
        SpringApplication.run(DocumentSubmissionApplication.class, args);
    }
}
