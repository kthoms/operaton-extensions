/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ldap;

import java.util.Map;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;

/** Registers the plugins an engine needs to run the LDAP connector from BPMN. */
final class EngineTestSupport {

    private EngineTestSupport() {}

    static LdapConnectorPlugin install(
            ProcessEngineConfigurationImpl configuration, Map<String, LdapConnectionProperties> connections) {
        LdapConnectorPlugin plugin = new LdapConnectorPlugin();
        plugin.setConnections(connections);
        configuration.getProcessEnginePlugins().add(new ConnectProcessEnginePlugin());
        configuration.getProcessEnginePlugins().add(plugin);
        return plugin;
    }
}
