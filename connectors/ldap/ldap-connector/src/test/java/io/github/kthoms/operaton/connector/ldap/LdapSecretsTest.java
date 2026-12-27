/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ldap;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** Reading a secret outside a process engine command: Operaton 2.0/2.1 return null there, 2.2 may throw. */
class LdapSecretsTest {

    @Test
    void outsideAnExecutionTheFailureNamesTheVariable() {
        assertThatThrownBy(() -> LdapSecrets.FROM_EXECUTION.secret("initialPassword"))
                .isInstanceOf(LdapConnectorException.class)
                .hasMessageContaining("'initialPassword'")
                .hasMessageContaining("service task");
    }
}
