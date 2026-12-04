/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.mockitohelpers.example;

import org.operaton.bpm.engine.IdentityService;
import org.operaton.bpm.engine.identity.Group;
import org.operaton.bpm.engine.identity.User;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * Creates the demo users on startup: alice (member of the group clerks, reviews applications) and bob
 * (reviews large loans); the password of each is the user id. Idempotent: existing users are kept.
 */
@Component
public class DemoUsers implements ApplicationRunner {

    private final IdentityService identityService;

    public DemoUsers(IdentityService identityService) {
        this.identityService = identityService;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (identityService.createGroupQuery().groupId("clerks").count() == 0) {
            Group clerks = identityService.newGroup("clerks");
            clerks.setName("Clerks");
            clerks.setType("WORKFLOW");
            identityService.saveGroup(clerks);
        }
        createUser("alice", "Alice", "Clerk");
        createUser("bob", "Bob", "Manager");
        if (identityService
                        .createUserQuery()
                        .userId("alice")
                        .memberOfGroup("clerks")
                        .count()
                == 0) {
            identityService.createMembership("alice", "clerks");
        }
    }

    private void createUser(String id, String firstName, String lastName) {
        if (identityService.createUserQuery().userId(id).count() == 0) {
            User user = identityService.newUser(id);
            user.setFirstName(firstName);
            user.setLastName(lastName);
            user.setPassword(id);
            identityService.saveUser(user);
        }
    }
}
