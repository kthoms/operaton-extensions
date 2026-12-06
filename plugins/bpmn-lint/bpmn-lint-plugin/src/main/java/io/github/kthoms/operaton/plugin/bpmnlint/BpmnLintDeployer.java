/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.bpmnlint;

import java.io.ByteArrayInputStream;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import org.operaton.bpm.engine.ProcessEngineException;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.impl.persistence.deploy.Deployer;
import org.operaton.bpm.engine.impl.persistence.entity.DeploymentEntity;
import org.operaton.bpm.engine.impl.persistence.entity.ResourceEntity;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Pre-deployer: lints every BPMN resource of a new deployment (all of them together, so that call activities
 * resolve within the deployment) before the engine's own BPMN deployer parses it. It changes nothing in the
 * deployment; it logs the findings, informs the {@link LintReportListener} and throws {@link BpmnLintException} when
 * the report demands it. Immutable and thread-safe, provided the linter's rules and the listener are.
 */
public class BpmnLintDeployer implements Deployer {

    private static final Logger LOG = LoggerFactory.getLogger(BpmnLintDeployer.class);

    /** Resource suffixes the engine treats as BPMN ({@code ResourceSuffixes.BPMN_RESOURCE_SUFFIXES}). */
    static final String[] BPMN_SUFFIXES = {"bpmn20.xml", "bpmn"};

    private final BpmnLinter linter;
    private final boolean failOnError;
    private final boolean failOnWarning;
    private final LintReportListener listener;

    /**
     * @param failOnError reject the deployment when a finding has severity ERROR; when false, errors are only logged
     * @param failOnWarning reject the deployment when a finding has severity WARNING
     * @param listener may be null
     */
    public BpmnLintDeployer(
            BpmnLinter linter, boolean failOnError, boolean failOnWarning, LintReportListener listener) {
        if (linter == null) {
            throw new IllegalArgumentException("linter must not be null");
        }
        this.linter = linter;
        this.failOnError = failOnError;
        this.failOnWarning = failOnWarning;
        this.listener = listener;
    }

    @Override
    public void deploy(DeploymentEntity deployment) {
        if (!deployment.isNew()) {
            // linted when it was created; later cache reloads read the stored resources
            return;
        }
        Map<String, BpmnModelInstance> models = new LinkedHashMap<>();
        for (ResourceEntity resource : deployment.getResources().values()) {
            if (isBpmn(resource.getName())) {
                models.put(resource.getName(), parse(resource));
            }
        }
        if (models.isEmpty()) {
            return;
        }
        String tenantId = deployment.getTenantId();
        LintReport report = linter.lint(models, key -> isDeployed(key, tenantId));
        if (report.isEmpty()) {
            return;
        }
        boolean reject = (failOnError && report.hasErrors()) || (failOnWarning && report.hasWarnings());
        for (Finding finding : report.findings()) {
            if (reject && finding.severity() == Severity.ERROR) {
                LOG.error("{}", finding);
            } else {
                LOG.warn("{}", finding);
            }
        }
        if (listener != null) {
            listener.onReport(deployment.getName(), report);
        }
        if (reject) {
            throw new BpmnLintException(deployment.getName(), report);
        }
    }

    static boolean isBpmn(String resourceName) {
        if (resourceName == null) {
            return false;
        }
        String lower = resourceName.toLowerCase(Locale.ROOT);
        for (String suffix : BPMN_SUFFIXES) {
            if (lower.endsWith(suffix)) {
                return true;
            }
        }
        return false;
    }

    private static BpmnModelInstance parse(ResourceEntity resource) {
        try {
            return Bpmn.readModelFromStream(new ByteArrayInputStream(resource.getBytes()));
        } catch (RuntimeException e) {
            throw new ProcessEngineException(
                    "BPMN lint: cannot parse '" + resource.getName() + "': " + e.getMessage(), e);
        }
    }

    /** Whether a process definition with this key is deployed, for the deployment's tenant or without a tenant. */
    private static boolean isDeployed(String processKey, String tenantId) {
        var manager = Context.getCommandContext().getProcessDefinitionManager();
        return manager.findLatestProcessDefinitionByKeyAndTenantId(processKey, null) != null
                || (tenantId != null
                        && manager.findLatestProcessDefinitionByKeyAndTenantId(processKey, tenantId) != null);
    }
}
