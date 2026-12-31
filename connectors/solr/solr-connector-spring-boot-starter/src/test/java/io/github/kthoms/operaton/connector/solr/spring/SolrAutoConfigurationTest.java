/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.solr.spring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.solr.CommitPolicy;
import io.github.kthoms.operaton.connector.solr.SolrConnectionProperties;
import io.github.kthoms.operaton.connector.solr.SolrConnectorException;
import io.github.kthoms.operaton.connector.solr.SolrPlugin;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Property binding, the switch, the conditional bean and the plugin in a real engine (TEST-11). Add
 * a binding assertion for every property you add to {@link SolrProperties}.
 */
class SolrAutoConfigurationTest {

    private static final String PREFIX = SolrProperties.PREFIX + ".";

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(SolrAutoConfiguration.class));

    @Test
    void registersThePluginByDefault() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(SolrPlugin.class).hasBean("solrPlugin");
            assertThat(context.getBean(SolrProperties.class).isEnabled()).isTrue();
        });
    }

    @Test
    void canBeSwitchedOff() {
        runner.withPropertyValues(PREFIX + "enabled=false").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(SolrPlugin.class);
        });
    }

    @Test
    void enabledTrueBindsExplicitly() {
        runner.withPropertyValues(PREFIX + "enabled=true").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(SolrPlugin.class);
            assertThat(context.getBean(SolrProperties.class).isEnabled()).isTrue();
        });
    }

    @Test
    void aValueThatIsNoBooleanFailsTheStartup() {
        runner.withPropertyValues(PREFIX + "enabled=maybe").run(context -> {
            assertThat(context).hasFailed().getFailure().hasStackTraceContaining(PREFIX + "enabled");
        });
    }

    @Test
    void aUserBeanReplacesTheDefault() {
        runner.withUserConfiguration(UserPluginConfiguration.class).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(SolrPlugin.class);
            assertThat(context.getBean(SolrPlugin.class)).isSameAs(UserPluginConfiguration.PLUGIN);
        });
    }

    @Test
    void theAutoConfiguredPluginRunsInAnEngine() {
        runner.run(context -> {
            SolrPlugin plugin = context.getBean(SolrPlugin.class);
            ProcessEngineConfigurationImpl configuration = new StandaloneInMemProcessEngineConfiguration();
            configuration.setProcessEngineName("solr-" + UUID.randomUUID());
            configuration.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID());
            configuration.getProcessEnginePlugins().add(plugin);
            ProcessEngine engine = configuration.buildProcessEngine();
            try {
                assertThat(((ProcessEngineConfigurationImpl) engine.getProcessEngineConfiguration())
                                .getProcessEnginePlugins())
                        .containsExactly(plugin);
                BpmnModelInstance model = Bpmn.createExecutableProcess("pluginSmoke")
                        .startEvent()
                        .endEvent()
                        .done();
                engine.getRepositoryService()
                        .createDeployment()
                        .addModelInstance("pluginSmoke.bpmn", model)
                        .deploy();
                String instanceId = engine.getRuntimeService()
                        .startProcessInstanceByKey("pluginSmoke")
                        .getId();
                assertThat(engine.getRuntimeService()
                                .createProcessInstanceQuery()
                                .processInstanceId(instanceId)
                                .count())
                        .isZero();
                assertThat(engine.getHistoryService()
                                .createHistoricProcessInstanceQuery()
                                .processInstanceId(instanceId)
                                .finished()
                                .count())
                        .isEqualTo(1);
            } finally {
                engine.close();
            }
        });
    }

    @Test
    void bindsEveryConnectionPropertyWithKebabCaseNames() {
        runner.withPropertyValues(
                        PREFIX + "connections.documents.base-url=https://solr.example.org/solr",
                        PREFIX + "connections.documents.collection=documents",
                        PREFIX + "connections.documents.allowed-collections=documents,archive",
                        PREFIX + "connections.documents.username=app",
                        PREFIX + "connections.documents.password=throwaway",
                        PREFIX + "connections.documents.id-field=docId",
                        PREFIX + "connections.documents.commit=soft",
                        PREFIX + "connections.documents.commit-within=250ms",
                        PREFIX + "connections.documents.default-rows=20",
                        PREFIX + "connections.documents.max-rows=200",
                        PREFIX + "connections.documents.max-batch-size=50",
                        PREFIX + "connections.documents.max-response-bytes=1048576",
                        PREFIX + "connections.documents.connect-timeout=2s",
                        PREFIX + "connections.documents.request-timeout=1m",
                        PREFIX + "connections.documents.allow-insecure-http=true",
                        PREFIX + "connections.documents.trust-store=/etc/solr/ca.p12",
                        PREFIX + "connections.documents.trust-store-password=tp",
                        PREFIX + "connections.documents.trust-store-type=JKS",
                        PREFIX + "connections.documents.key-store=/etc/solr/client.p12",
                        PREFIX + "connections.documents.key-store-password=kp",
                        PREFIX + "connections.documents.key-store-type=PKCS12")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    SolrConnectionProperties p =
                            context.getBean(SolrPlugin.class).getConnections().get("documents");
                    assertThat(p.getBaseUrl()).isEqualTo("https://solr.example.org/solr");
                    assertThat(p.getCollection()).isEqualTo("documents");
                    assertThat(p.getAllowedCollections()).containsExactly("documents", "archive");
                    assertThat(p.getUsername()).isEqualTo("app");
                    assertThat(p.getPassword()).isEqualTo("throwaway");
                    assertThat(p.getIdField()).isEqualTo("docId");
                    assertThat(p.getCommit()).isEqualTo(CommitPolicy.SOFT);
                    assertThat(p.getCommitWithin()).isEqualTo(Duration.ofMillis(250));
                    assertThat(p.getDefaultRows()).isEqualTo(20);
                    assertThat(p.getMaxRows()).isEqualTo(200);
                    assertThat(p.getMaxBatchSize()).isEqualTo(50);
                    assertThat(p.getMaxResponseBytes()).isEqualTo(1_048_576);
                    assertThat(p.getConnectTimeout()).isEqualTo(Duration.ofSeconds(2));
                    assertThat(p.getRequestTimeout()).isEqualTo(Duration.ofMinutes(1));
                    assertThat(p.isAllowInsecureHttp()).isTrue();
                    assertThat(p.getTrustStore()).isEqualTo("/etc/solr/ca.p12");
                    assertThat(p.getTrustStorePassword()).isEqualTo("tp");
                    assertThat(p.getTrustStoreType()).isEqualTo("JKS");
                    assertThat(p.getKeyStore()).isEqualTo("/etc/solr/client.p12");
                    assertThat(p.getKeyStorePassword()).isEqualTo("kp");
                    assertThat(p.getKeyStoreType()).isEqualTo("PKCS12");
                });
    }

    @Test
    void anUnknownCommitPolicyFailsTheStartup() {
        runner.withPropertyValues(PREFIX + "connections.default.commit=sometimes")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining(PREFIX + "connections.default.commit"));
    }

    @Test
    void anInvalidConnectionFailsTheEngineStartup() {
        runner.withPropertyValues(
                        PREFIX + "connections.default.base-url=http://solr.example.org:8983/solr",
                        PREFIX + "connections.default.password=throwaway-secret")
                .run(context -> {
                    SolrPlugin plugin = context.getBean(SolrPlugin.class);
                    ProcessEngineConfigurationImpl configuration = new StandaloneInMemProcessEngineConfiguration();
                    configuration.setProcessEngineName("solr-" + UUID.randomUUID());
                    configuration.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID());
                    configuration.getProcessEnginePlugins().add(plugin);
                    assertThatThrownBy(configuration::buildProcessEngine)
                            .isInstanceOf(SolrConnectorException.class)
                            .hasMessageContaining("Connection 'default'")
                            .hasMessageNotContaining("throwaway-secret");
                });
    }

    @Configuration(proxyBeanMethods = false)
    static class UserPluginConfiguration {

        static final SolrPlugin PLUGIN = new SolrPlugin();

        @Bean
        SolrPlugin solrPlugin() {
            return PLUGIN;
        }
    }
}
