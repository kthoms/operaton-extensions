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

import static org.assertj.core.api.Assertions.assertThat;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import io.github.kthoms.operaton.connector.mongodb.MongoClientRegistry;
import io.github.kthoms.operaton.connector.mongodb.MongoConnectorException;
import io.github.kthoms.operaton.connector.mongodb.MongoConnectorPlugin;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Binding and wiring only; nothing here connects to a server. */
class MongoConnectorAutoConfigurationTest {

    private static final String P = "operaton.extensions.connector.mongodb.";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(MongoConnectorAutoConfiguration.class));

    @Test
    void buildsConnectionsFromProperties() {
        runner.withPropertyValues(
                        P + "connections.default.uri=mongodb://localhost:27999/shop",
                        P + "connections.default.default-max-documents=50",
                        P + "connections.default.default-timeout=5s",
                        P + "connections.default.max-pool-size=3",
                        P + "connections.archive.uri=mongodb://localhost:27999",
                        P + "connections.archive.database=old")
                .run(context -> {
                    assertThat(context).hasSingleBean(MongoConnectorPlugin.class);
                    MongoClientRegistry registry = context.getBean(MongoClientRegistry.class);
                    assertThat(registry.names()).containsExactly("default", "archive");
                    assertThat(registry.connection("default").database()).isEqualTo("shop");
                    assertThat(registry.connection("default").defaultMaxDocuments())
                            .isEqualTo(50);
                    assertThat(registry.connection("default").defaultTimeout()).isEqualTo(Duration.ofSeconds(5));
                    assertThat(registry.connection("archive").database()).isEqualTo("old");
                });
    }

    @Test
    void bindsThePolicyFlagsWithTheirKebabCaseNames() {
        runner.withPropertyValues(
                        P + "connections.default.uri=mongodb://localhost:27999/shop",
                        P + "connections.default.allow-server-side-javascript=true",
                        P + "connections.default.allow-write-stages=true",
                        P + "connections.strict.uri=mongodb://localhost:27999/shop")
                .run(context -> {
                    MongoClientRegistry registry = context.getBean(MongoClientRegistry.class);
                    assertThat(registry.connection("default").allowServerSideJavaScript())
                            .isTrue();
                    assertThat(registry.connection("default").allowWriteStages())
                            .isTrue();
                    assertThat(registry.connection("strict").allowServerSideJavaScript())
                            .isFalse();
                    assertThat(registry.connection("strict").allowWriteStages()).isFalse();
                });
    }

    @Configuration(proxyBeanMethods = false)
    static class ClientConfig {
        @Bean(destroyMethod = "close")
        MongoClient appClient() {
            return MongoClients.create("mongodb://localhost:27999");
        }
    }

    @Test
    void resolvesAClientBeanNamedByTheProperty() {
        runner.withUserConfiguration(ClientConfig.class)
                .withPropertyValues(
                        P + "connections.business.bean-name=appClient", P + "connections.business.database=shop")
                .run(context -> {
                    MongoClientRegistry registry = context.getBean(MongoClientRegistry.class);
                    assertThat(registry.connection("business").client()).isSameAs(context.getBean(MongoClient.class));
                    assertThat(registry.connection("business").database()).isEqualTo("shop");
                });
    }

    @Test
    void doesNotExposeABeanThatNoPropertyNames() {
        runner.withUserConfiguration(ClientConfig.class)
                .run(context -> assertThat(
                                context.getBean(MongoClientRegistry.class).names())
                        .isEmpty());
    }

    @Test
    void refusesToStartWhenTheNamedBeanIsMissing() {
        runner.withPropertyValues(P + "connections.business.bean-name=nope").run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasStackTraceContaining(MongoConnectorException.class.getName());
        });
    }

    @Test
    void refusesToStartForInvalidSettings() {
        runner.withPropertyValues(P + "connections.bad.uri=mongodb://localhost", P + "connections.bad.max-pool-size=0")
                .run(context -> assertThat(context).hasFailed());
        runner.withPropertyValues(P + "connections.bad.uri=ftp://nope")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void canBeDisabled() {
        runner.withPropertyValues(P + "enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(MongoConnectorPlugin.class));
    }
}
