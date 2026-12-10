/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Ported from https://github.com/camunda-community-hub/camunda-7-migration/blob/ff21fbc4591b60189ebd7649f940bef5f1f3414c/camunda-bpm-migration/src/main/java/org/camunda/bpm/extension/migration/ProcessDefinitionFinder.java (Apache-2.0)
 * Changes: adapted to org.operaton, plain loops instead of the generic setter helpers, the deployment id and tenant are applied, latest version, ambiguous or empty matches fail with the spec in the message, deployments may match several.
 */
package io.github.kthoms.operaton.plugin.processmigration;

import io.github.kthoms.operaton.plugin.processmigration.plan.DeploymentSpec;
import io.github.kthoms.operaton.plugin.processmigration.plan.ProcessDefinitionSpec;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import org.operaton.bpm.engine.RepositoryService;
import org.operaton.bpm.engine.repository.Deployment;
import org.operaton.bpm.engine.repository.DeploymentQuery;
import org.operaton.bpm.engine.repository.ProcessDefinition;
import org.operaton.bpm.engine.repository.ProcessDefinitionQuery;

/** Resolves a {@link ProcessDefinitionSpec} to exactly one deployed process definition. */
public class ProcessDefinitionFinder {

    private final RepositoryService repositoryService;

    public ProcessDefinitionFinder(RepositoryService repositoryService) {
        this.repositoryService = repositoryService;
    }

    /**
     * @return the one definition the spec selects
     * @throws ProcessMigrationException when the spec matches none or several definitions
     */
    public ProcessDefinition find(ProcessDefinitionSpec spec) {
        List<ProcessDefinition> matches = new ArrayList<>();
        if (spec.deploymentSpec() == null) {
            matches.addAll(query(spec).list());
        } else {
            for (Deployment deployment : deployments(spec.deploymentSpec())) {
                matches.addAll(query(spec).deploymentId(deployment.getId()).list());
            }
        }
        if (matches.isEmpty()) {
            throw new ProcessMigrationException("no process definition matches " + spec);
        }
        if (matches.size() > 1) {
            throw new ProcessMigrationException(matches.size() + " process definitions match " + spec
                    + " (versions "
                    + matches.stream().map(d -> String.valueOf(d.getVersion())).toList()
                    + "): narrow the spec with a version, a version tag or latest");
        }
        return matches.get(0);
    }

    private ProcessDefinitionQuery query(ProcessDefinitionSpec spec) {
        ProcessDefinitionQuery query =
                repositoryService.createProcessDefinitionQuery().processDefinitionKey(spec.processDefinitionKey());
        if (spec.versionTag() != null) {
            query.versionTag(spec.versionTag());
        }
        if (spec.processDefinitionVersion() != null) {
            query.processDefinitionVersion(spec.processDefinitionVersion());
        }
        if (spec.latest()) {
            query.latestVersion();
        }
        if (spec.tenantId() != null) {
            query.tenantIdIn(spec.tenantId());
        }
        return query;
    }

    private List<Deployment> deployments(DeploymentSpec spec) {
        DeploymentQuery query = repositoryService.createDeploymentQuery();
        if (spec.id() != null) {
            query.deploymentId(spec.id());
        }
        if (spec.name() != null) {
            query.deploymentName(spec.name());
        }
        if (spec.source() != null) {
            query.deploymentSource(spec.source());
        }
        if (spec.tenantId() != null) {
            query.tenantIdIn(spec.tenantId());
        }
        if (spec.earliestDeployment() != null) {
            query.deploymentAfter(toDate(spec.earliestDeployment()));
        }
        if (spec.latestDeployment() != null) {
            query.deploymentBefore(toDate(spec.latestDeployment()));
        }
        return query.list();
    }

    private static Date toDate(ZonedDateTime time) {
        return Date.from(time.toInstant());
    }
}
