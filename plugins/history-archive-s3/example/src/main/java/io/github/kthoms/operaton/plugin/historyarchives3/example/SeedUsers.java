/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyarchives3.example;

import org.operaton.bpm.engine.IdentityService;
import org.operaton.bpm.engine.authorization.Groups;
import org.operaton.bpm.engine.identity.Group;
import org.operaton.bpm.engine.identity.User;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * Creates the claims handler of the scenario: alice (password {@code alice}, throwaway demo credentials) in the group
 * {@code claims}, the candidate group of "Review claim", so the task is offered to her in Tasklist.
 */
@Component
public class SeedUsers implements ApplicationRunner {

    static final String CLAIMS_HANDLERS = "claims";

    private final IdentityService identityService;

    public SeedUsers(IdentityService identityService) {
        this.identityService = identityService;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (identityService.createGroupQuery().groupId(CLAIMS_HANDLERS).count() == 0) {
            Group handlers = identityService.newGroup(CLAIMS_HANDLERS);
            handlers.setName("Claims handlers");
            handlers.setType(Groups.GROUP_TYPE_WORKFLOW);
            identityService.saveGroup(handlers);
        }
        if (identityService.createUserQuery().userId("alice").count() == 0) {
            User alice = identityService.newUser("alice");
            alice.setFirstName("Alice");
            alice.setLastName("Demo");
            alice.setEmail("alice@example.org");
            alice.setPassword("alice");
            identityService.saveUser(alice);
            identityService.createMembership("alice", CLAIMS_HANDLERS);
        }
    }
}
