/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.kubernetesjob.example;

import org.operaton.bpm.engine.IdentityService;
import org.operaton.bpm.engine.identity.Group;
import org.operaton.bpm.engine.identity.User;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Seeds the users of the scenario: {@code alice} and {@code bob} (passwords equal to the names),
 * both in the group {@code operations} that reviews customer files that could not be processed.
 */
@Component
public class DemoUsers {

    static final String OPERATIONS = "operations";

    private final IdentityService identityService;

    public DemoUsers(IdentityService identityService) {
        this.identityService = identityService;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void seed() {
        if (identityService.createGroupQuery().groupId(OPERATIONS).count() == 0) {
            Group group = identityService.newGroup(OPERATIONS);
            group.setName("Operations");
            group.setType("WORKFLOW");
            identityService.saveGroup(group);
        }
        user("alice", "Alice", "Operator");
        user("bob", "Bob", "Data Steward");
    }

    private void user(String id, String firstName, String lastName) {
        if (identityService.createUserQuery().userId(id).count() > 0) {
            return;
        }
        User user = identityService.newUser(id);
        user.setFirstName(firstName);
        user.setLastName(lastName);
        user.setPassword(id);
        identityService.saveUser(user);
        identityService.createMembership(id, OPERATIONS);
    }
}
