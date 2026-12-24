/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.confluence.example;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** Release notes example: a release gets exactly one Confluence page with its build report and the approval. */
@SpringBootApplication
public class ReleaseNotesApplication {

    public static void main(String[] args) {
        SpringApplication.run(ReleaseNotesApplication.class, args);
    }
}
