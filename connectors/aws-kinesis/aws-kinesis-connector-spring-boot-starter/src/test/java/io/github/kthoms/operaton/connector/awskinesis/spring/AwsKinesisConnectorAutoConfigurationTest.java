/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awskinesis.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.awskinesis.AwsKinesisConnectorPlugin;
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
 * a binding assertion for every property you add to {@link AwsKinesisConnectorProperties}.
 */
class AwsKinesisConnectorAutoConfigurationTest {

    private static final String PREFIX = AwsKinesisConnectorProperties.PREFIX + ".";

    private static final String CONNECTION = PREFIX + "connections.aws.";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(AwsKinesisConnectorAutoConfiguration.class))
            .withPropertyValues(CONNECTION + "region=eu-west-1");

    @Test
    void registersThePluginByDefault() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(AwsKinesisConnectorPlugin.class).hasBean("awsKinesisConnectorPlugin");
            assertThat(context.getBean(AwsKinesisConnectorProperties.class).isEnabled())
                    .isTrue();
        });
    }

    @Test
    void canBeSwitchedOff() {
        runner.withPropertyValues(PREFIX + "enabled=false").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(AwsKinesisConnectorPlugin.class);
        });
    }

    @Test
    void enabledTrueBindsExplicitly() {
        runner.withPropertyValues(PREFIX + "enabled=true").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(AwsKinesisConnectorPlugin.class);
            assertThat(context.getBean(AwsKinesisConnectorProperties.class).isEnabled())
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
    void noConnectionStopsTheStartupLoudly() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AwsKinesisConnectorAutoConfiguration.class))
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void everyPropertyBinds() {
        runner.withPropertyValues(
                        PREFIX + "default-connection=aws",
                        PREFIX + "string-variable-limit=4000",
                        PREFIX + "delivery.failure-mode=THROW",
                        PREFIX + "delivery.after-commit.threads=2",
                        PREFIX + "delivery.after-commit.queue-capacity=50",
                        PREFIX + "delivery.after-commit.shutdown-timeout=7s",
                        PREFIX + "consumer.shutdown-timeout=9s",
                        CONNECTION + "endpoint=http://localhost:4566",
                        CONNECTION + "dynamo-db-endpoint=http://localhost:4567",
                        CONNECTION + "access-key=a",
                        CONNECTION + "secret-key=s",
                        CONNECTION + "connect-timeout=3s",
                        CONNECTION + "socket-timeout=4s",
                        CONNECTION + "api-call-attempt-timeout=5s",
                        CONNECTION + "api-call-timeout=6s",
                        CONNECTION + "max-call-duration=8s",
                        CONNECTION + "max-connections=7",
                        CONNECTION + "max-record-bytes=2048",
                        CONNECTION + "max-batch-records=20",
                        CONNECTION + "max-batch-bytes=4096",
                        CONNECTION + "put-records-max-attempts=2",
                        CONNECTION + "checkpoint-store=MEMORY",
                        CONNECTION + "checkpoint-table=my-table",
                        CONNECTION + "create-checkpoint-table=true",
                        CONNECTION + "worker-id=node-1")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    AwsKinesisConnectorProperties properties = context.getBean(AwsKinesisConnectorProperties.class);
                    assertThat(properties.getDefaultConnection()).isEqualTo("aws");
                    assertThat(properties.getStringVariableLimit()).isEqualTo(4000);
                    assertThat(properties.getDelivery().getFailureMode().name()).isEqualTo("THROW");
                    assertThat(properties.getDelivery().getAfterCommit().getThreads())
                            .isEqualTo(2);
                    assertThat(properties.getDelivery().getAfterCommit().getQueueCapacity())
                            .isEqualTo(50);
                    assertThat(properties.getDelivery().getAfterCommit().getShutdownTimeout())
                            .isEqualTo(java.time.Duration.ofSeconds(7));
                    assertThat(properties.getConsumer().getShutdownTimeout())
                            .isEqualTo(java.time.Duration.ofSeconds(9));
                    var config = properties.getConnections().get("aws");
                    assertThat(config.getEndpoint()).isEqualTo("http://localhost:4566");
                    assertThat(config.getDynamoDbEndpoint()).isEqualTo("http://localhost:4567");
                    assertThat(config.getRegion()).isEqualTo("eu-west-1");
                    assertThat(config.getAccessKey()).isEqualTo("a");
                    assertThat(config.getSecretKey()).isEqualTo("s");
                    assertThat(config.getConnectTimeout()).isEqualTo(java.time.Duration.ofSeconds(3));
                    assertThat(config.getSocketTimeout()).isEqualTo(java.time.Duration.ofSeconds(4));
                    assertThat(config.getApiCallAttemptTimeout()).isEqualTo(java.time.Duration.ofSeconds(5));
                    assertThat(config.getApiCallTimeout()).isEqualTo(java.time.Duration.ofSeconds(6));
                    assertThat(config.getMaxCallDuration()).isEqualTo(java.time.Duration.ofSeconds(8));
                    assertThat(config.getMaxConnections()).isEqualTo(7);
                    assertThat(config.getMaxRecordBytes()).isEqualTo(2048);
                    assertThat(config.getMaxBatchRecords()).isEqualTo(20);
                    assertThat(config.getMaxBatchBytes()).isEqualTo(4096);
                    assertThat(config.getPutRecordsMaxAttempts()).isEqualTo(2);
                    assertThat(config.getCheckpointStore().name()).isEqualTo("MEMORY");
                    assertThat(config.getCheckpointTable()).isEqualTo("my-table");
                    assertThat(config.isCreateCheckpointTable()).isTrue();
                    assertThat(config.getWorkerId()).isEqualTo("node-1");
                });
    }

    @Test
    void everySubscriptionPropertyBindsAndBuilds() {
        String s = PREFIX + "subscriptions[0].";
        runner.withPropertyValues(
                        s + "name=orders",
                        s + "connection=aws",
                        s + "stream=order-events",
                        s + "action=correlate-message",
                        s + "message-name=payment-received",
                        s + "tenant-id=acme",
                        s + "business-key=$.orderId",
                        s + "correlation-keys.orderId=$.orderId",
                        s + "variables.amount=$.amount",
                        s + "body-format=JSON",
                        s + "start-position=EARLIEST",
                        s + "max-records=50",
                        s + "poll-interval=500ms",
                        s + "retry-backoff=2s",
                        s + "max-retry-backoff=20s",
                        s + "max-attempts=7",
                        s + "on-failure=SKIP",
                        s + "max-body-bytes=2048",
                        s + "max-json-depth=10",
                        s + "deduplicate=false",
                        s + "lease-duration=20s",
                        s + "shard-refresh-interval=30s",
                        s + "clock-skew-margin=90s",
                        s + "max-shards=10")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    var subscription = context.getBean(AwsKinesisConnectorProperties.class)
                            .getSubscriptions()
                            .get(0)
                            .toSubscription();
                    assertThat(subscription.name()).isEqualTo("orders");
                    // the README spelling (kebab case) binds to the enum
                    assertThat(subscription.action().name()).isEqualTo("CORRELATE_MESSAGE");
                    assertThat(subscription.stream()).isEqualTo("order-events");
                    assertThat(subscription.maxRecords()).isEqualTo(50);
                    assertThat(subscription.pollInterval()).isEqualTo(java.time.Duration.ofMillis(500));
                    assertThat(subscription.maxAttempts()).isEqualTo(7);
                    assertThat(subscription.maxBodyBytes()).isEqualTo(2048);
                    assertThat(subscription.maxJsonDepth()).isEqualTo(10);
                    assertThat(subscription.deduplicate()).isFalse();
                    assertThat(subscription.leaseDuration()).isEqualTo(java.time.Duration.ofSeconds(20));
                    assertThat(subscription.maxShards()).isEqualTo(10);
                    assertThat(subscription.clockSkewMargin()).isEqualTo(java.time.Duration.ofSeconds(90));
                    assertThat(subscription.onFailure().name()).isEqualTo("SKIP");
                    assertThat(subscription.startPosition().name()).isEqualTo("EARLIEST");
                });
    }

    @Test
    void anInvalidSubscriptionValueIsNamedInTheUsersSpelling() {
        String s = PREFIX + "subscriptions[0].";
        runner.withPropertyValues(
                        s + "name=orders",
                        s + "stream=order-events",
                        s + "action=START_PROCESS",
                        s + "process-definition-key=p",
                        s + "max-records=10001")
                .run(context -> assertThat(context).hasFailed().getFailure().hasStackTraceContaining("max-records"));
    }

    @Test
    void theDelegateBeansAreRegistered() {
        runner.run(context -> assertThat(context).hasBean("kinesisPutRecord").hasBean("kinesisPutRecords"));
    }

    @Test
    void anOutOfRangeConsumerShutdownTimeoutFailsTheStartup() {
        runner.withPropertyValues(PREFIX + "consumer.shutdown-timeout=10m")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void aUserBeanReplacesTheDefault() {
        runner.withUserConfiguration(UserPluginConfiguration.class).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(AwsKinesisConnectorPlugin.class);
            assertThat(context.getBean(AwsKinesisConnectorPlugin.class)).isSameAs(UserPluginConfiguration.PLUGIN);
        });
    }

    @Test
    void theAutoConfiguredPluginRunsInAnEngine() {
        runner.run(context -> {
            AwsKinesisConnectorPlugin plugin = context.getBean(AwsKinesisConnectorPlugin.class);
            ProcessEngineConfigurationImpl configuration = new StandaloneInMemProcessEngineConfiguration();
            configuration.setProcessEngineName("aws-kinesis-" + UUID.randomUUID());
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

    @Configuration(proxyBeanMethods = false)
    static class UserPluginConfiguration {

        static final AwsKinesisConnectorPlugin PLUGIN = new AwsKinesisConnectorPlugin();

        @Bean
        AwsKinesisConnectorPlugin awsKinesisConnectorPlugin() {
            return PLUGIN;
        }
    }
}
