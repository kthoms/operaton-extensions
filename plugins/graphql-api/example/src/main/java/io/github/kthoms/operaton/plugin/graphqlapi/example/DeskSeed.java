/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.graphqlapi.example;

import org.operaton.bpm.engine.AuthorizationService;
import org.operaton.bpm.engine.IdentityService;
import org.operaton.bpm.engine.authorization.Authorization;
import org.operaton.bpm.engine.authorization.Permission;
import org.operaton.bpm.engine.authorization.Permissions;
import org.operaton.bpm.engine.authorization.Resource;
import org.operaton.bpm.engine.authorization.Resources;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * Seeds the loan desk: alice is an underwriter and works on tasks, bob is a clerk who may only start
 * applications and report documents. The engine's authorization enforces the difference, also for
 * GraphQL. Runs on every start and only creates what is missing.
 */
@Component
class DeskSeed implements ApplicationRunner {

    private final IdentityService identity;
    private final AuthorizationService authorization;

    DeskSeed(IdentityService identity, AuthorizationService authorization) {
        this.identity = identity;
        this.authorization = authorization;
    }

    @Override
    public void run(ApplicationArguments args) {
        group("underwriters");
        group("clerks");
        user("alice", "Alice", "alice", "underwriters");
        user("bob", "Bob", "bob", "clerks");

        grant("underwriters", Resources.PROCESS_DEFINITION, Permissions.ALL);
        grant("underwriters", Resources.PROCESS_INSTANCE, Permissions.ALL);
        grant("underwriters", Resources.TASK, Permissions.ALL);
        grant("underwriters", Resources.USER, Permissions.READ);
        grant("underwriters", Resources.GROUP, Permissions.READ);
        grant(
                "clerks",
                Resources.PROCESS_DEFINITION,
                Permissions.READ,
                Permissions.READ_INSTANCE,
                Permissions.CREATE_INSTANCE,
                Permissions.UPDATE_INSTANCE);
        grant("clerks", Resources.PROCESS_INSTANCE, Permissions.READ, Permissions.CREATE, Permissions.UPDATE);
    }

    private void group(String id) {
        if (identity.createGroupQuery().groupId(id).count() == 0) {
            var group = identity.newGroup(id);
            group.setName(id);
            identity.saveGroup(group);
        }
    }

    private void user(String id, String firstName, String password, String group) {
        if (identity.createUserQuery().userId(id).count() == 0) {
            var user = identity.newUser(id);
            user.setFirstName(firstName);
            user.setEmail(id + "@example.org");
            user.setPassword(password);
            identity.saveUser(user);
            identity.createMembership(id, group);
        }
    }

    private void grant(String group, Resource resource, Permission... permissions) {
        boolean exists = authorization
                        .createAuthorizationQuery()
                        .groupIdIn(group)
                        .resourceType(resource)
                        .resourceId(Authorization.ANY)
                        .count()
                > 0;
        if (!exists) {
            Authorization a = authorization.createNewAuthorization(Authorization.AUTH_TYPE_GRANT);
            a.setGroupId(group);
            a.setResource(resource);
            a.setResourceId(Authorization.ANY);
            for (Permission p : permissions) {
                a.addPermission(p);
            }
            authorization.saveAuthorization(a);
        }
    }
}
