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
package io.github.kthoms.operaton.connector.nats.example;

import org.operaton.bpm.engine.IdentityService;
import org.operaton.bpm.engine.identity.Group;
import org.operaton.bpm.engine.identity.User;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/** Creates the order clerks {@code alice} and {@code bob} (password = user id) in the group {@code orderClerks}, once. */
@Component
public class SeedUsers implements ApplicationRunner {

    static final String CLERKS = "orderClerks";

    private final IdentityService identityService;

    SeedUsers(IdentityService identityService) {
        this.identityService = identityService;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (identityService.createGroupQuery().groupId(CLERKS).count() == 0) {
            Group group = identityService.newGroup(CLERKS);
            group.setName("Order clerks");
            group.setType("WORKFLOW");
            identityService.saveGroup(group);
        }
        seed("alice", "Alice", "Clerk");
        seed("bob", "Bob", "Clerk");
    }

    private void seed(String id, String firstName, String lastName) {
        if (identityService.createUserQuery().userId(id).count() == 0) {
            User user = identityService.newUser(id);
            user.setFirstName(firstName);
            user.setLastName(lastName);
            user.setPassword(id);
            identityService.saveUser(user);
            identityService.createMembership(id, CLERKS);
        }
    }
}
