/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice.example;

import org.operaton.bpm.engine.IdentityService;
import org.operaton.bpm.engine.identity.Group;
import org.operaton.bpm.engine.identity.User;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Creates the example's users once: alice and bob (group {@code accounting}) and carol (group {@code management});
 * the admin user {@code demo} joins both groups. Password = user id: throwaway users for local runs only.
 */
@Component
public class SeedUsers {

    static final String ACCOUNTING = "accounting";
    static final String MANAGEMENT = "management";

    private final IdentityService identityService;

    public SeedUsers(IdentityService identityService) {
        this.identityService = identityService;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void seed() {
        group(ACCOUNTING, "Accounting");
        group(MANAGEMENT, "Management");
        user("alice", "Alice");
        user("bob", "Bob");
        user("carol", "Carol");
        member("alice", ACCOUNTING);
        member("bob", ACCOUNTING);
        member("carol", MANAGEMENT);
        member("demo", ACCOUNTING);
        member("demo", MANAGEMENT);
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

    /** Adds the user to the group; the admin user {@code demo} is created by the engine's configuration. */
    private void member(String userId, String groupId) {
        if (identityService.createUserQuery().userId(userId).count() == 0) {
            throw new IllegalStateException("The user '" + userId + "' does not exist");
        }
        if (identityService
                        .createUserQuery()
                        .userId(userId)
                        .memberOfGroup(groupId)
                        .count()
                == 0) {
            identityService.createMembership(userId, groupId);
        }
    }
}
