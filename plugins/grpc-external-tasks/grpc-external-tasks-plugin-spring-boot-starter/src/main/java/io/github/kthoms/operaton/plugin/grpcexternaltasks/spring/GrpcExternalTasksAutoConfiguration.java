/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.grpcexternaltasks.spring;

import io.github.kthoms.operaton.plugin.grpcexternaltasks.GrpcAuthenticator;
import io.github.kthoms.operaton.plugin.grpcexternaltasks.GrpcExternalTasksPlugin;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers a {@link GrpcExternalTasksPlugin} configured from {@code operaton.extensions.plugin.grpc-external-tasks.*}
 * (Operaton's Spring Boot starter adds every {@link ProcessEnginePlugin} bean to the engine) and hands it your
 * {@link GrpcAuthenticator} beans, which are asked before the built-in bearer token and client certificate
 * authentication. The plugin refuses to start insecurely: see its documentation. Set
 * {@code operaton.extensions.plugin.grpc-external-tasks.enabled=false} to switch it off.
 */
@AutoConfiguration(afterName = "org.operaton.bpm.spring.boot.starter.OperatonBpmAutoConfiguration")
@ConditionalOnClass({ProcessEnginePlugin.class, GrpcExternalTasksPlugin.class})
@ConditionalOnProperty(prefix = GrpcExternalTasksProperties.PREFIX, name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(GrpcExternalTasksProperties.class)
public class GrpcExternalTasksAutoConfiguration {

    /** Closed on application shutdown (the plugin is AutoCloseable); closing it twice is harmless. */
    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    public GrpcExternalTasksPlugin grpcExternalTasksPlugin(
            GrpcExternalTasksProperties properties, ObjectProvider<GrpcAuthenticator> authenticators) {
        GrpcExternalTasksPlugin plugin = new GrpcExternalTasksPlugin();
        plugin.setHost(properties.getHost());
        plugin.setPort(properties.getPort());
        plugin.setAutoStart(properties.isAutoStart());
        GrpcExternalTasksProperties.Tls tls = properties.getTls();
        plugin.setTlsKeyStore(tls.getKeyStore());
        plugin.setTlsKeyStorePassword(tls.getKeyStorePassword());
        plugin.setTlsStoreType(tls.getStoreType());
        plugin.setTlsTrustStore(tls.getTrustStore());
        plugin.setTlsTrustStorePassword(tls.getTrustStorePassword());
        plugin.setTlsCaCertificate(tls.getCaCertificate());
        plugin.setTlsClientAuth(tls.getClientAuth());
        plugin.setBearerTokens(properties.getBearerTokens());
        plugin.setClientCertificateAuthentication(properties.isClientCertificateAuthentication());
        plugin.setAuthenticators(authenticators.orderedStream().toList());
        plugin.setAllowAnonymous(properties.isAllowAnonymous());
        plugin.setAllowWithoutAuthorization(properties.isAllowWithoutAuthorization());
        plugin.setAllowInsecureTransport(properties.isAllowInsecureTransport());
        plugin.setMaxInboundMessageBytes(properties.getMaxInboundMessageBytes());
        plugin.setMaxTasksPerRequest(properties.getMaxTasksPerRequest());
        plugin.setMaxPendingRequests(properties.getMaxPendingRequests());
        plugin.setMaxPendingRequestsPerStream(properties.getMaxPendingRequestsPerStream());
        plugin.setMaxLockDurationMillis(properties.getMaxLockDurationMillis());
        plugin.setMaxBinaryVariableBytes(properties.getMaxBinaryVariableBytes());
        plugin.setPollIntervalMillis(properties.getPollIntervalMillis());
        plugin.setWorkerThreads(properties.getWorkerThreads());
        plugin.setShutdownTimeoutMillis(properties.getShutdownTimeoutMillis());
        plugin.setAllowedObjectTypes(properties.getAllowedObjectTypes());
        plugin.settings(); // refuses an invalid configuration at startup, before the engine is built
        return plugin;
    }
}
