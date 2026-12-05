/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.grpcexternaltasks.internal;

import io.github.kthoms.operaton.plugin.grpcexternaltasks.GrpcAuthenticator;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.GrpcExternalTasksSettings;
import io.grpc.InsecureServerCredentials;
import io.grpc.Server;
import io.grpc.ServerCredentials;
import io.grpc.ServerInterceptors;
import io.grpc.ServerServiceDefinition;
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.operaton.bpm.engine.ProcessEngine;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The running part of the plugin: the service with its authentication interceptor and, when started, the
 * Netty server. The service definition can also be added to a gRPC server of the host.
 */
public final class GrpcRuntime implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(GrpcRuntime.class);

    private final GrpcExternalTasksSettings settings;
    private final ExternalTaskGrpcService service;
    private final ServerServiceDefinition definition;
    private final ThreadPoolExecutor executor;
    private Server server;
    private boolean closed;

    public GrpcRuntime(
            ProcessEngine engine, GrpcExternalTasksSettings settings, List<GrpcAuthenticator> authenticators) {
        this.settings = settings;
        this.service = new ExternalTaskGrpcService(engine, settings);
        this.definition =
                ServerInterceptors.intercept(service, new AuthInterceptor(authenticators, settings.allowAnonymous()));
        AtomicInteger n = new AtomicInteger();
        this.executor = new ThreadPoolExecutor(
                settings.workerThreads(),
                settings.workerThreads(),
                30,
                TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(),
                runnable -> {
                    Thread t = new Thread(runnable, "operaton-grpc-call-" + n.incrementAndGet());
                    t.setDaemon(true);
                    return t;
                });
        this.executor.allowCoreThreadTimeOut(true);
    }

    /** The service, authenticated by the plugin's authenticators; add it to a gRPC server of your own. */
    public ServerServiceDefinition definition() {
        return definition;
    }

    /** The executor the server runs calls on; use it for a server of your own, too. */
    public java.util.concurrent.Executor executor() {
        return executor;
    }

    public int pendingRequests() {
        return service.pendingRequests();
    }

    public int openStreams() {
        return service.openStreams();
    }

    /** Binds and starts the Netty server. */
    public synchronized void start() throws IOException {
        if (closed) {
            throw new IllegalStateException("the gRPC server is closed and cannot be started again");
        }
        if (server != null) {
            throw new IllegalStateException("the gRPC server is already started");
        }
        ServerCredentials credentials = settings.tls().enabled()
                ? TlsMaterial.serverCredentials(settings.tls())
                : InsecureServerCredentials.create();
        server = NettyServerBuilder.forAddress(new InetSocketAddress(settings.host(), settings.port()), credentials)
                .executor(executor)
                .maxInboundMessageSize(settings.maxInboundMessageBytes())
                // detect clients that vanished without closing the connection: their waiting requests are dropped
                .keepAliveTime(30, TimeUnit.SECONDS)
                .keepAliveTimeout(10, TimeUnit.SECONDS)
                .permitKeepAliveTime(10, TimeUnit.SECONDS)
                .permitKeepAliveWithoutCalls(true)
                .addService(definition)
                .build()
                .start();
        LOG.info(
                "gRPC external task server listening on {}:{} ({})",
                settings.host(),
                server.getPort(),
                settings.tls().enabled() ? "TLS" : "plaintext");
    }

    /** The bound port, or -1 when the server is not started. */
    public synchronized int port() {
        return server == null ? -1 : server.getPort();
    }

    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        service.close();
        if (server != null) {
            server.shutdown();
            try {
                if (!server.awaitTermination(settings.shutdownTimeoutMillis(), TimeUnit.MILLISECONDS)) {
                    server.shutdownNow();
                    server.awaitTermination(settings.shutdownTimeoutMillis(), TimeUnit.MILLISECONDS);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                server.shutdownNow();
            }
            server = null;
        }
        executor.shutdown();
    }
}
