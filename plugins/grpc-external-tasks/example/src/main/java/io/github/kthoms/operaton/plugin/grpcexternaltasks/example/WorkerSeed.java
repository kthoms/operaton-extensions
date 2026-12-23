/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.grpcexternaltasks.example;

import org.operaton.bpm.engine.AuthorizationService;
import org.operaton.bpm.engine.IdentityService;
import org.operaton.bpm.engine.authorization.Authorization;
import org.operaton.bpm.engine.authorization.Permissions;
import org.operaton.bpm.engine.authorization.Resources;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * Creates the engine user the gRPC worker runs as (its bearer token is set in application.yaml from GRPC_WORKER_TOKEN) and the least
 * authorization it needs: reading the order process, reading its instances and updating them, which is what
 * fetching, completing and failing external tasks require. Runs on every start and only creates what is
 * missing.
 */
@Component
class WorkerSeed implements ApplicationRunner {

    static final String WORKER = "worker";
    static final String GROUP = "warehouse";

    private final IdentityService identity;
    private final AuthorizationService authorization;

    WorkerSeed(IdentityService identity, AuthorizationService authorization) {
        this.identity = identity;
        this.authorization = authorization;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (identity.createGroupQuery().groupId(GROUP).count() == 0) {
            var group = identity.newGroup(GROUP);
            group.setName("Warehouse workers");
            identity.saveGroup(group);
        }
        if (identity.createUserQuery().userId(WORKER).count() == 0) {
            var user = identity.newUser(WORKER);
            user.setFirstName("Warehouse worker");
            // the worker authenticates with its bearer token, not with a password; the engine wants one anyway
            user.setPassword(java.util.UUID.randomUUID().toString());
            identity.saveUser(user);
            identity.createMembership(WORKER, GROUP);
        }
        boolean granted = authorization
                        .createAuthorizationQuery()
                        .groupIdIn(GROUP)
                        .resourceType(Resources.PROCESS_DEFINITION)
                        .resourceId("order-fulfilment")
                        .count()
                > 0;
        if (!granted) {
            Authorization grant = authorization.createNewAuthorization(Authorization.AUTH_TYPE_GRANT);
            grant.setGroupId(GROUP);
            grant.setResource(Resources.PROCESS_DEFINITION);
            grant.setResourceId("order-fulfilment");
            grant.addPermission(Permissions.READ);
            grant.addPermission(Permissions.READ_INSTANCE);
            grant.addPermission(Permissions.UPDATE_INSTANCE);
            authorization.saveAuthorization(grant);
        }
    }
}
