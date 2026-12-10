/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.servicenow.example;

import org.operaton.bpm.engine.IdentityService;
import org.operaton.bpm.engine.identity.Group;
import org.operaton.bpm.engine.identity.User;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/** Creates the demo users: alice reports, bob resolves (group engineers). */
@Component
public class DemoUsers implements ApplicationRunner {

    private final IdentityService identityService;

    public DemoUsers(IdentityService identityService) {
        this.identityService = identityService;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (identityService.createGroupQuery().groupId("engineers").count() == 0) {
            Group engineers = identityService.newGroup("engineers");
            engineers.setName("Engineers");
            engineers.setType("WORKFLOW");
            identityService.saveGroup(engineers);
        }
        createUser("alice", "Alice", "Reporter");
        createUser("bob", "Bob", "Engineer");
        if (identityService
                        .createUserQuery()
                        .userId("bob")
                        .memberOfGroup("engineers")
                        .count()
                == 0) {
            identityService.createMembership("bob", "engineers");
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
