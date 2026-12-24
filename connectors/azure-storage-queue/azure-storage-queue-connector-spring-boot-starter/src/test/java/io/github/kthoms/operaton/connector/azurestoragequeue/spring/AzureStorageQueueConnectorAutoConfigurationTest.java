/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue.spring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.azure.storage.queue.QueueClient;
import io.github.kthoms.operaton.connector.azurestoragequeue.AzureStorageQueueConnectorPlugin;
import io.github.kthoms.operaton.connector.azurestoragequeue.QueueConnectionConfig;
import io.github.kthoms.operaton.connector.azurestoragequeue.QueueConnectionRegistry;
import io.github.kthoms.operaton.connector.azurestoragequeue.delegate.QueueDeleteDelegate;
import io.github.kthoms.operaton.connector.azurestoragequeue.delegate.QueueReceiveDelegate;
import io.github.kthoms.operaton.connector.azurestoragequeue.delegate.QueueSendDelegate;
import io.github.kthoms.operaton.connector.azurestoragequeue.inbound.BodyFormat;
import io.github.kthoms.operaton.connector.azurestoragequeue.inbound.InboundAction;
import io.github.kthoms.operaton.connector.azurestoragequeue.inbound.InboundSubscription;
import io.github.kthoms.operaton.connector.azurestoragequeue.inbound.PoisonHandling;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.model.bpmn.Bpmn;
import org.operaton.bpm.model.bpmn.BpmnModelInstance;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Property binding, the switch, the conditional bean and the plugin in a real engine (TEST-11). Add
 * a binding assertion for every property you add to {@link AzureStorageQueueConnectorProperties}.
 */
class AzureStorageQueueConnectorAutoConfigurationTest {

    private static final String PREFIX = AzureStorageQueueConnectorProperties.PREFIX + ".";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(AzureStorageQueueConnectorAutoConfiguration.class));

    private static final String ACCOUNT_KEY = "TOP-SECRET-ACCOUNT-KEY";

    @Configuration(proxyBeanMethods = false)
    static class EngineConfig {
        @Bean(destroyMethod = "close")
        ProcessEngine processEngine() {
            return new StandaloneInMemProcessEngineConfiguration()
                    .setJdbcUrl("jdbc:h2:mem:queue-starter-test;DB_CLOSE_DELAY=1000")
                    .setJobExecutorActivate(false)
                    .setDatabaseSchemaUpdate("true")
                    .buildProcessEngine();
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(AzureStorageQueueConnectorProperties.class)
    static class PropertiesOnly {}

    private final ApplicationContextRunner connected = runner.withUserConfiguration(EngineConfig.class)
            .withPropertyValues(
                    PREFIX + "connections.main.account-name=acct",
                    PREFIX + "connections.main.account-key=" + ACCOUNT_KEY);

    @Test
    void registersTheBeansForAConnection() {
        connected.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(QueueConnectionRegistry.class);
            assertThat(context)
                    .hasSingleBean(AzureStorageQueueConnectorPlugin.class)
                    .hasBean("azureStorageQueuePlugin");
            assertThat(context.getBean("azureStorageQueueSend")).isInstanceOf(QueueSendDelegate.class);
            assertThat(context.getBean("azureStorageQueueReceive")).isInstanceOf(QueueReceiveDelegate.class);
            assertThat(context.getBean("azureStorageQueuePeek")).isInstanceOf(QueueReceiveDelegate.class);
            assertThat(context.getBean("azureStorageQueueDelete")).isInstanceOf(QueueDeleteDelegate.class);
            assertThat(context.getBean(QueueConnectionRegistry.class)
                            .connection(null)
                            .name())
                    .isEqualTo("main");
            assertThat(context.getBean(AzureStorageQueueConnectorPlugin.class).getConsumers())
                    .isEmpty();
            assertThat(context.getBean(AzureStorageQueueConnectorProperties.class)
                            .isEnabled())
                    .isTrue();
        });
    }

    @Test
    void everyConnectionPropertyIsBound() {
        connected
                .withPropertyValues(
                        PREFIX + "connections.main.endpoint=https://acct.queue.core.windows.net",
                        PREFIX + "connections.main.message-encoding=BASE64",
                        PREFIX + "connections.main.call-timeout=20s",
                        PREFIX + "connections.main.connect-timeout=3s",
                        PREFIX + "connections.main.max-tries=2",
                        PREFIX + "connections.main.retry-delay=250ms",
                        PREFIX + "connections.main.max-body-bytes=1024",
                        PREFIX + "connections.main.max-receive-messages=16",
                        PREFIX + "connections.main.startup-timeout=15s",
                        PREFIX + "connections.main.create-queues=true")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    var config = context.getBean(QueueConnectionRegistry.class)
                            .connection(null)
                            .config();
                    assertThat(config.getEndpoint()).isEqualTo("https://acct.queue.core.windows.net");
                    assertThat(config.getMessageEncoding()).isEqualTo(QueueConnectionConfig.MessageEncoding.BASE64);
                    assertThat(config.getCallTimeout()).isEqualTo(Duration.ofSeconds(20));
                    assertThat(config.getConnectTimeout()).isEqualTo(Duration.ofSeconds(3));
                    assertThat(config.getMaxTries()).isEqualTo(2);
                    assertThat(config.getRetryDelay()).isEqualTo(Duration.ofMillis(250));
                    assertThat(config.getMaxBodyBytes()).isEqualTo(1024);
                    assertThat(config.getMaxReceiveMessages()).isEqualTo(16);
                    assertThat(config.getStartupTimeout()).isEqualTo(Duration.ofSeconds(15));
                    assertThat(config.isCreateQueues()).isTrue();
                    assertThat(config.toString()).doesNotContain(ACCOUNT_KEY);
                });
    }

    @Test
    void theEntraSettingsAreBound() {
        runner.withUserConfiguration(EngineConfig.class)
                .withPropertyValues(
                        PREFIX + "connections.main.endpoint=https://acct.queue.core.windows.net",
                        PREFIX + "connections.main.tenant-id=t",
                        PREFIX + "connections.main.client-id=c",
                        PREFIX + "connections.main.client-secret=s",
                        PREFIX + "connections.main.authority-host=https://login.microsoftonline.com")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    var config = context.getBean(QueueConnectionRegistry.class)
                            .connection(null)
                            .config();
                    assertThat(config.getTenantId()).isEqualTo("t");
                    assertThat(config.getClientId()).isEqualTo("c");
                    assertThat(config.getAuthorityHost()).isEqualTo("https://login.microsoftonline.com");
                });
    }

    @Test
    void theStringVariableLimitDefaultsTo2000AndIsBound() {
        connected.run(context -> assertThat(
                        context.getBean(QueueConnectionRegistry.class).stringVariableLimit())
                .isEqualTo(2000));
        connected
                .withPropertyValues(PREFIX + "string-variable-limit=3000")
                .run(context -> assertThat(
                                context.getBean(QueueConnectionRegistry.class).stringVariableLimit())
                        .isEqualTo(3000));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "4001"})
    void aStringVariableLimitOutsideOneTo4000StopsTheApplication(String limit) {
        connected
                .withPropertyValues(PREFIX + "string-variable-limit=" + limit)
                .run(context -> assertThat(context.getStartupFailure())
                        .hasStackTraceContaining("string-variable-limit must be between 1 and 4000, was " + limit));
    }

    @Test
    void noConnectionStopsTheApplicationAtStartup() {
        runner.withUserConfiguration(EngineConfig.class)
                .run(context -> assertThat(context.getStartupFailure())
                        .hasStackTraceContaining("No Azure Queue Storage connection configured"));
    }

    @Test
    void anInvalidConnectionStopsTheApplicationAtStartupWithoutTheSecret() {
        connected
                .withPropertyValues(PREFIX + "connections.main.max-tries=0")
                .run(context -> assertThat(context.getStartupFailure())
                        .hasStackTraceContaining("connection 'main'")
                        .hasStackTraceContaining("max-tries")
                        .satisfies(e -> assertThat(stackText(e)).doesNotContain(ACCOUNT_KEY)));
        connected
                .withPropertyValues(PREFIX + "connections.main.call-timeout=11m")
                .run(context -> assertThat(context.getStartupFailure()).hasStackTraceContaining("call-timeout"));
    }

    private static String stackText(Throwable e) {
        StringBuilder text = new StringBuilder();
        for (Throwable t = e; t != null; t = t.getCause()) {
            text.append(t.getMessage()).append('\n');
        }
        return text.toString();
    }

    @Test
    void subscriptionPropertiesAreBoundWithTheirDefaults() {
        new ApplicationContextRunner()
                .withUserConfiguration(PropertiesOnly.class)
                .withPropertyValues(
                        PREFIX + "default-connection=main",
                        PREFIX + "consumer.shutdown-timeout=45s",
                        PREFIX + "subscriptions[0].name=intake",
                        PREFIX + "subscriptions[0].connection=main",
                        PREFIX + "subscriptions[0].queue=work-items",
                        PREFIX + "subscriptions[0].action=correlate-message",
                        PREFIX + "subscriptions[0].message-name=work-done",
                        PREFIX + "subscriptions[0].tenant-id=t1",
                        PREFIX + "subscriptions[0].business-key=$.orderId",
                        PREFIX + "subscriptions[0].correlation-keys.orderId=$.orderId",
                        PREFIX + "subscriptions[0].variables.result=$.result",
                        PREFIX + "subscriptions[0].body-format=JSON",
                        PREFIX + "subscriptions[0].concurrency=3",
                        PREFIX + "subscriptions[0].batch-size=7",
                        PREFIX + "subscriptions[0].visibility-timeout=2m",
                        PREFIX + "subscriptions[0].poll-interval=500ms",
                        PREFIX + "subscriptions[0].retry-backoff=5s",
                        PREFIX + "subscriptions[0].max-dequeue-count=9",
                        PREFIX + "subscriptions[0].on-poison=poison-queue",
                        PREFIX + "subscriptions[0].poison-queue=intake-dead",
                        PREFIX + "subscriptions[0].max-json-depth=12",
                        PREFIX + "subscriptions[1].name=other",
                        PREFIX + "subscriptions[1].queue=other-q",
                        PREFIX + "subscriptions[1].action=start-process",
                        PREFIX + "subscriptions[1].process-definition-key=p")
                .run(context -> {
                    var properties = context.getBean(AzureStorageQueueConnectorProperties.class);
                    assertThat(properties.getDefaultConnection()).isEqualTo("main");
                    assertThat(properties.getConsumer().getShutdownTimeout()).isEqualTo(Duration.ofSeconds(45));
                    InboundSubscription s = properties.getSubscriptions().get(0).toSubscription();
                    assertThat(s.name()).isEqualTo("intake");
                    assertThat(s.connection()).isEqualTo("main");
                    assertThat(s.queue()).isEqualTo("work-items");
                    assertThat(s.action()).isEqualTo(InboundAction.CORRELATE_MESSAGE);
                    assertThat(s.messageName()).isEqualTo("work-done");
                    assertThat(s.tenantId()).isEqualTo("t1");
                    assertThat(s.businessKey()).isNotNull();
                    assertThat(s.correlationKeys()).containsOnlyKeys("orderId");
                    assertThat(s.variables()).containsOnlyKeys("result");
                    assertThat(s.bodyFormat()).isEqualTo(BodyFormat.JSON);
                    assertThat(s.concurrency()).isEqualTo(3);
                    assertThat(s.batchSize()).isEqualTo(7);
                    assertThat(s.visibilityTimeout()).isEqualTo(Duration.ofMinutes(2));
                    assertThat(s.pollInterval()).isEqualTo(Duration.ofMillis(500));
                    assertThat(s.retryBackoff()).isEqualTo(Duration.ofSeconds(5));
                    assertThat(s.maxDequeueCount()).isEqualTo(9);
                    assertThat(s.onPoison()).isEqualTo(PoisonHandling.POISON_QUEUE);
                    assertThat(s.poisonQueue()).isEqualTo("intake-dead");
                    assertThat(s.maxJsonDepth()).isEqualTo(12);

                    InboundSubscription defaults =
                            properties.getSubscriptions().get(1).toSubscription();
                    assertThat(defaults.concurrency()).isEqualTo(1);
                    assertThat(defaults.batchSize()).isEqualTo(10);
                    assertThat(defaults.poisonQueue()).isEqualTo("other-q-poison");
                    assertThat(defaults.maxDequeueCount()).isEqualTo(5);
                });
    }

    @Test
    void aTextSubscriptionIsBound() {
        new ApplicationContextRunner()
                .withUserConfiguration(PropertiesOnly.class)
                .withPropertyValues(
                        PREFIX + "subscriptions[0].name=t",
                        PREFIX + "subscriptions[0].queue=text-q",
                        PREFIX + "subscriptions[0].action=start-process",
                        PREFIX + "subscriptions[0].process-definition-key=p",
                        PREFIX + "subscriptions[0].body-format=TEXT",
                        PREFIX + "subscriptions[0].on-poison=DROP")
                .run(context -> {
                    InboundSubscription s = context.getBean(AzureStorageQueueConnectorProperties.class)
                            .getSubscriptions()
                            .get(0)
                            .toSubscription();
                    assertThat(s.bodyFormat()).isEqualTo(BodyFormat.TEXT);
                    assertThat(s.onPoison()).isEqualTo(PoisonHandling.DROP);
                    assertThat(s.poisonQueue()).isNull();
                });
    }

    @Test
    void anInvalidSubscriptionStopsTheApplicationAtStartup() {
        connected
                .withPropertyValues(
                        PREFIX + "subscriptions[0].name=bad",
                        PREFIX + "subscriptions[0].queue=work-items",
                        PREFIX + "subscriptions[0].action=start-process",
                        PREFIX + "subscriptions[0].process-definition-key=p",
                        PREFIX + "subscriptions[0].batch-size=33")
                .run(context -> assertThat(context.getStartupFailure()).hasStackTraceContaining("batch-size"));
    }

    @Test
    void registersThePluginByDefault() {
        connected.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context)
                    .hasSingleBean(AzureStorageQueueConnectorPlugin.class)
                    .hasBean("azureStorageQueuePlugin");
            assertThat(context.getBean(AzureStorageQueueConnectorProperties.class)
                            .isEnabled())
                    .isTrue();
        });
    }

    @Test
    void canBeSwitchedOff() {
        runner.withPropertyValues(PREFIX + "enabled=false").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(AzureStorageQueueConnectorPlugin.class);
        });
    }

    @Test
    void enabledTrueBindsExplicitly() {
        connected.withPropertyValues(PREFIX + "enabled=true").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(AzureStorageQueueConnectorPlugin.class);
            assertThat(context.getBean(AzureStorageQueueConnectorProperties.class)
                            .isEnabled())
                    .isTrue();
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
        connected.withUserConfiguration(UserPluginConfiguration.class).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(AzureStorageQueueConnectorPlugin.class);
            assertThat(context.getBean(AzureStorageQueueConnectorPlugin.class))
                    .isSameAs(UserPluginConfiguration.PLUGIN);
        });
    }

    @Test
    void theAutoConfiguredPluginRunsInAnEngine() {
        connected.run(context -> {
            AzureStorageQueueConnectorPlugin plugin = context.getBean(AzureStorageQueueConnectorPlugin.class);
            ProcessEngineConfigurationImpl configuration = new StandaloneInMemProcessEngineConfiguration();
            configuration.setProcessEngineName("azure-storage-queue-" + UUID.randomUUID());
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
    void theAutoConfiguredSendDelegateSendsAfterCommitAndAnInboundSubscriptionStartsAProcess() {
        QueueClient outbound = AzuriteSupport.newQueue();
        QueueClient inbound = AzuriteSupport.newQueue();
        // a subscription needs its poison queue
        new com.azure.storage.queue.QueueClientBuilder()
                .connectionString("DefaultEndpointsProtocol=http;AccountName=" + AzuriteSupport.ACCOUNT + ";AccountKey="
                        + AzuriteSupport.KEY + ";QueueEndpoint=" + AzuriteSupport.endpoint() + ";")
                .queueName(inbound.getQueueName() + "-poison")
                .buildClient()
                .create();
        runner.withUserConfiguration(EngineConfig.class)
                .withPropertyValues(
                        PREFIX + "connections.main.endpoint=" + AzuriteSupport.endpoint(),
                        PREFIX + "connections.main.account-name=" + AzuriteSupport.ACCOUNT,
                        PREFIX + "connections.main.account-key=" + AzuriteSupport.KEY,
                        PREFIX + "connections.main.allow-insecure-http=true",
                        PREFIX + "connections.main.max-tries=1",
                        PREFIX + "subscriptions[0].name=intake",
                        PREFIX + "subscriptions[0].queue=" + inbound.getQueueName(),
                        PREFIX + "subscriptions[0].action=start-process",
                        PREFIX + "subscriptions[0].process-definition-key=queueStarted",
                        PREFIX + "subscriptions[0].business-key=$.id",
                        PREFIX + "subscriptions[0].variables.amount=$.amount",
                        PREFIX + "subscriptions[0].poll-interval=100ms")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    AzureStorageQueueConnectorPlugin plugin = context.getBean(AzureStorageQueueConnectorPlugin.class);
                    ProcessEngineConfigurationImpl configuration = new StandaloneInMemProcessEngineConfiguration();
                    configuration.setProcessEngineName("azure-storage-queue-" + UUID.randomUUID());
                    configuration.setJdbcUrl("jdbc:h2:mem:" + UUID.randomUUID());
                    // the delegate beans of the Spring context, as the engine's Spring integration would resolve them
                    java.util.Map<Object, Object> beans = new java.util.HashMap<>();
                    beans.put("azureStorageQueueSend", context.getBean("azureStorageQueueSend"));
                    configuration.setBeans(beans);
                    configuration.getProcessEnginePlugins().add(plugin);
                    ProcessEngine engine = configuration.buildProcessEngine();
                    try {
                        engine.getRepositoryService()
                                .createDeployment()
                                .addString("send.bpmn", process("sendProcess", "${azureStorageQueueSend}", outbound))
                                .deploy();

                        // outbound: the auto-configured delegate bean sends after the commit
                        engine.getRuntimeService().startProcessInstanceByKey("sendProcess");
                        await().atMost(Duration.ofSeconds(30))
                                .until(() -> outbound.peekMessages(32, null, null).stream()
                                                .count()
                                        == 1);
                        assertThat(outbound.peekMessages(1, null, null)
                                        .iterator()
                                        .next()
                                        .getMessageText())
                                .isEqualTo("from the starter");

                        // inbound: the subscription, started by the starter's lifecycle with the context's engine,
                        // starts the process with the mapped variables
                        ProcessEngine contextEngine = context.getBean(ProcessEngine.class);
                        contextEngine
                                .getRepositoryService()
                                .createDeployment()
                                .addString("started.bpmn", process("queueStarted", null, null))
                                .deploy();
                        inbound.sendMessage("{\"id\":\"starter-1\",\"amount\":7}");
                        await().atMost(Duration.ofSeconds(30))
                                .until(() -> contextEngine
                                                .getRuntimeService()
                                                .createProcessInstanceQuery()
                                                .processInstanceBusinessKey("starter-1")
                                                .count()
                                        == 1);
                        String id = contextEngine
                                .getRuntimeService()
                                .createProcessInstanceQuery()
                                .processInstanceBusinessKey("starter-1")
                                .singleResult()
                                .getId();
                        assertThat(contextEngine.getRuntimeService().getVariable(id, "amount"))
                                .isEqualTo(7L);
                        await().atMost(Duration.ofSeconds(10))
                                .until(() -> inbound.peekMessages(32, null, null).stream()
                                                .count()
                                        == 0);
                    } finally {
                        engine.close();
                    }
                });
    }

    /** A process that waits in a user task; with a delegate expression it first sends "from the starter" to the queue. */
    private static String process(String key, String delegateExpression, QueueClient queue) {
        String step = delegateExpression == null ? "" : """
                    <serviceTask id="step" operaton:delegateExpression="%s">
                      <extensionElements>
                        <operaton:inputOutput>
                          <operaton:inputParameter name="queue">%s</operaton:inputParameter>
                          <operaton:inputParameter name="message">from the starter</operaton:inputParameter>
                        </operaton:inputOutput>
                      </extensionElements>
                    </serviceTask>
                    <sequenceFlow id="f2" sourceRef="step" targetRef="wait"/>
                    """.formatted(delegateExpression, queue.getQueueName());
        return """
                <definitions xmlns="http://www.omg.org/spec/BPMN/20100524/MODEL"
                             xmlns:operaton="http://operaton.org/schema/1.0/bpmn"
                             targetNamespace="http://operaton.org/extensions/test">
                  <process id="%s" isExecutable="true" operaton:historyTimeToLive="1">
                    <startEvent id="start"/>
                    <sequenceFlow id="f1" sourceRef="start" targetRef="%s"/>
                    %s
                    <userTask id="wait"/>
                  </process>
                </definitions>
                """.formatted(key, delegateExpression == null ? "wait" : "step", step);
    }

    @Configuration(proxyBeanMethods = false)
    static class UserPluginConfiguration {

        static final AzureStorageQueueConnectorPlugin PLUGIN = plugin();

        private static AzureStorageQueueConnectorPlugin plugin() {
            QueueConnectionConfig config = new QueueConnectionConfig();
            config.setAccountName("acct");
            config.setAccountKey("not-a-real-key");
            AzureStorageQueueConnectorPlugin plugin = new AzureStorageQueueConnectorPlugin();
            plugin.setConnections(java.util.Map.of("user", config));
            plugin.setAutoStartConsumers(false);
            return plugin;
        }

        @Bean
        AzureStorageQueueConnectorPlugin azureStorageQueuePlugin() {
            return PLUGIN;
        }
    }
}
