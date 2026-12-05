/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.chat.example;

import org.operaton.bpm.engine.IdentityService;
import org.operaton.bpm.engine.identity.Group;
import org.operaton.bpm.engine.identity.User;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/** Creates the demo users: alice requests, bob approves (group approvers). */
@Component
public class DemoUsers implements ApplicationRunner {

    private final IdentityService identityService;

    public DemoUsers(IdentityService identityService) {
        this.identityService = identityService;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (identityService.createGroupQuery().groupId("approvers").count() == 0) {
            Group approvers = identityService.newGroup("approvers");
            approvers.setName("Approvers");
            approvers.setType("WORKFLOW");
            identityService.saveGroup(approvers);
        }
        createUser("alice", "Alice", "Requester");
        createUser("bob", "Bob", "Approver");
        if (identityService
                        .createUserQuery()
                        .userId("bob")
                        .memberOfGroup("approvers")
                        .count()
                == 0) {
            identityService.createMembership("bob", "approvers");
        }
    }

    private void createUser(String id, String first, String last) {
        if (identityService.createUserQuery().userId(id).count() == 0) {
            User user = identityService.newUser(id);
            user.setFirstName(first);
            user.setLastName(last);
            user.setPassword(id);
            identityService.saveUser(user);
        }
    }
}
