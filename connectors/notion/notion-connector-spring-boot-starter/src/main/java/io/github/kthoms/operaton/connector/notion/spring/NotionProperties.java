/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.notion.spring;

import io.github.kthoms.operaton.connector.notion.NotionWorkspaceConfig;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.connector.notion.*}; they only map onto the plugin's configuration. */
@ConfigurationProperties("operaton.extensions.connector.notion")
public class NotionProperties {

    /** Workspace used when a call names none; optional when exactly one workspace is configured. */
    private String defaultWorkspace;

    /** The named workspace configurations. */
    private Map<String, NotionWorkspaceConfig> workspaces = new LinkedHashMap<>();

    public String getDefaultWorkspace() {
        return defaultWorkspace;
    }

    public void setDefaultWorkspace(String defaultWorkspace) {
        this.defaultWorkspace = defaultWorkspace;
    }

    public Map<String, NotionWorkspaceConfig> getWorkspaces() {
        return workspaces;
    }

    public void setWorkspaces(Map<String, NotionWorkspaceConfig> workspaces) {
        this.workspaces = workspaces;
    }
}
