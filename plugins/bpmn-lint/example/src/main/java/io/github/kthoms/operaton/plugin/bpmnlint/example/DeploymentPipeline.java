/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.bpmnlint.example;

import java.io.IOException;
import java.io.InputStream;
import org.operaton.bpm.engine.RepositoryService;
import org.operaton.bpm.engine.repository.Deployment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * The deploy step of a delivery pipeline: deploys a BPMN file from the classpath. The lint plugin runs inside
 * {@code deploy()}; a model with errors makes it throw {@code BpmnLintException} and nothing is deployed.
 */
@Component
public class DeploymentPipeline {

    private final RepositoryService repositoryService;

    public DeploymentPipeline(RepositoryService repositoryService) {
        this.repositoryService = repositoryService;
    }

    /** @param resource classpath location, for example {@code bpmn/claim-intake.bpmn} */
    public Deployment deploy(String resource) {
        try (InputStream in = new ClassPathResource(resource).getInputStream()) {
            return repositoryService
                    .createDeployment()
                    .name("pipeline: " + resource)
                    .addInputStream(resource, in)
                    .deploy();
        } catch (IOException e) {
            throw new IllegalStateException("cannot read BPMN resource '" + resource + "'", e);
        }
    }
}
