/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.redis.connector;

import io.github.kthoms.operaton.connector.redis.connection.RedisConnections;
import io.github.kthoms.operaton.connector.redis.operation.RedisAction;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/**
 * Service task delegate that runs a Redis operation; the alternative to the {@code redis} connector with the same
 * parameters, given as <em>input parameters</em> of the service task (local variables of the activity), which keeps
 * the singleton delegate free of per-task state and thread-safe:
 *
 * <pre>{@code
 * <serviceTask id="cacheGet" operaton:delegateExpression="${redis}">
 *   <extensionElements><operaton:inputOutput>
 *     <operaton:inputParameter name="operation">GET</operaton:inputParameter>
 *     <operaton:inputParameter name="key">rates:${currency}</operaton:inputParameter>
 *     <operaton:outputParameter name="cachedRate">${redisValue}</operaton:outputParameter>
 *   </operaton:inputOutput></extensionElements>
 * </serviceTask>
 * }</pre>
 *
 * Every output of the operation becomes a local variable of the activity named {@code redis} plus the capitalized
 * output name: {@code redisValue}, {@code redisFound}, {@code redisToken}, ... Output parameters can map them out.
 * See {@link RedisAction} for the parameters. Thread-safe: immutable apart from the thread-safe connections.
 */
public class RedisDelegate implements JavaDelegate {

    private final RedisConnections connections;

    public RedisDelegate(RedisConnections connections) {
        this.connections = Objects.requireNonNull(connections, "connections");
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> parameters = new HashMap<>();
        for (String name : RedisAction.PARAMETERS) {
            if (execution.hasVariableLocal(name)) {
                parameters.put(name, execution.getVariableLocal(name));
            }
        }
        Map<String, Object> outputs = RedisAction.execute(connections, parameters, execution);
        outputs.forEach((name, value) ->
                execution.setVariableLocal("redis" + Character.toUpperCase(name.charAt(0)) + name.substring(1), value));
    }
}
