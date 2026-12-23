/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Names that look like credentials are refused by both entry points: the connector's parameters and the delegate. */
class ParamsTest {

    @Test
    void everyCredentialNameIsRefusedInAnyCaseByNameAndNeverWithItsValue() {
        for (String name : Params.CREDENTIAL_NAMES) {
            for (String spelled : List.of(name, name.toUpperCase(java.util.Locale.ROOT))) {
                assertThatThrownBy(() -> Params.refuseCredentialNames("eventhubs-send", List.of("eventHub", spelled)))
                        .isInstanceOf(IllegalArgumentException.class)
                        .hasMessageStartingWith(
                                "eventhubs-send: the variable '" + spelled + "' looks like a credential");
                Params params = new Params("eventhubs-send", Map.of(spelled, "s3cr3t-value"));
                assertThatThrownBy(() -> params.requireKnown(Set.of("eventHub")))
                        .hasMessageContaining("'" + spelled + "'")
                        .hasMessageNotContaining("s3cr3t-value");
            }
        }
    }

    @Test
    void theConnectorsOwnParametersAreNotCredentialNames() {
        Params.refuseCredentialNames(
                "eventhubs-send",
                io.github.kthoms.operaton.connector.azureeventhubs.outbound.EventHubsSendAction.PARAMETERS);
        assertThat(Params.CREDENTIAL_NAMES)
                .contains("password", "token", "secret", "url", "connectionstring", "fullyqualifiednamespace");
    }
}
