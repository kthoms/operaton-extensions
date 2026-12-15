/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
import org.operaton.connect.plugin.impl.ConnectProcessEnginePlugin;
import org.operaton.spin.plugin.impl.SpinProcessEnginePlugin;

/**
 * The string-variable-limit of the {@code redis} delegate inside a real engine (H2, Spin JSON) against a real Redis:
 * the default 2000 (the width of ACT_RU_VARIABLE.TEXT_ on Oracle) and a raised 4000 (the other databases). A result
 * text up to the limit is a string variable, one character more is a JSON object value that reads back as the same
 * text (the user task makes the engine flush, and the variable is read from the database); a limit outside 1 to 4000
 * is refused; an operation that changes Redis is refused before the call when its result might not fit and the engine
 * cannot store a JSON object value, a read never is.
 */
class StringVariableLimitDelegateTest {

    private static ProcessEngine build(String name, RedisConnectorPlugin plugin, boolean spin) {
        StandaloneInMemProcessEngineConfiguration configuration = new StandaloneInMemProcessEngineConfiguration();
        configuration.setProcessEngineName(name);
        configuration.setJdbcUrl("jdbc:h2:mem:" + name + ";DB_CLOSE_DELAY=1000");
        configuration.setDatabaseSchemaUpdate("true");
        configuration.setJobExecutorActivate(false);
        configuration.setHistory("full");
        List<ProcessEnginePlugin> plugins = new ArrayList<>();
        plugins.add(new ConnectProcessEnginePlugin());
        if (spin) {
            plugins.add(new SpinProcessEnginePlugin());
        }
        plugins.add(plugin);
        configuration.setProcessEnginePlugins(plugins);
        configuration.setBeans(new HashMap<>());
        ProcessEngine engine = configuration.buildProcessEngine();
        engine.getRepositoryService()
                .createDeployment()
                .addClasspathResource("bpmn/redis-limit-op.bpmn")
                .deploy();
        return engine;
    }

    private static RedisConnectorPlugin plugin(Integer limit) {
        RedisConnectorPlugin plugin = EngineSupport.plugin();
        if (limit != null) {
            plugin.setStringVariableLimit(limit);
        }
        return plugin;
    }

    private static ProcessInstance run(ProcessEngine engine, Map<String, Object> variables) {
        return engine.getRuntimeService().startProcessInstanceByKey("redis-limit-op", variables);
    }

    @ParameterizedTest(name = "{0} limit: {1} characters stored as a string: {2}")
    @CsvSource({
        "default, 100, true",
        "default, 2000, true",
        "default, 2001, false",
        "raised, 4000, true",
        "raised, 4001, false"
    })
    void aReadTextUpToTheLimitIsAStringAndLongerTextAJsonObjectValue(String limit, int length, boolean string) {
        String key = RedisServer.key("limit-get");
        String value = "v".repeat(length);
        RedisServer.redis().set(key, value);
        RedisConnectorPlugin plugin = plugin("raised".equals(limit) ? 4000 : null);
        ProcessEngine engine = build("redis-limit-" + limit + "-" + length, plugin, true);
        try {
            ProcessInstance instance = run(engine, Map.of("operation", "GET", "key", key));

            TypedValue stored = engine.getRuntimeService().getVariableTyped(instance.getId(), "redisValue");
            if (string) {
                assertThat(stored).isInstanceOf(StringValue.class);
            } else {
                assertThat(stored).isInstanceOf(ObjectValue.class);
                assertThat(((ObjectValue) stored).getSerializationDataFormat()).isEqualTo("application/json");
            }
            assertThat(stored.getValue()).isEqualTo(value);
            assertThat(engine.getHistoryService()
                            .createHistoricVariableInstanceQuery()
                            .processInstanceId(instance.getId())
                            .variableName("redisValue")
                            .singleResult()
                            .getValue())
                    .isEqualTo(value);
        } finally {
            plugin.close();
            engine.close();
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 4001})
    void aLimitOutsideOneTo4000IsRefused(int limit) {
        RedisConnectorPlugin plugin = EngineSupport.plugin();
        try {
            assertThatThrownBy(() -> plugin.setStringVariableLimit(limit))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("string-variable-limit must be between 1 and 4000, was " + limit)
                    .hasMessageContaining("2000 characters on Oracle");
            assertThat(plugin.getStringVariableLimit()).isEqualTo(2000);
        } finally {
            plugin.close();
        }
    }

    @Test
    void theLimitCannotChangeOnceTheConnectionsExist() {
        RedisConnectorPlugin plugin = EngineSupport.plugin();
        try {
            plugin.getConnections();

            assertThatThrownBy(() -> plugin.setStringVariableLimit(3000))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("before the plugin creates its connections");
        } finally {
            plugin.close();
        }
    }

    @Test
    void aReadIsNeverRefusedAndWithoutASerializerOnlyStoringALongResultFails() {
        String key = RedisServer.key("limit-read-nospin");
        RedisServer.redis().set(key, "r".repeat(2001));
        RedisConnectorPlugin plugin = plugin(null);
        ProcessEngine engine = build("redis-limit-read-nospin", plugin, false);
        try {
            assertThatThrownBy(() -> run(engine, Map.of("operation", "GET", "key", key)))
                    .hasStackTraceContaining("Cannot store a text of 2001 characters")
                    .hasStackTraceContaining("operaton-spin-dataformat-json-jackson")
                    .satisfies(e -> assertThat(stackText(e)).doesNotContain("Refused the Redis operation"));
            assertThat(RedisServer.redis().get(key))
                    .as("a read changed nothing")
                    .hasSize(2001);

            RedisServer.redis().set(key, "s".repeat(2000));
            ProcessInstance instance = run(engine, Map.of("operation", "GET", "key", key));
            TypedValue stored = engine.getRuntimeService().getVariableTyped(instance.getId(), "redisValue");
            assertThat(stored).isInstanceOf(StringValue.class);
        } finally {
            plugin.close();
            engine.close();
        }
    }

    @Test
    void aPopIsRefusedBeforeTheCallWithoutASerializerBecauseTheElementWouldBeLost() {
        String key = RedisServer.key("limit-pop");
        RedisServer.redis().rpush(key, "first", "second");
        RedisConnectorPlugin plugin = plugin(null);
        ProcessEngine engine = build("redis-limit-pop-nospin", plugin, false);
        try {
            assertThatThrownBy(() -> run(engine, Map.of("operation", "LPOP", "key", key)))
                    .hasStackTraceContaining("Refused the Redis operation 'LPOP' before the call")
                    .hasStackTraceContaining("an element of any length")
                    .hasStackTraceContaining("a failed job would lose it")
                    .hasStackTraceContaining("raise the string-variable-limit to at least 4000 (at most 4000)")
                    .hasStackTraceContaining("operaton-spin-dataformat-json-jackson");
            assertThat(RedisServer.redis().lrange(key, 0, -1))
                    .as("nothing was popped")
                    .containsExactly("first", "second");
        } finally {
            plugin.close();
            engine.close();
        }
    }

    @Test
    void aPopAtTheLargestLimitOffersOnlyTheSerializerAsTheRemedy() {
        String key = RedisServer.key("limit-pop-4000");
        RedisServer.redis().rpush(key, "first");
        RedisConnectorPlugin plugin = plugin(4000);
        ProcessEngine engine = build("redis-limit-pop-4000", plugin, false);
        try {
            assertThatThrownBy(() -> run(engine, Map.of("operation", "RPOP", "key", key)))
                    .hasStackTraceContaining("Refused the Redis operation 'RPOP' before the call")
                    .satisfies(e -> assertThat(stackText(e)).doesNotContain("raise the string-variable-limit"))
                    .hasStackTraceContaining("operaton-spin-dataformat-json-jackson");
            assertThat(RedisServer.redis().lrange(key, 0, -1)).containsExactly("first");
        } finally {
            plugin.close();
            engine.close();
        }
    }

    @Test
    void anAfterCommitXaddReturnsNoIdSoItIsNotRefusedAndAnImmediateOneIs() {
        String stream = RedisServer.key("limit-xadd");
        // 12 characters hold the longest echoed name (the delivery mode AFTER_COMMIT) of a call without an id
        RedisConnectorPlugin plugin = plugin(12);
        ProcessEngine engine = build("redis-limit-xadd", plugin, false);
        try {
            run(engine, Map.of("operation", "XADD", "key", stream, "value", "v"));
            org.awaitility.Awaitility.await()
                    .atMost(java.time.Duration.ofSeconds(20))
                    .until(() -> RedisServer.redis().xlen(stream) == 1);

            assertThatThrownBy(() -> run(
                            engine,
                            Map.of("operation", "XADD", "key", stream, "value", "v", "deliveryMode", "IMMEDIATE")))
                    .hasStackTraceContaining("Refused the Redis operation 'XADD' before the call")
                    .hasStackTraceContaining("a text of up to 41 characters")
                    .hasStackTraceContaining("raise the string-variable-limit to at least 41 (at most 4000)");
            assertThat(RedisServer.redis().xlen(stream))
                    .as("the refused XADD wrote nothing")
                    .isEqualTo(1);
        } finally {
            plugin.close();
            engine.close();
        }
    }

    @Test
    void aPopStoresAnOverlongElementAsAJsonObjectValueWhenTheEngineCan() {
        String key = RedisServer.key("limit-pop-spin");
        String element = "e".repeat(2500);
        RedisServer.redis().rpush(key, element);
        RedisConnectorPlugin plugin = plugin(null);
        ProcessEngine engine = build("redis-limit-pop-spin", plugin, true);
        try {
            ProcessInstance instance = run(engine, Map.of("operation", "LPOP", "key", key));

            TypedValue stored = engine.getRuntimeService().getVariableTyped(instance.getId(), "redisValue");
            assertThat(stored).isInstanceOf(ObjectValue.class);
            assertThat(stored.getValue()).isEqualTo(element);
            assertThat(RedisServer.redis().llen(key))
                    .as("the element was popped once")
                    .isZero();
        } finally {
            plugin.close();
            engine.close();
        }
    }

    @Test
    void aChangeThatMightNotFitIsRefusedBeforeTheCallWhenTheEngineHasNoJsonSerializer() {
        String key = RedisServer.key("limit-incr");
        RedisConnectorPlugin plugin = plugin(1);
        ProcessEngine engine = build("redis-limit-incr-nospin", plugin, false);
        try {
            assertThatThrownBy(() -> run(engine, Map.of("operation", "INCREMENT", "key", key)))
                    .hasStackTraceContaining("Refused the Redis operation 'INCREMENT' before the call")
                    .hasStackTraceContaining("the string-variable-limit is only 1")
                    .hasStackTraceContaining("raise the string-variable-limit to at least 12 (at most 4000)");
            assertThat(RedisServer.redis().get(key))
                    .as("the counter was not touched")
                    .isNull();
        } finally {
            plugin.close();
            engine.close();
        }
    }

    @Test
    void aChangeRunsWhenTheEngineCanStoreAJsonObjectValue() {
        String key = RedisServer.key("limit-incr-spin");
        RedisConnectorPlugin plugin = plugin(1);
        ProcessEngine engine = build("redis-limit-incr-spin", plugin, true);
        try {
            ProcessInstance instance = run(engine, Map.of("operation", "INCREMENT", "key", key));

            TypedValue operation = engine.getRuntimeService().getVariableTyped(instance.getId(), "redisOperation");
            assertThat(operation).isInstanceOf(ObjectValue.class);
            assertThat(operation.getValue()).isEqualTo("INCREMENT");
            assertThat(engine.getRuntimeService().getVariable(instance.getId(), "redisValue"))
                    .isEqualTo(1L);
        } finally {
            plugin.close();
            engine.close();
        }
    }

    @Test
    void aChangeRunsWithoutASerializerAtTheDefaultLimitBecauseItsResultIsShort() {
        String key = RedisServer.key("limit-incr-default");
        RedisConnectorPlugin plugin = plugin(null);
        ProcessEngine engine = build("redis-limit-incr-default", plugin, false);
        try {
            ProcessInstance instance = run(engine, Map.of("operation", "INCREMENT", "key", key));

            assertThat(engine.getRuntimeService().getVariable(instance.getId(), "redisValue"))
                    .isEqualTo(1L);
        } finally {
            plugin.close();
            engine.close();
        }
    }

    @Test
    void aLockTokenLongerThanTheLimitIsRefusedBeforeTheCallWithoutASerializerAndStoredWithOne() {
        String lock = RedisServer.key("limit-lock");
        String token = "t".repeat(2001);
        Map<String, Object> parameters = Map.of("operation", "LOCK", "key", lock, "token", token, "leaseSeconds", 30);

        RedisConnectorPlugin withoutSpin = plugin(null);
        ProcessEngine plain = build("redis-limit-lock-nospin", withoutSpin, false);
        try {
            assertThatThrownBy(() -> run(plain, parameters))
                    .hasStackTraceContaining("Refused the Redis operation 'LOCK' before the call")
                    .hasStackTraceContaining("raise the string-variable-limit to at least 2001 (at most 4000)");
            assertThat(RedisServer.redis().get(lock))
                    .as("the lock was not taken")
                    .isNull();
        } finally {
            withoutSpin.close();
            plain.close();
        }

        RedisConnectorPlugin withSpin = plugin(null);
        ProcessEngine json = build("redis-limit-lock-spin", withSpin, true);
        try {
            ProcessInstance instance = run(json, parameters);

            TypedValue stored = json.getRuntimeService().getVariableTyped(instance.getId(), "redisToken");
            assertThat(stored).isInstanceOf(ObjectValue.class);
            assertThat(stored.getValue()).isEqualTo(token);
            assertThat(RedisServer.redis().get(lock)).isEqualTo(token);
        } finally {
            withSpin.close();
            json.close();
        }
    }

    private static String stackText(Throwable e) {
        java.io.StringWriter text = new java.io.StringWriter();
        e.printStackTrace(new java.io.PrintWriter(text));
        return text.toString();
    }
}
