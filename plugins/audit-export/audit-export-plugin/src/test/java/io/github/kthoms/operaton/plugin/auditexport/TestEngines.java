/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.auditexport;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.authorization.Authorization;
import org.operaton.bpm.engine.authorization.Permissions;
import org.operaton.bpm.engine.authorization.Resources;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.model.bpmn.Bpmn;

/** Builds real embedded engines (H2) with the plugin, and drives user operations on them. Closes what it built. */
final class TestEngines implements AutoCloseable {

    private final List<ProcessEngine> engines = new ArrayList<>();

    /** A fresh in-memory database name, so engines of different tests never meet. */
    static String newDatabase() {
        return "audit" + UUID.randomUUID().toString().replace("-", "");
    }

    ProcessEngine build(String database, AuditExportPlugin plugin) {
        return build(database, plugin, cfg -> {});
    }

    ProcessEngine build(String database, AuditExportPlugin plugin, Consumer<ProcessEngineConfigurationImpl> tweak) {
        ProcessEngineConfigurationImpl cfg = new StandaloneInMemProcessEngineConfiguration();
        cfg.setProcessEngineName(database);
        cfg.setJdbcUrl("jdbc:h2:mem:" + database + ";DB_CLOSE_DELAY=-1");
        cfg.setDatabaseSchemaUpdate("true");
        cfg.setJobExecutorActivate(false);
        cfg.setHistory("full");
        cfg.setProcessEnginePlugins(List.of(plugin));
        tweak.accept(cfg);
        ProcessEngine engine = cfg.buildProcessEngine();
        engines.add(engine);
        return engine;
    }

    @Override
    public void close() {
        for (ProcessEngine engine : engines) {
            engine.close();
        }
    }

    /** Deploys a one-task process once per engine. */
    static void deployTaskProcess(ProcessEngine engine) {
        engine.getRepositoryService()
                .createDeployment()
                .addModelInstance(
                        "approval.bpmn",
                        Bpmn.createExecutableProcess("approval")
                                .startEvent()
                                .userTask("review")
                                .endEvent()
                                .done())
                .deploy();
    }

    /** As {@code user}: starts the process, claims and completes its task; yields several operation log rows. */
    static void runApproval(ProcessEngine engine, String user) {
        engine.getIdentityService().setAuthenticatedUserId(user);
        try {
            engine.getRuntimeService().startProcessInstanceByKey("approval");
            String taskId =
                    engine.getTaskService().createTaskQuery().singleResult().getId();
            engine.getTaskService().claim(taskId, user);
            engine.getTaskService().setPriority(taskId, 80);
            engine.getTaskService().complete(taskId);
        } finally {
            engine.getIdentityService().clearAuthentication();
        }
    }

    /** As {@code admin}: grants READ on every process definition to {@code grantee} (an authorization change). */
    static void grantRead(ProcessEngine engine, String admin, String grantee) {
        engine.getIdentityService().setAuthenticatedUserId(admin);
        try {
            Authorization authorization =
                    engine.getAuthorizationService().createNewAuthorization(Authorization.AUTH_TYPE_GRANT);
            authorization.setUserId(grantee);
            authorization.setResource(Resources.PROCESS_DEFINITION);
            authorization.setResourceId("*");
            authorization.addPermission(Permissions.READ);
            engine.getAuthorizationService().saveAuthorization(authorization);
        } finally {
            engine.getIdentityService().clearAuthentication();
        }
    }
}
