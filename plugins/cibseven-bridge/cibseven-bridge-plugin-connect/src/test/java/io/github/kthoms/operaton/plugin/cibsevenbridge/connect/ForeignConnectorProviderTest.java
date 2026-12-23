/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.cibsevenbridge.connect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ServiceLoader;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.operaton.connect.ConnectorException;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorProvider;
import org.operaton.connect.spi.ConnectorRequest;

class ForeignConnectorProviderTest {

    @Test
    void theServiceFileListsOneProviderPerHubConnectorId() {
        Set<String> ids = ServiceLoader.load(ConnectorProvider.class).stream()
                .map(ServiceLoader.Provider::get)
                .filter(ForeignConnectorProvider.class::isInstance)
                .map(ConnectorProvider::getConnectorId)
                .collect(Collectors.toSet());

        assertThat(ids).containsExactlyInAnyOrder("mail-send", "mail-poll", "mail-delete");
    }

    @Test
    void connectorWithoutItsCibsevenExtensionFailsEachUseNamingTheId() {
        // the CIB seven mail extension is not on this module's class path
        Connector<?> connector = new MailSendConnectorProvider().createConnectorInstance();
        ConnectorRequest<?> request = connector.createRequest();

        assertThat(connector.getId()).isEqualTo("mail-send");
        assertThatThrownBy(request::execute)
                .isInstanceOf(ConnectorException.class)
                .hasMessageContaining("'mail-send' is not on the class path");
    }
}
