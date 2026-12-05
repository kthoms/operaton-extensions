/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.amqp.example;

import org.operaton.bpm.engine.IdentityService;
import org.operaton.bpm.engine.identity.Group;
import org.operaton.bpm.engine.identity.User;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/** Creates the approver {@code alice} (password {@code alice}) in the group {@code approvers}, once. */
@Component
public class SeedUsers implements ApplicationRunner {

    private final IdentityService identityService;

    SeedUsers(IdentityService identityService) {
        this.identityService = identityService;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (identityService.createGroupQuery().groupId("approvers").count() == 0) {
            Group group = identityService.newGroup("approvers");
            group.setName("Approvers");
            group.setType("WORKFLOW");
            identityService.saveGroup(group);
        }
        if (identityService.createUserQuery().userId("alice").count() == 0) {
            User alice = identityService.newUser("alice");
            alice.setFirstName("Alice");
            alice.setLastName("Approver");
            alice.setPassword("alice");
            identityService.saveUser(alice);
            identityService.createMembership("alice", "approvers");
        }
    }
}
