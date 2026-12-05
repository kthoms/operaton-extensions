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
package io.github.kthoms.operaton.connector.mongodb.spring;

import com.mongodb.client.MongoClient;
import io.github.kthoms.operaton.connector.mongodb.MongoClientRegistry;
import io.github.kthoms.operaton.connector.mongodb.MongoConnectionProperties;
import io.github.kthoms.operaton.connector.mongodb.MongoConnectorException;
import io.github.kthoms.operaton.connector.mongodb.MongoConnectorPlugin;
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
 * Registers the MongoDB connector's {@link MongoConnectorPlugin} as a process engine plugin (the Operaton Spring Boot
 * starter applies every {@code ProcessEnginePlugin} bean) and builds the connections from
 * {@link MongoConnectorProperties}. A {@code bean-name} entry is resolved to the Spring {@code MongoClient} bean, so
 * the connector can share the application's client; no bean is used unless a property names it.
 */
@AutoConfiguration
@ConditionalOnClass(MongoConnectorPlugin.class)
@ConditionalOnProperty(prefix = "operaton.extensions.connector.mongodb", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(MongoConnectorProperties.class)
public class MongoConnectorAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public MongoClientRegistry mongoClientRegistry(MongoConnectorProperties properties, BeanFactory beanFactory) {
        Map<String, MongoClient> clients = new LinkedHashMap<>();
        for (Map.Entry<String, MongoConnectionProperties> e :
                properties.getConnections().entrySet()) {
            String beanName = e.getValue().getBeanName();
            if (beanName != null && !beanName.isBlank()) {
                try {
                    clients.put(e.getKey(), beanFactory.getBean(beanName, MongoClient.class));
                } catch (NoSuchBeanDefinitionException ex) {
                    throw new MongoConnectorException(
                            "Connection '" + e.getKey() + "': no MongoClient bean named '" + beanName
                                    + "' (operaton.extensions.connector.mongodb.connections." + e.getKey()
                                    + ".bean-name)",
                            ex);
                }
            }
        }
        return new MongoClientRegistry(properties.getConnections(), clients);
    }

    @Bean
    @ConditionalOnMissingBean
    public MongoConnectorPlugin mongoConnectorPlugin(MongoClientRegistry registry) {
        return new MongoConnectorPlugin(registry);
    }
}
