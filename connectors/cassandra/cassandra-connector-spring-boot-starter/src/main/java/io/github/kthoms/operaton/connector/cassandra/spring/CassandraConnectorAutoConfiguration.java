/*
 * Copyright 2026 the Operaton Extensions contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.kthoms.operaton.connector.cassandra.spring;

import com.datastax.oss.driver.api.core.CqlSession;
import io.github.kthoms.operaton.connector.cassandra.CassandraConnectionProperties;
import io.github.kthoms.operaton.connector.cassandra.CassandraConnectorException;
import io.github.kthoms.operaton.connector.cassandra.CassandraConnectorPlugin;
import io.github.kthoms.operaton.connector.cassandra.CassandraSessionRegistry;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the Apache Cassandra connector's {@link CassandraConnectorPlugin} as a process engine plugin (the Operaton
 * Spring Boot starter applies every {@code ProcessEnginePlugin} bean) and builds the connections from
 * {@link CassandraConnectorProperties}. A {@code bean-name} entry is resolved to the Spring {@code CqlSession} bean, so
 * the connector can share the application's session; no bean is used unless a property names it.
 */
@AutoConfiguration
@ConditionalOnClass(CassandraConnectorPlugin.class)
@ConditionalOnProperty(prefix = "operaton.extensions.connector.cassandra", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(CassandraConnectorProperties.class)
public class CassandraConnectorAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public CassandraSessionRegistry cassandraSessionRegistry(
            CassandraConnectorProperties properties, BeanFactory beanFactory) {
        Map<String, CqlSession> sessions = new LinkedHashMap<>();
        for (Map.Entry<String, CassandraConnectionProperties> e :
                properties.getConnections().entrySet()) {
            String beanName = e.getValue().getBeanName();
            if (beanName != null && !beanName.isBlank()) {
                try {
                    sessions.put(e.getKey(), beanFactory.getBean(beanName, CqlSession.class));
                } catch (NoSuchBeanDefinitionException ex) {
                    throw new CassandraConnectorException(
                            "Connection '" + e.getKey() + "': no CqlSession bean named '" + beanName
                                    + "' (operaton.extensions.connector.cassandra.connections." + e.getKey()
                                    + ".bean-name)",
                            ex);
                }
            }
        }
        return new CassandraSessionRegistry(properties.getConnections(), sessions);
    }

    @Bean
    @ConditionalOnMissingBean
    public CassandraConnectorPlugin cassandraConnectorPlugin(CassandraSessionRegistry registry) {
        return new CassandraConnectorPlugin(registry);
    }
}
