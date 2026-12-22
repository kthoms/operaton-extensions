/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.cloudevents.spring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.kthoms.operaton.connector.cloudevents.CloudEventsConnectorPlugin;
import io.github.kthoms.operaton.connector.cloudevents.connector.CloudEventsDelegate;
import io.github.kthoms.operaton.connector.cloudevents.outbound.CloudEventTargets;
import java.lang.reflect.Proxy;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.ProcessEngineConfiguration;
import org.operaton.bpm.engine.RepositoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.assertj.AssertableWebApplicationContext;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

@ExtendWith(OutputCaptureExtension.class)
class CloudEventsStarterTest {

    private static final String PREFIX = "operaton.extensions.connector.cloudevents.";
    private static final String EVENT = "{\"specversion\":\"1.0\",\"id\":\"%s\",\"source\":\"/orders-service\","
            + "\"type\":\"com.acme.order.placed\",\"subject\":\"order/1\","
            + "\"data\":{\"orderId\":\"%s\",\"customer\":{\"name\":\"Ada\"}}}";

    @Configuration
    @EnableWebMvc
    static class EngineConfig {
        @Bean(destroyMethod = "close")
        ProcessEngine processEngine() {
            StandaloneInMemProcessEngineConfiguration c = new StandaloneInMemProcessEngineConfiguration();
            c.setJdbcUrl("jdbc:h2:mem:starter-" + System.nanoTime() + ";DB_CLOSE_DELAY=1000");
            c.setJobExecutorActivate(false);
            ProcessEngine engine = c.buildProcessEngine();
            engine.getRepositoryService()
                    .createDeployment()
                    .addClasspathResource("starters.bpmn")
                    .deploy();
            return engine;
        }
    }

    private final WebApplicationContextRunner runner = new WebApplicationContextRunner()
            .withUserConfiguration(EngineConfig.class)
            .withConfiguration(AutoConfigurations.of(CloudEventsConnectorAutoConfiguration.class));

    private static MockMvc mvc(AssertableWebApplicationContext context) {
        return MockMvcBuilders.webAppContextSetup(context).build();
    }

    private WebApplicationContextRunner inbound() {
        return runner.withPropertyValues(
                PREFIX + "inbound.enabled=true",
                PREFIX + "inbound.token=tok-secret-value",
                PREFIX + "inbound.max-body-size=512B",
                PREFIX + "inbound.routes.placed.type=com.acme.order.*",
                PREFIX + "inbound.routes.placed.subject=order/*",
                PREFIX + "inbound.routes.placed.process-definition-key=starter",
                PREFIX + "inbound.routes.placed.business-key=$.orderId",
                PREFIX + "inbound.routes.placed.variables.customer=$.customer.name");
    }

    @Test
    void anEngineConfigurationThatIsNotAnImplementationStopsTheApplicationAtStartup() {
        ProcessEngineConfiguration foreign = new ProcessEngineConfiguration() {
            @Override
            public ProcessEngine buildProcessEngine() {
                throw new UnsupportedOperationException("not needed by the test");
            }
        };
        ProcessEngine engine = (ProcessEngine) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[] {ProcessEngine.class}, (proxy, method, args) -> {
                    return switch (method.getName()) {
                        case "getProcessEngineConfiguration" -> foreign;
                        case "getRuntimeService" ->
                            Proxy.newProxyInstance(
                                    getClass().getClassLoader(), new Class<?>[] {RuntimeService.class}, (p, m, a) -> {
                                        throw new UnsupportedOperationException(m.getName());
                                    });
                        case "getRepositoryService" ->
                            Proxy.newProxyInstance(
                                    getClass().getClassLoader(),
                                    new Class<?>[] {RepositoryService.class},
                                    (p, m, a) -> {
                                        throw new UnsupportedOperationException(m.getName());
                                    });
                        default -> throw new UnsupportedOperationException(method.getName());
                    };
                });

        new WebApplicationContextRunner()
                .withBean(ProcessEngine.class, () -> engine)
                .withConfiguration(AutoConfigurations.of(CloudEventsConnectorAutoConfiguration.class))
                .withPropertyValues(
                        PREFIX + "inbound.enabled=true",
                        PREFIX + "inbound.token=tok-secret-value",
                        PREFIX + "inbound.routes.placed.type=com.acme.order.*",
                        PREFIX + "inbound.routes.placed.process-definition-key=starter")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("not a ProcessEngineConfigurationImpl"));
    }

    @Test
    void nothingIsConfiguredByDefault() {
        runner.run(context -> {
            assertThat(context).doesNotHaveBean(CloudEventsConnectorPlugin.class);
            assertThat(context).doesNotHaveBean(CloudEventsController.class);
        });
    }

    @Test
    void targetsCreateThePluginAndTheDelegateBean() {
        runner.withPropertyValues(
                        PREFIX + "targets.crm.url=https://crm.example.com/events",
                        PREFIX + "targets.crm.bearer-token=very-secret",
                        PREFIX + "targets.crm.default-source=/operaton/orders",
                        PREFIX + "targets.crm.mode=structured",
                        PREFIX + "targets.crm.request-timeout=3s",
                        PREFIX + "targets.audit.url=http://localhost:9/audit",
                        PREFIX + "targets.audit.headers.X-Tenant=acme",
                        PREFIX + "default-target=crm")
                .run(context -> {
                    assertThat(context).hasSingleBean(CloudEventsConnectorPlugin.class);
                    assertThat(context.getBean("cloudevents")).isInstanceOf(CloudEventsDelegate.class);
                    CloudEventTargets targets = context.getBean(CloudEventTargets.class);
                    assertThat(targets.names()).containsExactlyInAnyOrder("crm", "audit");
                    var crm = targets.get(null).target();
                    assertThat(crm.name()).isEqualTo("crm");
                    assertThat(crm.defaultMode().name()).isEqualTo("STRUCTURED");
                    assertThat(crm.requestTimeout().toSeconds()).isEqualTo(3);
                    assertThat(crm.defaultSource()).isEqualTo("/operaton/orders");
                    assertThat(targets.get("audit").target().headers()).containsEntry("X-Tenant", "acme");
                    assertThat(crm.toString()).doesNotContain("very-secret");
                    assertThat(context).doesNotHaveBean(CloudEventsController.class);
                });
    }

    @Test
    void theSenderThreadsAreConfiguredBoundedAndClosedWithTheContext() {
        AtomicReference<CloudEventTargets> closed = new AtomicReference<>();
        runner.withPropertyValues(
                        PREFIX + "targets.crm.url=https://crm.example.com/events",
                        PREFIX + "delivery.threads=2",
                        PREFIX + "delivery.queue-capacity=7",
                        PREFIX + "delivery.shutdown-timeout=2s")
                .run(context -> {
                    CloudEventTargets targets = context.getBean(CloudEventTargets.class);
                    closed.set(targets);
                    assertThat(targets.dispatcher()).isNotNull();
                    // 2 threads and 7 places: the ninth waiting send is rejected
                    java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
                    Runnable block = () -> {
                        try {
                            release.await();
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                    };
                    for (int i = 0; i < 9; i++) {
                        targets.dispatcher().submit(block);
                    }
                    assertThatThrownBy(() -> targets.dispatcher().submit(block))
                            .isInstanceOf(java.util.concurrent.RejectedExecutionException.class);
                    release.countDown();
                });
        // the context is closed: the sender threads no longer accept events
        assertThatThrownBy(() -> closed.get().dispatcher().submit(() -> {}))
                .isInstanceOf(java.util.concurrent.RejectedExecutionException.class);
        runner.withPropertyValues(
                        PREFIX + "targets.crm.url=https://crm.example.com/events", PREFIX + "delivery.threads=0")
                .run(context -> assertThat(context).hasFailed().getFailure().hasStackTraceContaining("threads"));
    }

    /** Stands for the engine: depends on the plugin only, and still commits jobs while the context shuts down. */
    static final class EngineStandIn implements org.springframework.beans.factory.DisposableBean {
        static final AtomicReference<Boolean> ACCEPTED_DURING_SHUTDOWN = new AtomicReference<>();
        private final CloudEventsConnectorPlugin plugin;

        EngineStandIn(CloudEventsConnectorPlugin plugin) {
            this.plugin = plugin;
        }

        @Override
        public void destroy() {
            try {
                plugin.getTargets().dispatcher().submit(() -> {});
                ACCEPTED_DURING_SHUTDOWN.set(true);
            } catch (java.util.concurrent.RejectedExecutionException e) {
                ACCEPTED_DURING_SHUTDOWN.set(false);
            }
        }
    }

    @Test
    void theTargetsBeanDoesNotCloseTheSenderBeforeTheEngineStoppedCommitting() {
        EngineStandIn.ACCEPTED_DURING_SHUTDOWN.set(null);
        runner.withPropertyValues(PREFIX + "targets.crm.url=https://crm.example.com/events")
                .withBean(EngineStandIn.class)
                .run(context -> {
                    assertThat(context.getBeanFactory()
                                    .getBeanDefinition("cloudEventTargets")
                                    .getDestroyMethodName())
                            .isEmpty();
                });
        // after the context closed, the stand-in saw the sender still open during its own destruction
        assertThat(EngineStandIn.ACCEPTED_DURING_SHUTDOWN.get()).isTrue();
    }

    @Test
    void anInvalidTargetPreventsStartup() {
        runner.withPropertyValues(
                        PREFIX + "targets.crm.url=http://crm.example.com/events", PREFIX + "targets.crm.bearer-token=t")
                .run(context -> assertThat(context).hasFailed().getFailure().hasStackTraceContaining("clear text"));
        runner.withPropertyValues(PREFIX + "targets.crm.bearer-token=t")
                .run(context ->
                        assertThat(context).hasFailed().getFailure().hasStackTraceContaining("url is required"));
        runner.withPropertyValues(
                        PREFIX + "targets.a.url=http://localhost:9/a",
                        PREFIX + "targets.b.url=http://localhost:9/b",
                        PREFIX + "default-target=c")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("default CloudEvents target 'c' is not configured"));
    }

    @Test
    void stringVariableLimitDefaultsTo2000AndIsBound() {
        assertThat(new CloudEventsConnectorProperties().getStringVariableLimit())
                .isEqualTo(2000);
        inbound()
                .withPropertyValues(
                        PREFIX + "string-variable-limit=4000",
                        PREFIX + "targets.crm.url=https://crm.example.com/events")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(CloudEventsConnectorPlugin.class).getStringVariableLimit())
                            .isEqualTo(4000);
                });
        // the bound value reaches the plugin and the receiver: with a limit of 5 and an engine without Spin, a
        // mapped text of 6 characters is a deployment fault (500), one of 5 characters is stored
        inbound()
                .withPropertyValues(
                        PREFIX + "string-variable-limit=5", PREFIX + "targets.crm.url=https://crm.example.com/events")
                .run(context -> {
                    assertThat(context.getBean(CloudEventsConnectorPlugin.class).getStringVariableLimit())
                            .isEqualTo(5);
                    MockMvc mvc = mvc(context);
                    mvc.perform(post("/operaton-cloudevents")
                                    .contentType("application/cloudevents+json")
                                    .header("Authorization", "Bearer tok-secret-value")
                                    .content(EVENT.formatted("l-1", "o-l1").replace("Ada", "Ada12")))
                            .andExpect(status().isAccepted());
                    mvc.perform(post("/operaton-cloudevents")
                                    .contentType("application/cloudevents+json")
                                    .header("Authorization", "Bearer tok-secret-value")
                                    .content(EVENT.formatted("l-2", "o-l2").replace("Ada", "Ada123")))
                            .andExpect(status().is(500))
                            .andExpect(jsonPath("$.error").value("internal_error"));
                });
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 4001})
    void aStringVariableLimitOutsideOneTo4000PreventsStartup(int limit) {
        inbound()
                .withPropertyValues(PREFIX + "string-variable-limit=" + limit)
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("string-variable-limit must be between 1 and 4000, was " + limit));
    }

    @Test
    void theRetiredInboundMaxVariableLengthIsRefusedNotIgnored() {
        inbound()
                .withPropertyValues(PREFIX + "inbound.max-variable-length=4000")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("inbound.max-variable-length was replaced")
                        .hasStackTraceContaining("string-variable-limit"));
    }

    @Test
    void anEventStartsAProcessAndADuplicateIsAnswered(CapturedOutput output) {
        inbound().run(context -> {
            MockMvc mvc = mvc(context);
            mvc.perform(post("/operaton-cloudevents")
                            .contentType("application/cloudevents+json")
                            .header("Authorization", "Bearer tok-secret-value")
                            .content(EVENT.formatted("e-1", "o-1")))
                    .andExpect(status().isAccepted())
                    .andExpect(jsonPath("$.status").value("accepted"))
                    .andExpect(jsonPath("$.eventId").value("e-1"))
                    .andExpect(jsonPath("$.route").value("placed"));
            ProcessEngine engine = context.getBean(ProcessEngine.class);
            var instance = engine.getRuntimeService()
                    .createProcessInstanceQuery()
                    .processInstanceBusinessKey("o-1")
                    .singleResult();
            assertThat(engine.getRuntimeService().getVariable(instance.getId(), "customer"))
                    .isEqualTo("Ada");

            mvc.perform(post("/operaton-cloudevents")
                            .contentType("application/cloudevents+json")
                            .header("Authorization", "Bearer tok-secret-value")
                            .content(EVENT.formatted("e-1", "o-1")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("duplicate"));
            assertThat(engine.getRuntimeService().createProcessInstanceQuery().count())
                    .isEqualTo(1);

            mvc.perform(post("/operaton-cloudevents")
                            .contentType("application/cloudevents+json")
                            .header("Authorization", "Bearer wrong")
                            .content(EVENT.formatted("e-2", "o-2")))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error").value("invalid_token"));
            assertThat(output.getAll()).contains("invalid_token").doesNotContain("tok-secret-value");
        });
    }

    @Test
    void binaryEventsHandshakeAndProtocolErrors() {
        inbound().run(context -> {
            MockMvc mvc = mvc(context);
            mvc.perform(post("/operaton-cloudevents")
                            .header("Authorization", "Bearer tok-secret-value")
                            .header("ce-specversion", "1.0")
                            .header("ce-id", "b-1")
                            .header("ce-source", "/orders-service")
                            .header("ce-type", "com.acme.order.placed")
                            .header("ce-subject", "order/2")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"orderId\":\"o-b\",\"customer\":{\"name\":\"Bo\"}}"))
                    .andExpect(status().isAccepted());
            mvc.perform(post("/operaton-cloudevents").content("x"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(header().string("WWW-Authenticate", "Bearer"));
            mvc.perform(post("/operaton-cloudevents")
                            .header("Authorization", "Bearer tok-secret-value")
                            .contentType(MediaType.TEXT_PLAIN)
                            .content("x".repeat(513)))
                    .andExpect(status().is(413));
            mvc.perform(get("/operaton-cloudevents")).andExpect(status().isMethodNotAllowed());
            mvc.perform(options("/operaton-cloudevents").header("WebHook-Request-Origin", "emitter.example.com"))
                    .andExpect(status().isOk())
                    .andExpect(header().string("WebHook-Allowed-Origin", "emitter.example.com"))
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON));
            mvc.perform(post("/operaton-cloudevents")
                            .header("Authorization", "Bearer tok-secret-value")
                            .header("ce-specversion", "1.0")
                            .header("ce-id", "b-2")
                            .header("ce-source", "/s")
                            .header("ce-type", "com.acme.unrouted"))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error").value("no_route"));
        });
    }

    @Test
    void customPathAndJdbcStore() {
        inbound()
                .withPropertyValues(
                        PREFIX + "inbound.path=/in/events",
                        PREFIX + "inbound.idempotency.store=jdbc",
                        PREFIX + "inbound.idempotency.initialize-schema=true",
                        PREFIX + "inbound.on-duplicate=conflict")
                .run(context -> {
                    for (int i = 0; i < 2; i++) {
                        mvc(context)
                                .perform(post("/in/events")
                                        .contentType("application/cloudevents+json")
                                        .header("Authorization", "Bearer tok-secret-value")
                                        .content(EVENT.formatted("j-1", "o-j")))
                                .andExpect(status().is(i == 0 ? 202 : 409));
                    }
                });
        inbound()
                .withPropertyValues(PREFIX + "inbound.idempotency.store=jdbc")
                .run(context -> assertThat(context.getStartupFailure())
                        .rootCause()
                        .hasMessageContaining("cloudevents-idempotency.sql"));
    }

    @Test
    void invalidInboundConfigurationStopsTheStartup() {
        runner.withPropertyValues(PREFIX + "inbound.enabled=true")
                .run(
                        context -> assertThat(context.getStartupFailure())
                                .hasRootCauseMessage(
                                        "operaton.extensions.connector.cloudevents.inbound.enabled is true, but no route is configured under operaton.extensions.connector.cloudevents.inbound.routes"));
        runner.withPropertyValues(
                        PREFIX + "inbound.enabled=true",
                        PREFIX + "inbound.routes.x.type=t",
                        PREFIX + "inbound.routes.x.process-definition-key=starter")
                .run(context ->
                        assertThat(context.getStartupFailure()).rootCause().hasMessageContaining("no authentication"));
        runner.withPropertyValues(
                        PREFIX + "inbound.enabled=true",
                        PREFIX + "inbound.allow-unauthenticated=true",
                        PREFIX + "inbound.path=events/",
                        PREFIX + "inbound.routes.x.type=t",
                        PREFIX + "inbound.routes.x.process-definition-key=starter")
                .run(context ->
                        assertThat(context.getStartupFailure()).rootCause().hasMessageContaining("inbound.path"));
        runner.withPropertyValues(
                        PREFIX + "inbound.enabled=true",
                        PREFIX + "inbound.allow-unauthenticated=true",
                        PREFIX + "inbound.routes.x.type=t",
                        PREFIX + "inbound.routes.x.process-definition-key=starter",
                        PREFIX + "inbound.routes.x.variables.v=bogus")
                .run(context ->
                        assertThat(context.getStartupFailure()).rootCause().hasMessageContaining("variable 'v'"));
        runner.withPropertyValues(
                        PREFIX + "inbound.enabled=true",
                        PREFIX + "inbound.allow-unauthenticated=true",
                        PREFIX + "inbound.routes.x.process-definition-key=starter")
                .run(context ->
                        assertThat(context.getStartupFailure()).rootCause().hasMessageContaining("type is required"));
    }
}
