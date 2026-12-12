/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.redis.connector;

import io.github.kthoms.operaton.connector.redis.connection.RedisConnections;
import io.github.kthoms.operaton.connector.redis.internal.LongText;
import io.github.kthoms.operaton.connector.redis.operation.RedisAction;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;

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
 * A text longer than the {@code string-variable-limit} of the connections (default 2000: a string variable is stored in
 * at most 2000 characters on Oracle and 4000 on the other databases) is stored as an object value in the JSON data
 * format, which reads back as the same {@code String}; that needs Spin JSON in the engine. An operation that changes
 * Redis is refused before the call when its result might exceed the limit and the engine has no JSON serializer,
 * because a failure to store the result after Redis applied the change would make every job retry repeat it; reads
 * are never refused. See {@link RedisAction} for the parameters. Thread-safe: immutable apart from the thread-safe connections.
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
        int limit = connections.stringVariableLimit();
        ProcessEngineConfigurationImpl configuration = Context.getProcessEngineConfiguration();
        int longest = RedisAction.longestChangeResult(connections, parameters, execution);
        if (longest > limit) {
            LongText.requireStorable(
                    configuration,
                    String.valueOf(parameters.get(RedisAction.OPERATION)).trim().toUpperCase(java.util.Locale.ROOT),
                    longest == Integer.MAX_VALUE
                            ? "the result is the element that Redis removes from the list, an element of any length:"
                                    + " one longer than the string-variable-limit (" + limit
                                    + ") could not be stored after it was popped, and a failed job would lose it"
                            : "the result holds a text of up to " + longest
                                    + " characters and the string-variable-limit is only " + limit,
                    // an unbounded element: a limit of 4000 (the widest column) covers the elements up to 4000
                    // characters
                    longest == Integer.MAX_VALUE && limit < LongText.MAX_STRING_VARIABLE_LIMIT
                            ? LongText.MAX_STRING_VARIABLE_LIMIT
                            : longest);
        }
        Map<String, Object> outputs = RedisAction.execute(connections, parameters, execution);
        outputs.forEach((name, value) -> execution.setVariableLocal(
                "redis" + Character.toUpperCase(name.charAt(0)) + name.substring(1),
                LongText.value(value, limit, configuration)));
    }
}
