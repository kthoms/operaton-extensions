/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.identityscim;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.plugin.identityscim.support.FakeScimServer;
import io.github.kthoms.operaton.plugin.identityscim.support.Scim;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/** With {@code authorizationCheckEnabled=false} the directory is readable by every authenticated user. */
class ScimAuthorizationCheckDisabledEngineTest {

    static final FakeScimServer SCIM = Scim.seededServer();

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder()
            .randomEngineName()
            .closeEngineAfterAllTests()
            .configurator(cfg -> {
                cfg.setAuthorizationEnabled(true);
                ScimIdentityProviderPlugin plugin = Scim.plugin(SCIM);
                plugin.setAuthorizationCheckEnabled(false);
                cfg.getProcessEnginePlugins().add(plugin);
            })
            .build();

    @AfterAll
    static void stopServer() {
        SCIM.close();
    }

    @AfterEach
    void clear() {
        engine.getIdentityService().clearAuthentication();
    }

    @Test
    void anUnprivilegedUserSeesTheWholeDirectory() {
        engine.getIdentityService().setAuthentication("alice", java.util.List.of("approvers"));

        assertThat(engine.getIdentityService().createUserQuery().count()).isEqualTo(4);
        assertThat(engine.getIdentityService().createGroupQuery().count()).isEqualTo(4);
    }
}
