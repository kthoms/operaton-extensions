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
package io.github.kthoms.operaton.connector.camel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.apache.camel.Exchange;
import org.apache.camel.ProducerTemplate;
import org.apache.camel.builder.RouteBuilder;
import org.apache.camel.impl.DefaultCamelContext;
import org.apache.camel.support.SimpleRegistry;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.operaton.bpm.engine.ProcessEngine;
import org.operaton.bpm.engine.impl.cfg.ProcessEnginePlugin;
import org.operaton.bpm.engine.impl.cfg.StandaloneInMemProcessEngineConfiguration;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.operaton.bpm.engine.variable.value.StringValue;
import org.operaton.bpm.engine.variable.value.TypedValue;
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;

/**
 * The string-variable-limit inside a real engine (H2, Spin JSON) behind every site of the connector that hands text
 * to the engine: the {@code start}, {@code message} and {@code signal} producers, the {@code camelSend} delegate and
 * the answer of an external task. The default 2000 is the width of ACT_RU_VARIABLE.TEXT_ on Oracle, a raised 4000 the
 * width on the other databases. Text up to the limit is a string variable, one character more a JSON object value; a
 * limit outside 1 to 4000 is refused; an engine without a JSON serializer fails loudly (the exchange, the task) and
 * stores nothing.
 */
class StringVariableLimitEngineTest {

    /** An engine, a Camel context with the routes of the test, and the component with the limit under test. */
    static final class World implements AutoCloseable {
        final ProcessEngine engine;
        final DefaultCamelContext camel;
        final ProducerTemplate template;
        final CamelSender sender;

        World(String name, Integer limit, boolean spin) throws Exception {
            StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
            configuration.setProcessEngineName(name);
            configuration.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
            configuration.setDatabaseSchemaUpdate("true");
            configuration.setJobExecutorActivate(false);
            configuration.setHistory("full");
            if (spin) {
                configuration.setProcessEnginePlugins(List.<ProcessEnginePlugin>of(new SpinProcessEnginePlugin()));
            }
            SimpleRegistry registry = new SimpleRegistry();
            camel = new DefaultCamelContext(registry);
            sender = new CamelSender(camel);
            configuration.setBeans(new HashMap<>(Map.of(
                    "camelSend",
                    limit == null ? new CamelSendDelegate(sender) : new CamelSendDelegate(sender, limit))));
            engine = configuration.buildProcessEngine();
            engine.getRepositoryService()
                    .createDeployment()
                    .addClasspathResource("bpmn/camel-limit.bpmn")
                    .deploy();
            camel.addComponent(
                    "operaton-bpm",
                    limit == null ? new OperatonBpmComponent(engine) : new OperatonBpmComponent(engine, limit));
            camel.addRoutes(new RouteBuilder() {
                @Override
                public void configure() {
                    from("direct:start").to("operaton-bpm:start?processDefinitionKey=limit-start&copyHeaders=true");
                    from("direct:message").to("operaton-bpm:message?messageName=limit-message");
                    from("direct:signal").to("operaton-bpm:signal?signalName=limit-signal");
                    from("direct:big-reply")
                            .process(exchange -> exchange.getMessage()
                                    .setBody("r"
                                            .repeat(((Number) exchange.getMessage()
                                                            .getBody(Map.class)
                                                            .get("n"))
                                                    .intValue())));
                    from("direct:big-map-reply")
                            .process(exchange -> exchange.getMessage()
                                    .setBody(Map.of(
                                            "mapped",
                                            "m"
                                                    .repeat(((Number) exchange.getMessage()
                                                                    .getBody(Map.class)
                                                                    .get("n"))
                                                            .intValue()))));
                    from("operaton-bpm:poll-externalTasks?delay=30&initialDelay=0&topic=limit")
                            .process(exchange -> exchange.getMessage()
                                    .setBody(Map.of(
                                            "answer",
                                            "a"
                                                    .repeat(((Number) exchange.getMessage()
                                                                    .getBody(Map.class)
                                                                    .get("n"))
                                                            .intValue()))));
                }
            });
            camel.start();
            template = camel.createProducerTemplate();
        }

        TypedValue variable(ProcessInstance instance, String name) {
            return engine.getRuntimeService().getVariableTyped(instance.getId(), name);
        }

        ProcessInstance instance(String key) {
            return engine.getRuntimeService()
                    .createProcessInstanceQuery()
                    .processDefinitionKey(key)
                    .singleResult();
        }

        void clear() {
            engine.getRuntimeService()
                    .createProcessInstanceQuery()
                    .list()
                    .forEach(instance -> engine.getRuntimeService().deleteProcessInstance(instance.getId(), "done"));
        }

        @Override
        public void close() throws Exception {
            camel.stop();
            sender.close();
            engine.close();
        }
    }

    static World defaultLimit;
    static World raisedLimit;
    static World noSpin;

    @BeforeAll
    static void worlds() throws Exception {
        defaultLimit = new World("camel-limit-default", null, true);
        raisedLimit = new World("camel-limit-raised", 4000, true);
        noSpin = new World("camel-limit-nospin", null, false);
    }

    @AfterAll
    static void stop() throws Exception {
        defaultLimit.close();
        raisedLimit.close();
        noSpin.close();
    }

    private static void assertStored(TypedValue stored, String expected, boolean string) {
        if (string) {
            assertThat(stored).isInstanceOf(StringValue.class);
        } else {
            assertThat(stored).isInstanceOf(ObjectValue.class);
            assertThat(((ObjectValue) stored).getSerializationDataFormat()).isEqualTo("application/json");
        }
        assertThat(stored.getValue()).isEqualTo(expected);
    }

    @ParameterizedTest(name = "{0} limit: {1} characters stored as a string: {2}")
    @CsvSource({
        "default, 1, true",
        "default, 2000, true",
        "default, 2001, false",
        "raised, 4000, true",
        "raised, 4001, false"
    })
    void startStoresTheBodyAndHeadersAsStringsUpToTheLimit(String which, int length, boolean string) {
        World world = "default".equals(which) ? defaultLimit : raisedLimit;
        String text = "b".repeat(length);

        world.template.sendBodyAndHeader("direct:start", text, "bigHeader", "h".repeat(length));

        ProcessInstance instance = world.instance("limit-start");
        assertStored(world.variable(instance, "camelBody"), text, string);
        assertStored(world.variable(instance, "bigHeader"), "h".repeat(length), string);
        world.clear();
    }

    @ParameterizedTest(name = "{0} limit: {1} characters stored as a string: {2}")
    @CsvSource({"default, 2000, true", "default, 2001, false", "raised, 4000, true", "raised, 4001, false"})
    void messageAndSignalStoreMapEntriesAsStringsUpToTheLimit(String which, int length, boolean string) {
        World world = "default".equals(which) ? defaultLimit : raisedLimit;
        String text = "m".repeat(length);

        world.template.sendBody("direct:message", Map.of("big", text));
        assertStored(world.variable(world.instance("limit-message"), "big"), text, string);
        world.clear();

        world.template.sendBody("direct:signal", Map.of("big", text));
        assertStored(world.variable(world.instance("limit-signal"), "big"), text, string);
        world.clear();
    }

    @ParameterizedTest(name = "{0} limit: {1} characters stored as a string: {2}")
    @CsvSource({"default, 2000, true", "default, 2001, false", "raised, 4000, true", "raised, 4001, false"})
    void theDelegateStoresTheReplyAsAStringUpToTheLimit(String which, int length, boolean string) {
        World world = "default".equals(which) ? defaultLimit : raisedLimit;

        ProcessInstance instance =
                world.engine.getRuntimeService().startProcessInstanceByKey("limit-delegate", Map.of("n", length));

        assertStored(world.variable(instance, "reply"), "r".repeat(length), string);
        assertStored(world.variable(instance, "mapped"), "m".repeat(length), string);
        world.clear();
    }

    @ParameterizedTest(name = "{0} limit: {1} characters stored as a string: {2}")
    @CsvSource({"default, 2000, true", "default, 2001, false", "raised, 4000, true", "raised, 4001, false"})
    void anExternalTaskIsCompletedWithTheTextAsAStringUpToTheLimit(String which, int length, boolean string) {
        World world = "default".equals(which) ? defaultLimit : raisedLimit;

        ProcessInstance instance =
                world.engine.getRuntimeService().startProcessInstanceByKey("limit-external", Map.of("n", length));

        await().atMost(Duration.ofSeconds(20))
                .untilAsserted(() -> assertThat(world.engine
                                .getTaskService()
                                .createTaskQuery()
                                .processInstanceId(instance.getId())
                                .count())
                        .isEqualTo(1));
        assertStored(world.variable(instance, "answer"), "a".repeat(length), string);
        world.clear();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 4001})
    void aLimitOutsideOneTo4000IsRefused(int limit) {
        assertThatThrownBy(() -> new OperatonBpmComponent(defaultLimit.engine, limit))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("string-variable-limit must be between 1 and 4000, was " + limit)
                .hasMessageContaining("2000 characters on Oracle");
        assertThatThrownBy(() -> new CamelSendDelegate(defaultLimit.sender, limit))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("string-variable-limit must be between 1 and 4000, was " + limit);
        assertThatThrownBy(() -> new OperatonBpmComponent().setStringVariableLimit(limit))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 4000})
    void theBoundsAreAccepted(int limit) {
        OperatonBpmComponent component = new OperatonBpmComponent(defaultLimit.engine, limit);

        assertThat(component.getStringVariableLimit()).isEqualTo(limit);
    }

    @Test
    void aLongBodyFailsTheExchangeLoudlyAndStartsNothingWhenTheEngineHasNoSerializer() {
        Exchange result = noSpin.template.send(
                "direct:start", exchange -> exchange.getMessage().setBody("b".repeat(2001)));

        assertThat(result.getException())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Cannot store a text of 2001 characters")
                .hasMessageContaining("operaton-spin-dataformat-json-jackson");
        assertThat(noSpin.engine
                        .getRuntimeService()
                        .createProcessInstanceQuery()
                        .count())
                .isZero();
    }

    @Test
    void aLongReplyFailsTheServiceTaskLoudlyWhenTheEngineHasNoSerializer() {
        assertThatThrownBy(() -> noSpin.engine
                        .getRuntimeService()
                        .startProcessInstanceByKey("limit-delegate", Map.of("n", 2001)))
                .hasStackTraceContaining("Cannot store a text of 2001 characters");
    }

    @Test
    void aLongExternalTaskAnswerFailsTheTaskWithTheReasonWhenTheEngineHasNoSerializer() {
        ProcessInstance instance =
                noSpin.engine.getRuntimeService().startProcessInstanceByKey("limit-external", Map.of("n", 2001));

        await().atMost(Duration.ofSeconds(20))
                .untilAsserted(() -> assertThat(noSpin.engine
                                .getExternalTaskService()
                                .createExternalTaskQuery()
                                .processInstanceId(instance.getId())
                                .singleResult()
                                .getErrorMessage())
                        .contains("Cannot store a text of 2001 characters"));
        assertThat(noSpin.engine
                        .getTaskService()
                        .createTaskQuery()
                        .processInstanceId(instance.getId())
                        .count())
                .as("the task was not completed without the value")
                .isZero();
        noSpin.clear();
    }

    @Test
    void aShortBodyRunsWithoutSpin() {
        noSpin.template.sendBody("direct:start", "b".repeat(2000));

        ProcessInstance instance = noSpin.instance("limit-start");
        assertThat(noSpin.variable(instance, "camelBody")).isInstanceOf(StringValue.class);
        noSpin.clear();
    }
}
