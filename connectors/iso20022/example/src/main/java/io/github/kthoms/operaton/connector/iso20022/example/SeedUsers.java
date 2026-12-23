/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.iso20022.example;

import org.operaton.bpm.engine.IdentityService;
import org.operaton.bpm.engine.identity.Group;
import org.operaton.bpm.engine.identity.User;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Creates the example's users once: alice and bob (group {@code accounting}) work the user tasks of the payment run,
 * and the admin user {@code demo} joins the group too. Password = user id.
 */
@Component
public class SeedUsers {

    static final String ACCOUNTING = "accounting";

    private final IdentityService identityService;

    public SeedUsers(IdentityService identityService) {
        this.identityService = identityService;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void seed() {
        group(ACCOUNTING, "Accounting");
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

    /** Adds the user to the accounting group; the admin user {@code demo} is created by the engine's configuration. */
    private void member(String userId) {
        if (identityService.createUserQuery().userId(userId).count() == 0) {
            throw new IllegalStateException("The example user '%s' does not exist".formatted(userId));
        }
        if (identityService
                        .createUserQuery()
                        .userId(userId)
                        .memberOfGroup(ACCOUNTING)
                        .count()
                == 0) {
            identityService.createMembership(userId, ACCOUNTING);
        }
    }
}
