/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.featureflags.example;

import java.util.Map;
import org.operaton.bpm.engine.IdentityService;
import org.operaton.bpm.engine.identity.User;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/** Creates the demo users alice and bob (password equals the name), the assignees of the pricing tasks. */
@Component
public class DemoUsers implements ApplicationRunner {

    private static final Map<String, String> USERS = Map.of("alice", "Alice", "bob", "Bob");

    private final IdentityService identityService;

    public DemoUsers(IdentityService identityService) {
        this.identityService = identityService;
    }

    @Override
    public void run(ApplicationArguments args) {
        USERS.forEach((id, firstName) -> {
            if (identityService.createUserQuery().userId(id).count() == 0) {
                User user = identityService.newUser(id);
                user.setFirstName(firstName);
                user.setLastName("Pricing");
                user.setPassword(id);
                identityService.saveUser(user);
            }
        });
    }
}
