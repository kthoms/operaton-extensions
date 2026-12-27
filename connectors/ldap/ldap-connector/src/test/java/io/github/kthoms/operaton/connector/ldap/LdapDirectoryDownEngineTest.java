/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ldap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.operaton.bpm.engine.test.Deployment;
import org.operaton.bpm.engine.test.junit5.ProcessEngineExtension;

/** The directory is stopped while the engine runs: the service task fails loudly and no instance is left behind. */
class LdapDirectoryDownEngineTest {

    static final InMemoryDirectory DIRECTORY = new InMemoryDirectory();
    static LdapConnectorPlugin plugin;

    @RegisterExtension
    static ProcessEngineExtension engine = ProcessEngineExtension.builder()
            .randomEngineName()
            .closeEngineAfterAllTests()
            .configurator(configuration ->
                    plugin = EngineTestSupport.install(configuration, Map.of("default", DIRECTORY.properties())))
            .build();

    @Test
    @Deployment(resources = "bpmn/ldap-connector.bpmn")
    void aDirectoryThatGoesAwayDuringAProcessFailsTheTaskLoudly() {
        DIRECTORY.close();
        try {
            assertThatThrownBy(() -> engine.getRuntimeService()
                            .startProcessInstanceByKey(
                                    "read-entry",
                                    Map.of("dn", "uid=alice,ou=people,dc=example,dc=org", "allowMissing", false)))
                    .isInstanceOf(LdapConnectorException.class);
            assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                    .isZero();
        } finally {
            plugin.close();
        }
    }
}
