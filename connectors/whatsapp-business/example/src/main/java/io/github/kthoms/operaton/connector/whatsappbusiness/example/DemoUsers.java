/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.whatsappbusiness.example;

import org.operaton.bpm.engine.IdentityService;
import org.operaton.bpm.engine.identity.Group;
import org.operaton.bpm.engine.identity.User;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/** Creates the demo users: alice and bob work at the front desk (group frontdesk) and call patients. */
@Component
public class DemoUsers implements ApplicationRunner {

    private final IdentityService identityService;

    public DemoUsers(IdentityService identityService) {
        this.identityService = identityService;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (identityService.createGroupQuery().groupId("frontdesk").count() == 0) {
            Group frontdesk = identityService.newGroup("frontdesk");
            frontdesk.setName("Front desk");
            frontdesk.setType("WORKFLOW");
            identityService.saveGroup(frontdesk);
        }
        for (String[] user : new String[][] {{"alice", "Alice", "Front desk"}, {"bob", "Bob", "Front desk"}}) {
            if (identityService.createUserQuery().userId(user[0]).count() == 0) {
                User created = identityService.newUser(user[0]);
                created.setFirstName(user[1]);
                created.setLastName(user[2]);
                created.setPassword(user[0]);
                identityService.saveUser(created);
                identityService.createMembership(user[0], "frontdesk");
            }
        }
    }
}
