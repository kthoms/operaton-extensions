/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ssh.spring;

import io.github.kthoms.operaton.connector.ssh.SshServerConfig;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.connector.ssh.*}; they only map onto the plugin's configuration. */
@ConfigurationProperties("operaton.extensions.connector.ssh")
public class SshConnectorProperties {

    /** Server used when a call names none; optional when exactly one server is configured. */
    private String defaultServer;

    /**
     * The longest string variable of the engine's database: 2000 characters on Oracle (the default),
     * up to 4000 on the other databases. The delegate stores stdout and stderr up to this length as
     * string variables and longer output as a JSON object value (Spin JSON needed).
     */
    private int stringVariableLimit = SshServerConfig.DEFAULT_STRING_VARIABLE_LIMIT;

    /** The named servers. */
    private Map<String, SshServerConfig> servers = new LinkedHashMap<>();

    public String getDefaultServer() {
        return defaultServer;
    }

    public void setDefaultServer(String defaultServer) {
        this.defaultServer = defaultServer;
    }

    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }

    public Map<String, SshServerConfig> getServers() {
        return servers;
    }

    public void setServers(Map<String, SshServerConfig> servers) {
        this.servers = servers;
    }
}
