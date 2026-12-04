/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.plugin.correlationinbox.example;

import java.util.List;
import org.operaton.bpm.engine.IdentityService;
import org.operaton.bpm.engine.authorization.Groups;
import org.operaton.bpm.engine.identity.Group;
import org.operaton.bpm.engine.identity.User;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * Creates the two users of the scenario: alice confirms orders, bob ships them. The password of each is
 * the user name (throwaway demo credentials); both are administrators so that Tasklist and Cockpit show
 * everything.
 */
@Component
public class SeedUsers implements ApplicationRunner {

    private final IdentityService identityService;

    public SeedUsers(IdentityService identityService) {
        this.identityService = identityService;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (identityService.createGroupQuery().groupId(Groups.OPERATON_ADMIN).count() == 0) {
            Group admins = identityService.newGroup(Groups.OPERATON_ADMIN);
            admins.setName("Operaton Administrators");
            admins.setType(Groups.GROUP_TYPE_SYSTEM);
            identityService.saveGroup(admins);
        }
        for (String name : List.of("alice", "bob")) {
            if (identityService.createUserQuery().userId(name).count() == 0) {
                User user = identityService.newUser(name);
                user.setFirstName(name.substring(0, 1).toUpperCase() + name.substring(1));
                user.setLastName("Demo");
                user.setEmail(name + "@example.org");
                user.setPassword(name);
                identityService.saveUser(user);
                identityService.createMembership(name, Groups.OPERATON_ADMIN);
            }
        }
    }
}
