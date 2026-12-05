/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.grpcexternaltasks;

import io.github.kthoms.operaton.plugin.grpcexternaltasks.proto.ExternalTaskServiceGrpc;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.Server;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.stub.MetadataUtils;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.authorization.Authorization;
import org.operaton.bpm.engine.authorization.Permissions;
import org.operaton.bpm.engine.authorization.Resources;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;

/**
 * An embedded engine on H2 with authorization enabled, Spin, the {@code charge-order} process and the plugin
 * under test. The service is reachable in process ({@link #channel(String)}) unless the plugin starts the Netty
 * server itself ({@code autoStart}).
 */
public final class TestEngine implements AutoCloseable {

    public static final String WORKER_TOKEN = "worker-token-0123456789abcdef";
    public static final String NOBODY_TOKEN = "nobody-token-0123456789abcdef";

    public final ProcessEngine engine;
    public final GrpcExternalTasksPlugin plugin;
    private final String name = "grpc-" + UUID.randomUUID();
    private Server inProcessServer;
    private ManagedChannel inProcessChannel;

    private TestEngine(
            Consumer<GrpcExternalTasksPlugin> customize,
            Consumer<StandaloneInMemProcessEngineConfiguration> configure) {
        plugin = new GrpcExternalTasksPlugin();
        plugin.setPort(0);
        plugin.setAutoStart(false);
        plugin.setBearerTokens(Map.of("worker", WORKER_TOKEN, "nobody", NOBODY_TOKEN));
        plugin.setPollIntervalMillis(200);
        customize.accept(plugin);
        StandaloneInMemProcessEngineConfiguration cfg = new StandaloneInMemProcessEngineConfiguration();
        cfg.setProcessEngineName(name);
        cfg.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=-1");
        cfg.setDatabaseSchemaUpdate("true");
        cfg.setJobExecutorActivate(false);
        cfg.setAuthorizationEnabled(true);
        cfg.getProcessEnginePlugins().add(new SpinProcessEnginePlugin());
        cfg.getProcessEnginePlugins().add(plugin);
        configure.accept(cfg);
        engine = cfg.buildProcessEngine();
        var identity = engine.getIdentityService();
        for (String user : List.of("worker", "nobody")) {
            identity.saveUser(identity.newUser(user));
        }
        identity.saveGroup(identity.newGroup("workers"));
        identity.createMembership("worker", "workers");
        grantWorkers();
        engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("processes/charge-order.bpmn")
                .deploy();
    }

    public static TestEngine start() {
        return new TestEngine(p -> {}, c -> {});
    }

    public static TestEngine start(Consumer<GrpcExternalTasksPlugin> customize) {
        return new TestEngine(customize, c -> {});
    }

    public static TestEngine start(
            Consumer<GrpcExternalTasksPlugin> customize,
            Consumer<StandaloneInMemProcessEngineConfiguration> configure) {
        return new TestEngine(customize, configure);
    }

    /** The permissions of group workers: what fetching, completing and failing external tasks needs. */
    private void grantWorkers() {
        Authorization a = engine.getAuthorizationService().createNewAuthorization(Authorization.AUTH_TYPE_GRANT);
        a.setGroupId("workers");
        a.setResource(Resources.PROCESS_DEFINITION);
        a.setResourceId(Authorization.ANY);
        a.addPermission(Permissions.READ);
        a.addPermission(Permissions.READ_INSTANCE);
        a.addPermission(Permissions.UPDATE_INSTANCE);
        engine.getAuthorizationService().saveAuthorization(a);
    }

    public ProcessInstance startOrder(Map<String, Object> variables) {
        return engine.getRuntimeService().startProcessInstanceByKey("charge-order", variables);
    }

    /** The in-process channel; {@code token} is sent as bearer token, {@code null} sends none. */
    public synchronized ManagedChannel channel(String token) {
        if (inProcessServer == null) {
            try {
                inProcessServer = InProcessServerBuilder.forName(name)
                        .executor(plugin.executor())
                        .addService(plugin.serviceDefinition())
                        .build()
                        .start();
            } catch (java.io.IOException e) {
                throw new IllegalStateException(e);
            }
        }
        InProcessChannelBuilder builder = InProcessChannelBuilder.forName(name);
        if (token != null) {
            Metadata headers = new Metadata();
            headers.put(BearerTokenAuthenticator.AUTHORIZATION, "Bearer " + token);
            builder.intercept(MetadataUtils.newAttachHeadersInterceptor(headers));
        }
        ManagedChannel channel = builder.build();
        channels.add(channel);
        return channel;
    }

    private final java.util.List<ManagedChannel> channels = new java.util.concurrent.CopyOnWriteArrayList<>();

    public ExternalTaskServiceGrpc.ExternalTaskServiceBlockingStub blocking(String token) {
        return ExternalTaskServiceGrpc.newBlockingStub(channel(token));
    }

    public ExternalTaskServiceGrpc.ExternalTaskServiceStub async(String token) {
        return ExternalTaskServiceGrpc.newStub(channel(token));
    }

    @Override
    public void close() {
        channels.forEach(ManagedChannel::shutdownNow);
        if (inProcessServer != null) {
            inProcessServer.shutdownNow();
        }
        plugin.close();
        engine.close();
    }
}
