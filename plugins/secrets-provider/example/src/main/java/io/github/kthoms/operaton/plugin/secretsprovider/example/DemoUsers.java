/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.secretsprovider.example;

import org.operaton.bpm.engine.IdentityService;
import org.operaton.bpm.engine.identity.Group;
import org.operaton.bpm.engine.identity.User;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/** Creates the demo user alice (password alice) in the group sales, who makes the welcome calls. */
@Component
public class DemoUsers implements ApplicationRunner {

    private final IdentityService identityService;

    public DemoUsers(IdentityService identityService) {
        this.identityService = identityService;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (identityService.createGroupQuery().groupId("sales").count() == 0) {
            Group sales = identityService.newGroup("sales");
            sales.setName("Sales");
            sales.setType("WORKFLOW");
            identityService.saveGroup(sales);
        }
        if (identityService.createUserQuery().userId("alice").count() == 0) {
            User alice = identityService.newUser("alice");
            alice.setFirstName("Alice");
            alice.setLastName("Sales");
            alice.setPassword("alice");
            identityService.saveUser(alice);
        }
        if (identityService
                        .createUserQuery()
                        .userId("alice")
                        .memberOfGroup("sales")
                        .count()
                == 0) {
            identityService.createMembership("alice", "sales");
        }
    }
}
