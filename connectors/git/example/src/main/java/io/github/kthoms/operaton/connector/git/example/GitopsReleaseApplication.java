/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.git.example;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/** The example: a GitOps release with an approval, driven by the Git connector. */
@SpringBootApplication
public class GitopsReleaseApplication {

    public static void main(String[] args) {
        SpringApplication.run(GitopsReleaseApplication.class, args);
    }
}
