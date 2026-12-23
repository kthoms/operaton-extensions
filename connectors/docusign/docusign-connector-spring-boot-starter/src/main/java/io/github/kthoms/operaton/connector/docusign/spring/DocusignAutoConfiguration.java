/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.docusign.spring;

import io.github.kthoms.operaton.connector.docusign.DocusignPlugin;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Registers the {@link DocusignPlugin} as a bean, configured from {@code operaton.extensions.connector.docusign.*};
 * the Operaton Spring Boot starter adds every {@code ProcessEnginePlugin} bean to the engine. Active as soon as the
 * starter is on the classpath (set {@code ...docusign.enabled=false} to switch it off); invalid or missing settings
 * stop the application at startup. The Connect endpoint exists only with {@code ...docusign.connect.enabled=true}
 * in a servlet web application.
 */
@AutoConfiguration(afterName = "org.operaton.bpm.spring.boot.starter.OperatonBpmAutoConfiguration")
@ConditionalOnClass(DocusignPlugin.class)
@ConditionalOnProperty(prefix = DocusignProperties.PREFIX, name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(DocusignProperties.class)
public class DocusignAutoConfiguration {

    /**
     * The engine plugin; a bean of the application's own replaces it.
     *
     * @param properties the bound properties
     * @return the plugin
     */
    @Bean
    @ConditionalOnMissingBean
    public DocusignPlugin docusignPlugin(DocusignProperties properties) {
        return properties.toPlugin();
    }

    /** The Connect endpoint, off unless enabled (CFG-8). */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    @ConditionalOnClass(name = "org.springframework.web.servlet.DispatcherServlet")
    @ConditionalOnProperty(prefix = DocusignProperties.PREFIX + ".connect", name = "enabled", havingValue = "true")
    static class ConnectEndpoint {

        @Bean
        @ConditionalOnMissingBean
        DocusignConnectController docusignConnectController(DocusignPlugin plugin) {
            if (plugin.getConfig().getConnectHmacKeyCount() == 0) {
                throw new IllegalStateException("The DocuSign Connect endpoint is enabled (" + DocusignProperties.PREFIX
                        + ".connect.enabled=true) but " + DocusignProperties.PREFIX
                        + ".connect.hmac-keys is empty: every delivery would be refused with 503."
                        + " Set at least one HMAC key or disable the endpoint");
            }
            return new DocusignConnectController(plugin);
        }
    }
}
