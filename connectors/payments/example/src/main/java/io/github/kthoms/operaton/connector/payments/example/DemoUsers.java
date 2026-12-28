/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments.example;

import org.operaton.bpm.engine.IdentityService;
import org.operaton.bpm.engine.identity.Group;
import org.operaton.bpm.engine.identity.User;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/** Creates the demo users: alice packs and ships orders (group warehouse), bob refunds by hand (group finance). */
@Component
public class DemoUsers implements ApplicationRunner {

    private final IdentityService identityService;

    public DemoUsers(IdentityService identityService) {
        this.identityService = identityService;
    }

    @Override
    public void run(ApplicationArguments args) {
        for (String[] user : new String[][] {{"alice", "Alice", "warehouse"}, {"bob", "Bob", "finance"}}) {
            String group = user[2];
            if (identityService.createGroupQuery().groupId(group).count() == 0) {
                Group created = identityService.newGroup(group);
                created.setName(group);
                created.setType("WORKFLOW");
                identityService.saveGroup(created);
            }
            if (identityService.createUserQuery().userId(user[0]).count() == 0) {
                User created = identityService.newUser(user[0]);
                created.setFirstName(user[1]);
                created.setLastName("Demo");
                created.setPassword(user[0]);
                identityService.saveUser(created);
                identityService.createMembership(user[0], group);
            }
        }
    }
}
