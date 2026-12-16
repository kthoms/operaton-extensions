/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.datatransform.example;

import org.operaton.bpm.engine.RepositoryService;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * Deploys the process model together with its mapping and stylesheet in one deployment, under the resource names the
 * model uses ({@code mappings/vendor-to-internal.jsonata}). Spring Boot's auto-deployment names resources by their
 * full location (a file path, or a jar URL), which is no stable name to look a resource up by, so this is done in
 * code. Duplicate filtering keeps a restart from deploying the same files again.
 */
@Component
public class VendorOrderDeployer implements ApplicationRunner {

    private final RepositoryService repositoryService;

    public VendorOrderDeployer(RepositoryService repositoryService) {
        this.repositoryService = repositoryService;
    }

    @Override
    public void run(ApplicationArguments arguments) {
        repositoryService
                .createDeployment()
                .name("vendor-order-intake")
                .enableDuplicateFiltering(true)
                .addClasspathResource("bpmn/vendor-order-intake.bpmn")
                .addClasspathResource("mappings/vendor-to-internal.jsonata")
                .addClasspathResource("mappings/shipment-notice.xsl")
                .deploy();
    }
}
