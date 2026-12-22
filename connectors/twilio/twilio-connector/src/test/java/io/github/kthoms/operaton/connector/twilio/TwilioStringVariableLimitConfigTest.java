/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.twilio;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class TwilioStringVariableLimitConfigTest {

    private static final Map<String, TwilioAccountConfig> ACCOUNTS = Map.of("main", TwilioStub.main());

    @Test
    void theLimitDefaultsTo2000AndTakesEveryValueFrom1To4000() {
        assertThat(new TwilioAccountRegistry(ACCOUNTS, null).stringVariableLimit())
                .isEqualTo(2000);
        assertThat(new TwilioAccountRegistry(ACCOUNTS, null, 1).stringVariableLimit())
                .isEqualTo(1);
        assertThat(new TwilioAccountRegistry(ACCOUNTS, null, 4000).stringVariableLimit())
                .isEqualTo(4000);
        assertThat(new TwilioConnectorPlugin().getStringVariableLimit()).isEqualTo(2000);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 4001})
    void aLimitOutsideOneTo4000StopsTheRegistryAndTheEngine(int limit) {
        assertThatThrownBy(() -> new TwilioAccountRegistry(ACCOUNTS, null, limit))
                .isInstanceOf(TwilioException.class)
                .hasMessageContaining("string-variable-limit must be between 1 and 4000, was " + limit);

        TwilioConnectorPlugin plugin = new TwilioConnectorPlugin();
        plugin.setAccounts(ACCOUNTS);
        plugin.setStringVariableLimit(limit);
        assertThatThrownBy(() -> plugin.preInit(null))
                .isInstanceOf(TwilioException.class)
                .hasMessageContaining("string-variable-limit must be between 1 and 4000, was " + limit);
    }

    @Test
    void aLimitOnThePluginThatDiffersFromTheReadyRegistryStopsTheEngine() {
        TwilioConnectorPlugin plugin = new TwilioConnectorPlugin(new TwilioAccountRegistry(ACCOUNTS, null, 3000));
        plugin.setStringVariableLimit(100);

        assertThatThrownBy(() -> plugin.preInit(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("string-variable-limit 100")
                .hasMessageContaining("string-variable-limit 3000");
    }
}
