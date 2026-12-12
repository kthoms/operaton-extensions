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
package io.github.kthoms.operaton.connector.nats.spring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.kthoms.operaton.connector.nats.NatsConnectorPlugin;
import io.github.kthoms.operaton.connector.nats.connector.NatsPublishDelegate;
import io.github.kthoms.operaton.connector.nats.connector.NatsRequestDelegate;
import io.github.kthoms.operaton.connector.nats.consumer.DeliverFrom;
import io.github.kthoms.operaton.connector.nats.consumer.InboundAction;
import io.github.kthoms.operaton.connector.nats.consumer.NatsSubscription;
import io.github.kthoms.operaton.connector.nats.consumer.PoisonHandling;
import io.github.kthoms.operaton.connector.nats.publisher.AfterCommitDispatcher;
import io.github.kthoms.operaton.connector.nats.server.NatsServers;
import io.nats.client.Options;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Auto-configuration and property binding; no server is needed (connections open lazily). */
class NatsConnectorAutoConfigurationTest {

    @Configuration(proxyBeanMethods = false)
    static class EngineConfig {
        @Bean(destroyMethod = "close")
        ProcessEngine processEngine() {
            return new StandaloneInMemProcessEngineConfiguration()
                    .setJdbcUrl("jdbc:h2:mem:nats-starter-test;DB_CLOSE_DELAY=1000")
                    .setJobExecutorActivate(false)
                    .setDatabaseSchemaUpdate("true")
                    .buildProcessEngine();
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class OneOptions {
        @Bean
        Options natsOptions() {
            return new Options.Builder().server("nats://localhost:1").build();
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class TwoOptions {
        @Bean
        Options tlsOptions() {
            return new Options.Builder().server("tls://localhost:1").build();
        }

        @Bean
        Options plainOptions() {
            return new Options.Builder().server("nats://localhost:2").build();
        }
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(NatsConnectorAutoConfiguration.class))
            .withUserConfiguration(EngineConfig.class);

    @Test
    void nothingIsConfiguredWithoutServersOrOptions() {
        runner.run(context -> assertThat(context).doesNotHaveBean(NatsConnectorPlugin.class));
    }

    @Test
    void serversFromPropertiesBecomeNamedServersWithDelegates() {
        runner.withPropertyValues(
                        "operaton.extensions.connector.nats.servers.main.urls=nats://h1:4222,nats://h2:4222",
                        "operaton.extensions.connector.nats.servers.main.username=app",
                        "operaton.extensions.connector.nats.servers.main.password=s3cr3t",
                        "operaton.extensions.connector.nats.servers.audit.urls=nats://audit:4222",
                        "operaton.extensions.connector.nats.servers.audit.token=t0k3n",
                        "operaton.extensions.connector.nats.default-server=main")
                .run(context -> {
                    assertThat(context).hasSingleBean(NatsConnectorPlugin.class);
                    assertThat(context.getBean("natsPublish")).isInstanceOf(NatsPublishDelegate.class);
                    assertThat(context.getBean("natsRequest")).isInstanceOf(NatsRequestDelegate.class);
                    NatsServers servers = context.getBean(NatsServers.class);
                    assertThat(servers.names()).containsExactly("audit", "main");
                    assertThat(servers.get(null).name()).isEqualTo("main");
                    assertThat(servers.get("main").config().describe())
                            .contains("h1")
                            .contains("h2");
                    assertThat(servers.get("main").config().toString()).doesNotContain("s3cr3t");
                    assertThat(servers.get("audit").config().toString()).doesNotContain("t0k3n");
                });
    }

    @Test
    void mapsTheStringVariableLimitWithDefault2000() {
        runner.withUserConfiguration(OneOptions.class)
                .run(context -> assertThat(
                                context.getBean(NatsConnectorPlugin.class).getStringVariableLimit())
                        .isEqualTo(2000));
        runner.withUserConfiguration(OneOptions.class)
                .withPropertyValues("operaton.extensions.connector.nats.string-variable-limit=4000")
                .run(context -> {
                    assertThat(context.getBean(NatsConnectorPlugin.class).getStringVariableLimit())
                            .isEqualTo(4000);
                    assertThat(context.getBean("natsRequest")).isInstanceOf(NatsRequestDelegate.class);
                });
    }

    @Test
    void aStringVariableLimitOutsideOneTo4000StopsTheStart() {
        for (String value : new String[] {"0", "-1", "4001"}) {
            runner.withUserConfiguration(OneOptions.class)
                    .withPropertyValues("operaton.extensions.connector.nats.string-variable-limit=" + value)
                    .run(context -> assertThat(context)
                            .hasFailed()
                            .getFailure()
                            .hasStackTraceContaining("string-variable-limit must be between 1 and 4000, was " + value));
        }
    }

    private static final String PUBLISHER = "operaton.extensions.connector.nats.publisher.";

    private static AfterCommitDispatcher.Task blocking(java.util.concurrent.CountDownLatch release) {
        return new AfterCommitDispatcher.Task() {
            @Override
            public void run() {
                try {
                    release.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }

            @Override
            public String description() {
                return "blocking test task";
            }

            @Override
            public void onAbandoned(RuntimeException reason) {}
        };
    }

    @Test
    void theSenderThreadsAreConfiguredBoundedAndClosedWithTheContext() {
        java.util.concurrent.atomic.AtomicReference<AfterCommitDispatcher> closed =
                new java.util.concurrent.atomic.AtomicReference<>();
        runner.withUserConfiguration(OneOptions.class)
                .withPropertyValues(
                        PUBLISHER + "threads=2", PUBLISHER + "queue-capacity=7", PUBLISHER + "shutdown-timeout=2s")
                .run(context -> {
                    AfterCommitDispatcher dispatcher =
                            context.getBean(NatsServers.class).dispatcher();
                    closed.set(dispatcher);
                    // 2 threads and 7 places: the tenth task is rejected
                    java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
                    for (int i = 0; i < 9; i++) {
                        dispatcher.submit(blocking(release));
                    }
                    assertThatThrownBy(() -> dispatcher.submit(blocking(release)))
                            .isInstanceOf(java.util.concurrent.RejectedExecutionException.class);
                    release.countDown();
                });
        // the context is closed: the sender threads no longer accept messages
        assertThatThrownBy(() -> closed.get().submit(blocking(new java.util.concurrent.CountDownLatch(0))))
                .isInstanceOf(java.util.concurrent.RejectedExecutionException.class);
    }

    @Test
    void invalidSenderSettingsPreventStartup() {
        for (String invalid : new String[] {
            "threads=0", "threads=257", "queue-capacity=0", "shutdown-timeout=0s", "shutdown-timeout=10m"
        }) {
            runner.withUserConfiguration(OneOptions.class)
                    .withPropertyValues(PUBLISHER + invalid)
                    .run(context -> assertThat(context)
                            .as(invalid)
                            .hasFailed()
                            .getFailure()
                            .hasStackTraceContaining("after-commit"));
        }
    }

    @Test
    void aSingleOptionsBeanBecomesTheDefaultServer() {
        runner.withUserConfiguration(OneOptions.class).run(context -> {
            NatsServers servers = context.getBean(NatsServers.class);
            assertThat(servers.names()).containsExactly("default");
            assertThat(servers.get(null).config().options()).isNotNull();
            assertThat(servers.get(null).config().describe()).contains("localhost:1");
        });
    }

    @Test
    void namedServersCanUseOptionsBeans() {
        runner.withUserConfiguration(TwoOptions.class)
                .withPropertyValues(
                        "operaton.extensions.connector.nats.servers.secure.options-bean=tlsOptions",
                        "operaton.extensions.connector.nats.servers.plain.options-bean=plainOptions")
                .run(context -> {
                    NatsServers servers = context.getBean(NatsServers.class);
                    assertThat(servers.get("secure").config().describe()).contains("tls://localhost:1");
                    assertThat(servers.get("plain").config().describe()).contains("nats://localhost:2");
                });
    }

    /** An Options bean replaces the individual settings: setting both must fail, not silently drop one. */
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(
            strings = {
                "urls=nats://other:4222",
                "username=alice",
                "password=s3cr3t",
                "token=t0k3n",
                "credentials-file=/nope.creds",
                "ca-certificate=/nope.pem",
                "trust-store=/nope.p12",
                "key-store=/nope.p12"
            })
    void anOptionsBeanCombinedWithAnotherConnectionSettingPreventsStartup(String setting) {
        runner.withUserConfiguration(OneOptions.class)
                .withPropertyValues(
                        "operaton.extensions.connector.nats.servers.main.options-bean=natsOptions",
                        "operaton.extensions.connector.nats.servers.main." + setting)
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("cannot be combined with urls, credentials or TLS settings")
                        .satisfies(
                                e -> assertThat(e.getMessage() + e.getCause()).doesNotContain("s3cr3t")));
    }

    @Test
    void anOpenTlsUrlPreventsStartupUnlessAllowedExplicitly() {
        runner.withPropertyValues("operaton.extensions.connector.nats.servers.main.urls=opentls://h:4222")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("opentls")
                        .hasStackTraceContaining("allowInsecureTls"));
        runner.withPropertyValues(
                        "operaton.extensions.connector.nats.servers.main.urls=opentls://h:4222",
                        "operaton.extensions.connector.nats.servers.main.allow-insecure-tls=true")
                .run(context -> assertThat(context.getBean(NatsServers.class)
                                .get("main")
                                .config()
                                .allowInsecureTls())
                        .isTrue());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"0s", "-1s", "0ms"})
    void aShutdownTimeoutOfZeroOrLessPreventsStartup(String timeout) {
        runner.withUserConfiguration(OneOptions.class)
                .withPropertyValues("operaton.extensions.connector.nats.consumer.shutdown-timeout=" + timeout)
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("shutdownTimeoutMillis must be positive"));
    }

    @Test
    void severalOptionsBeansWithoutNamesPreventStartup() {
        runner.withUserConfiguration(TwoOptions.class)
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("there are several Options beans"));
    }

    @Test
    void unknownOptionsBeanPreventsStartup() {
        runner.withUserConfiguration(OneOptions.class)
                .withPropertyValues("operaton.extensions.connector.nats.servers.main.options-bean=nope")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("there is no Options bean 'nope'"));
    }

    @Test
    void serverWithoutUrlsOrOptionsPreventsStartupLoudly() {
        runner.withPropertyValues("operaton.extensions.connector.nats.servers.main.username=x")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("at least one non-blank url"));
    }

    @Test
    void subscriptionsAreBoundAndValidated() {
        NatsConnectorProperties properties = new Binder(new MapConfigurationPropertySource(Map.ofEntries(
                        Map.entry("operaton.extensions.connector.nats.subscriptions[0].name", "orders"),
                        Map.entry("operaton.extensions.connector.nats.subscriptions[0].stream", "ORDERS"),
                        Map.entry("operaton.extensions.connector.nats.subscriptions[0].durable", "engine"),
                        Map.entry("operaton.extensions.connector.nats.subscriptions[0].filter-subject", "orders.>"),
                        Map.entry("operaton.extensions.connector.nats.subscriptions[0].deliver-from", "new"),
                        Map.entry("operaton.extensions.connector.nats.subscriptions[0].ack-wait", "45s"),
                        Map.entry("operaton.extensions.connector.nats.subscriptions[0].max-deliver", "9"),
                        Map.entry("operaton.extensions.connector.nats.subscriptions[0].action", "start-process"),
                        Map.entry(
                                "operaton.extensions.connector.nats.subscriptions[0].process-definition-key",
                                "order-process"),
                        Map.entry("operaton.extensions.connector.nats.subscriptions[0].business-key", "$.orderId"),
                        Map.entry("operaton.extensions.connector.nats.subscriptions[0].variables.amount", "$.amount"),
                        Map.entry("operaton.extensions.connector.nats.subscriptions[0].on-poison", "dead-letter"),
                        Map.entry(
                                "operaton.extensions.connector.nats.subscriptions[0].dead-letter-subject",
                                "dlq.orders"),
                        Map.entry("operaton.extensions.connector.nats.subscriptions[0].concurrency", "3"),
                        Map.entry("operaton.extensions.connector.nats.subscriptions[0].max-body-bytes", "2048"),
                        Map.entry("operaton.extensions.connector.nats.subscriptions[0].initial-backoff", "250ms"))))
                .bind("operaton.extensions.connector.nats", NatsConnectorProperties.class)
                .get();

        NatsSubscription subscription = properties.getSubscriptions().get(0).toSubscription();

        assertThat(subscription.stream()).isEqualTo("ORDERS");
        assertThat(subscription.durable()).isEqualTo("engine");
        assertThat(subscription.filterSubject()).isEqualTo("orders.>");
        assertThat(subscription.deliverFrom()).isEqualTo(DeliverFrom.NEW);
        assertThat(subscription.ackWait()).isEqualTo(Duration.ofSeconds(45));
        assertThat(subscription.maxDeliver()).isEqualTo(9);
        assertThat(subscription.action()).isEqualTo(InboundAction.START_PROCESS);
        assertThat(subscription.onPoison()).isEqualTo(PoisonHandling.DEAD_LETTER);
        assertThat(subscription.deadLetterSubject()).isEqualTo("dlq.orders");
        assertThat(subscription.concurrency()).isEqualTo(3);
        assertThat(subscription.maxBodyBytes()).isEqualTo(2048);
        assertThat(subscription.initialBackoff()).isEqualTo(Duration.ofMillis(250));
        assertThat(subscription.variables()).containsOnlyKeys("amount");
    }

    @Test
    void invalidSubscriptionPreventsStartup() {
        runner.withUserConfiguration(OneOptions.class)
                .withPropertyValues(
                        "operaton.extensions.connector.nats.subscriptions[0].name=broken",
                        "operaton.extensions.connector.nats.subscriptions[0].stream=S",
                        "operaton.extensions.connector.nats.subscriptions[0].durable=d",
                        "operaton.extensions.connector.nats.subscriptions[0].filter-subject=a.b",
                        "operaton.extensions.connector.nats.subscriptions[0].action=correlate-message")
                .run(context ->
                        assertThat(context).hasFailed().getFailure().hasStackTraceContaining("requires messageName"));
    }
}
