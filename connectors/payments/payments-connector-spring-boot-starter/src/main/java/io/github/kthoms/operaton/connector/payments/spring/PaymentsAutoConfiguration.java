/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.payments.spring;

import io.github.kthoms.operaton.connector.payments.PaymentsPlugin;
import io.github.kthoms.operaton.connector.payments.PaymentsRegistry;
import io.github.kthoms.operaton.connector.payments.delegate.CancelDelegate;
import io.github.kthoms.operaton.connector.payments.delegate.CaptureDelegate;
import io.github.kthoms.operaton.connector.payments.delegate.CreateDelegate;
import io.github.kthoms.operaton.connector.payments.delegate.RefundDelegate;
import io.github.kthoms.operaton.connector.payments.delegate.StatusDelegate;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Registers the connections from {@code operaton.extensions.connector.payments.*}, the engine plugin that hands them to
 * the connectors, the delegate beans {@code paymentsCreateDelegate}, {@code paymentsStatusDelegate}, {@code
 * paymentsCaptureDelegate}, {@code paymentsCancelDelegate}, {@code paymentsRefundDelegate} and, in a servlet web
 * application with {@code notification.enabled=true}, the notification endpoint. Active on the class path unless
 * {@code enabled} is {@code false}; without a connection, or with invalid configuration, the application does not
 * start.
 */
@AutoConfiguration(afterName = "org.operaton.bpm.spring.boot.starter.OperatonBpmAutoConfiguration")
@ConditionalOnClass(PaymentsPlugin.class)
@ConditionalOnProperty(prefix = PaymentsProperties.PREFIX, name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(PaymentsProperties.class)
public class PaymentsAutoConfiguration {

    /**
     * The registry of the configured connections; a bean of the application's own replaces it.
     *
     * @param properties the bound properties
     * @return the registry
     */
    @Bean
    @ConditionalOnMissingBean
    public PaymentsRegistry paymentsRegistry(PaymentsProperties properties) {
        return properties.toRegistry();
    }

    /**
     * The engine plugin; a bean of the application's own replaces it.
     *
     * @param registry the registry
     * @return the plugin
     */
    @Bean
    @ConditionalOnMissingBean
    public PaymentsPlugin paymentsPlugin(PaymentsRegistry registry) {
        return new PaymentsPlugin(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public CreateDelegate paymentsCreateDelegate(PaymentsRegistry registry) {
        return new CreateDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public StatusDelegate paymentsStatusDelegate(PaymentsRegistry registry) {
        return new StatusDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public CaptureDelegate paymentsCaptureDelegate(PaymentsRegistry registry) {
        return new CaptureDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public CancelDelegate paymentsCancelDelegate(PaymentsRegistry registry) {
        return new CancelDelegate(registry);
    }

    @Bean
    @ConditionalOnMissingBean
    public RefundDelegate paymentsRefundDelegate(PaymentsRegistry registry) {
        return new RefundDelegate(registry);
    }

    /** The notification endpoint, in a servlet web application, opted in with {@code notification.enabled=true} (CFG-8). */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    @ConditionalOnClass(name = "org.springframework.web.servlet.DispatcherServlet")
    @ConditionalOnProperty(prefix = PaymentsProperties.PREFIX + ".notification", name = "enabled")
    static class NotificationEndpoint {

        @Bean
        @ConditionalOnMissingBean
        PaymentsNotificationController paymentsNotificationController(
                PaymentsPlugin plugin, PaymentsProperties properties) {
            String path = properties.getNotification().getPath();
            // the path is spliced into a request mapping: a wildcard or a placeholder would widen or break it
            if (path == null
                    || !path.matches("/[A-Za-z0-9._~/-]*[A-Za-z0-9._~-]")
                    || path.contains("//")
                    || java.util.Arrays.asList(path.split("/")).contains("..")
                    || java.util.Arrays.asList(path.split("/")).contains(".")) {
                throw new IllegalArgumentException(PaymentsProperties.PREFIX
                        + ".notification.path must start with '/', not end with '/' and contain only letters,"
                        + " digits and . _ ~ - / (no wildcard, placeholder, query, '//' or '.' and '..' segment), but is '"
                        + path + "'");
            }
            return new PaymentsNotificationController(plugin);
        }
    }
}
