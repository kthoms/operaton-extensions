/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.edi.example;

import org.operaton.bpm.engine.IdentityService;
import org.operaton.bpm.engine.identity.Group;
import org.operaton.bpm.engine.identity.User;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Creates the example's users once: alice and bob (group {@code sales}) work the user tasks of the order intake,
 * and the admin user {@code demo} joins the group too. Password = user id.
 */
@Component
public class SeedUsers {

    static final String SALES = "sales";

    private final IdentityService identityService;

    public SeedUsers(IdentityService identityService) {
        this.identityService = identityService;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void seed() {
        group(SALES, "Sales");
        user("alice", "Alice");
        user("bob", "Bob");
        member("alice");
        member("bob");
        member("demo");
    }

    private void group(String id, String name) {
        if (identityService.createGroupQuery().groupId(id).count() == 0) {
            Group group = identityService.newGroup(id);
            group.setName(name);
            group.setType("WORKFLOW");
            identityService.saveGroup(group);
        }
    }

    private void user(String id, String firstName) {
        if (identityService.createUserQuery().userId(id).count() == 0) {
            User user = identityService.newUser(id);
            user.setFirstName(firstName);
            user.setLastName("Example");
            user.setPassword(id);
            identityService.saveUser(user);
        }
    }

    /** Adds the user to the sales group; the admin user {@code demo} is created by the engine's configuration. */
    private void member(String userId) {
        if (identityService.createUserQuery().userId(userId).count() == 0) {
            throw new IllegalStateException("The example user '%s' does not exist".formatted(userId));
        }
        if (identityService
                        .createUserQuery()
                        .userId(userId)
                        .memberOfGroup(SALES)
                        .count()
                == 0) {
            identityService.createMembership(userId, SALES);
        }
    }
}
