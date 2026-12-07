/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;

/** What happens when the plugin is missing, invalid or not yet initialized. */
class McpPluginTest {

    @Test
    void aTaskInAnEngineWithoutThePluginFailsWithTheFix() {
        ProcessEngine engine = TestEngines.build("mcp-no-plugin", (McpPlugin) null);
        try {
            engine.getRepositoryService()
                    .createDeployment()
                    .addClasspathResource("bpmn/mcp-tool-error.bpmn")
                    .deploy();
            assertThatThrownBy(() -> engine.getRuntimeService()
                            .startProcessInstanceByKey("mcp-tool-error", java.util.Map.of("toolName", "fail")))
                    .hasStackTraceContaining("has no McpPlugin")
                    .hasStackTraceContaining("register io.github.kthoms.operaton.connector.mcp.McpPlugin");
        } finally {
            engine.close();
        }
    }

    @Test
    void anInvalidConnectionStopsTheEngineFromStarting() {
        McpPlugin plugin = new McpPlugin();
        plugin.addConnection("broken", new McpConnection());
        assertThatThrownBy(() -> TestEngines.build("mcp-invalid-plugin", plugin))
                .hasStackTraceContaining("MCP connection 'broken': url is required");
    }

    @Test
    void theServiceIsUnavailableBeforeTheEngineInitializedThePlugin() {
        assertThatThrownBy(() -> new McpPlugin().getService()).hasMessageContaining("has not been initialized");
        assertThatThrownBy(() -> McpPlugin.serviceOf(null)).hasMessageContaining("No process engine configuration");
    }

    @Test
    void thePluginIsFoundInsideACompositePluginAsSpringBootRegistersIt() {
        McpPlugin plugin = new McpPlugin();
        org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin composite =
                new org.operaton.bpm.engine.impl.cfg.CompositeProcessEnginePlugin(plugin);
        ProcessEngine engine = TestEngines.build(
                "mcp-composite-plugin", List.<ProcessEnginePlugin>of(new ConnectProcessEnginePlugin(), composite));
        try {
            McpService service =
                    McpPlugin.serviceOf((ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration());
            assertThat(service).isSameAs(plugin.getService());
            assertThat(service.maxResultChars()).isEqualTo(McpPlugin.DEFAULT_MAX_RESULT_CHARS);
        } finally {
            engine.close();
        }
    }

    @Test
    void theConnectorOutsideACommandFailsWithTheSameMessageOnEveryOperatonMinor() {
        // 2.0 and 2.1 return null from Context.getProcessEngineConfiguration() here, 2.2 throws IllegalStateException
        org.operaton.connect.spi.Connector<?> connector =
                new io.github.kthoms.operaton.connector.mcp.connect.McpConnectorProvider().createConnectorInstance();
        org.operaton.connect.spi.ConnectorRequest<?> request = connector.createRequest();
        request.setRequestParameter("tool", "echo");

        assertThatThrownBy(request::execute)
                .isInstanceOf(McpException.class)
                .hasMessageContaining("No process engine is active; the mcp connector runs inside a service task");
    }
}
