/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.fluxnovabridge.verification;

import io.github.kthoms.operaton.plugin.fluxnovabridge.FluxnovaBridgePlugin;
import io.github.kthoms.operaton.plugin.fluxnovabridge.core.Bridge;
import io.modelcontextprotocol.json.jackson3.JacksonMcpJsonMapper;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.server.transport.StdioServerTransportProvider;
import io.modelcontextprotocol.spec.McpSchema;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.finos.fluxnova.ai.mcp.process.engine.McpParseListener;
import org.finos.fluxnova.ai.mcp.process.engine.ProcessStarter;
import org.finos.fluxnova.ai.mcp.process.engine.ToolFactory;
import org.finos.fluxnova.ai.mcp.process.plugin.McpProcessStartEventPlugin;
import org.finos.fluxnova.ai.mcp.server.plugin.McpServerFluxnovaPlugin;
import org.finos.fluxnova.ai.mcp.server.registry.ToolRegistry;
import org.finos.fluxnova.bpm.engine.RepositoryService;
import org.finos.fluxnova.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import tools.jackson.databind.json.JsonMapper;

/**
 * The engine of every AI/MCP plugins test: a real H2 engine with the released {@link McpServerFluxnovaPlugin} and
 * {@link McpProcessStartEventPlugin} installed through the bridge, and a real {@link ToolRegistry} backed by a real
 * {@link McpSyncServer} (an in-process stdio transport, never actually read or written in these tests).
 *
 * <p>Fluxnova's own Spring auto-configuration gives {@link ProcessStarter} a {@code @Lazy} {@code RuntimeService}
 * proxy, because the plugin objects are built before the engine that would supply a real one exists (the bridge
 * plugin's {@code preInit} registers the parse listener while the configuration is still being assembled). Outside
 * Spring this class supplies the same kind of lazy proxy, resolved once {@link #start} has the built engine.
 */
final class AiMcpEngines {

    private AiMcpEngines() {}

    record Started(ProcessEngine engine, ToolRegistry toolRegistry, McpServerFluxnovaPlugin serverPlugin) {}

    /** A fresh {@link ToolRegistry} backed by a real, never-connected {@link McpSyncServer}. */
    static ToolRegistry newToolRegistry() {
        JsonMapper jsonMapper = JsonMapper.builder().build();
        StdioServerTransportProvider transport = new StdioServerTransportProvider(new JacksonMcpJsonMapper(jsonMapper));
        McpSyncServer server = McpServer.sync(transport)
                .serverInfo("fluxnova-bridge-verification-mcp", "1.0.0")
                .capabilities(McpSchema.ServerCapabilities.builder().tools(true).build())
                .build();
        return new ToolRegistry(server, jsonMapper);
    }

    /** Starts an engine with both released AI plugins (server and process-start-event) installed through the bridge. */
    static Started start(String prefix, ToolRegistry toolRegistry) {
        Lazy<RuntimeService> runtimeService = new Lazy<>(RuntimeService.class);
        Lazy<RepositoryService> repositoryService = new Lazy<>(RepositoryService.class);

        McpServerFluxnovaPlugin serverPlugin = new McpServerFluxnovaPlugin(toolRegistry);
        ProcessStarter processStarter = new ProcessStarter(runtimeService.proxy());
        ToolFactory toolFactory = new ToolFactory(processStarter, toolRegistry);
        McpParseListener parseListener = new McpParseListener(toolFactory);
        McpProcessStartEventPlugin startEventPlugin = new McpProcessStartEventPlugin(parseListener);

        FluxnovaBridgePlugin bridge = new FluxnovaBridgePlugin();
        bridge.setForeignPlugins(List.of(serverPlugin, startEventPlugin));

        String name = prefix + "-" + UUID.randomUUID();
        StandaloneInMemProcessEngineConfiguration cfg = new StandaloneInMemProcessEngineConfiguration();
        cfg.setProcessEngineName(name);
        cfg.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        cfg.setDatabaseSchemaUpdate("true");
        cfg.setHistory("full");
        cfg.setEnforceHistoryTimeToLive(false);
        cfg.setJobExecutorActivate(false);
        cfg.setProcessEnginePlugins(List.<ProcessEnginePlugin>of(bridge));
        ProcessEngine engine = cfg.buildProcessEngine();

        org.finos.fluxnova.bpm.engine.ProcessEngine foreign = foreign(engine);
        runtimeService.resolved(foreign.getRuntimeService());
        repositoryService.resolved(foreign.getRepositoryService());

        return new Started(engine, toolRegistry, serverPlugin);
    }

    /** The Fluxnova view of an engine: what an extension's code sees. */
    static org.finos.fluxnova.bpm.engine.ProcessEngine foreign(ProcessEngine engine) {
        return Bridge.toForeign(engine, org.finos.fluxnova.bpm.engine.ProcessEngine.class);
    }

    /**
     * A dynamic proxy that resolves to the real value once {@link #resolved} is called (mirroring Spring's
     * {@code @Lazy} injection, which the released auto-configuration relies on for the same constructor).
     */
    private static final class Lazy<T> {
        private final Class<T> type;
        private volatile T target;

        Lazy(Class<T> type) {
            this.type = type;
        }

        void resolved(T target) {
            this.target = target;
        }

        @SuppressWarnings("unchecked")
        T proxy() {
            Supplier<T> supplier = () -> {
                T value = target;
                if (value == null) {
                    throw new IllegalStateException(
                            type.getName() + " was used before the engine it belongs to was built");
                }
                return value;
            };
            InvocationHandler handler = (proxyInstance, method, args) -> method.invoke(supplier.get(), args);
            return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, handler);
        }
    }
}
