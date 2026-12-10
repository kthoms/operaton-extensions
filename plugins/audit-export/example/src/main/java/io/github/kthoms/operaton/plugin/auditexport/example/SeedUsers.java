/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.auditexport.example;

import org.operaton.bpm.engine.IdentityService;
import org.operaton.bpm.engine.identity.Group;
import org.operaton.bpm.engine.identity.User;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Creates the example's users: alice submits claims, bob (group managers) approves them. */
@Configuration
class SeedUsers {

    @Bean
    ApplicationRunner seedUsersRunner(IdentityService identity) {
        return args -> {
            user(identity, "alice");
            user(identity, "bob");
            if (identity.createGroupQuery().groupId("managers").count() == 0) {
                Group managers = identity.newGroup("managers");
                managers.setName("Managers");
                managers.setType("WORKFLOW");
                identity.saveGroup(managers);
                identity.createMembership("bob", "managers");
            }
        };
    }

    private static void user(IdentityService identity, String id) {
        if (identity.createUserQuery().userId(id).count() == 0) {
            User user = identity.newUser(id);
            user.setFirstName(id.substring(0, 1).toUpperCase() + id.substring(1));
            user.setPassword(id);
            identity.saveUser(user);
        }
    }
}
