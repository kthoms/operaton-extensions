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

import io.github.kthoms.operaton.connector.camel.internal.LongText;
import java.util.Map;
import java.util.Objects;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * Service task delegate that sends process variables to a Camel endpoint. The parameters are <em>input
 * parameters</em> of the service task (local variables of the activity), which keeps the singleton delegate free of
 * per-task state:
 *
 * <pre>{@code
 * <serviceTask id="enrich" operaton:delegateExpression="${camelSend}">
 *   <extensionElements><operaton:inputOutput>
 *     <operaton:inputParameter name="endpoint">direct:enrich-invoice</operaton:inputParameter>
 *     <operaton:inputParameter name="variables">invoiceId,amount</operaton:inputParameter>
 *     <operaton:inputParameter name="replyAsVariables">true</operaton:inputParameter>
 *   </operaton:inputOutput></extensionElements>
 * </serviceTask>
 * }</pre>
 *
 * <table>
 * <caption>Parameters</caption>
 * <tr><td>{@code endpoint}</td><td>required: the Camel endpoint URI</td></tr>
 * <tr><td>{@code variables}</td><td>{@code *} or absent: all process variables; otherwise a comma separated list or a
 * collection of names, a trailing {@code ?} allows a missing variable; sent as a map body</td></tr>
 * <tr><td>{@code bodyVariable}</td><td>send only the value of this variable as the body (instead of a map)</td></tr>
 * <tr><td>{@code inOut}</td><td>default {@code true}: wait for the reply; {@code false}: in-only, no reply</td></tr>
 * <tr><td>{@code resultVariable}</td><td>store the reply body in this variable (a text longer than the
 * string-variable-limit, default 2000, becomes a JSON object value)</td></tr>
 * <tr><td>{@code replyAsVariables}</td><td>default {@code false}: when the reply body is a map, set its entries as
 * process variables</td></tr>
 * <tr><td>{@code correlationKey}</td><td>exchange property {@code CamelOperatonBpmCorrelationKey} for a later reply</td></tr>
 * </table>
 *
 * Failures are described at {@link CamelSender}. Thread-safe: stateless apart from the thread-safe
 * {@link CamelSender}.
 */
public class CamelSendDelegate implements JavaDelegate {

    /** The names of the parameters. */
    public static final java.util.List<String> PARAMETERS = java.util.List.of(
            "endpoint", "variables", "bodyVariable", "inOut", "resultVariable", "replyAsVariables", "correlationKey");

    private final CamelSender sender;
    private final int stringVariableLimit;

    /** A delegate with the default string-variable-limit of 2000 characters. */
    public CamelSendDelegate(CamelSender sender) {
        this(sender, LongText.DEFAULT_STRING_VARIABLE_LIMIT);
    }

    /**
     * @param stringVariableLimit the longest text stored as a string variable, 1 to 4000: 2000 is the width of the
     *     engine's text column on Oracle, 4000 on the other databases; a longer reply is stored as a JSON object value
     *     (needs Spin JSON in the engine)
     * @throws IllegalArgumentException for a limit outside 1 to 4000
     */
    public CamelSendDelegate(CamelSender sender, int stringVariableLimit) {
        this.sender = Objects.requireNonNull(sender, "sender");
        this.stringVariableLimit = LongText.checkLimit(stringVariableLimit);
    }

    @Override
    public void execute(DelegateExecution execution) throws Exception {
        String endpoint = text(execution, "endpoint");
        boolean inOut = flag(execution, "inOut", true);
        CamelSender.Request request = new CamelSender.Request(
                endpoint,
                CamelSender.parseVariables(local(execution, "variables")),
                text(execution, "bodyVariable"),
                text(execution, "correlationKey"),
                inOut);
        Object reply = sender.send(execution, request);

        String resultVariable = text(execution, "resultVariable");
        if (resultVariable != null) {
            execution.setVariable(resultVariable, storable(reply));
        }
        if (flag(execution, "replyAsVariables", false)) {
            if (!(reply instanceof Map<?, ?> map)) {
                throw new IllegalStateException("replyAsVariables needs a map as the reply of '" + endpoint + "', got "
                        + (reply == null ? "null" : reply.getClass().getName()));
            }
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!(entry.getKey() instanceof String name)) {
                    throw new IllegalStateException(
                            "The reply map of '" + endpoint + "' has a key that is not a string ("
                                    + (entry.getKey() == null
                                            ? "null"
                                            : entry.getKey().getClass().getName()) + ")");
                }
                execution.setVariable(name, storable(entry.getValue()));
            }
        }
    }

    /** A text longer than the string-variable-limit as a JSON object value; the delegate runs inside an engine command. */
    private Object storable(Object value) {
        return LongText.value(value, stringVariableLimit, Context.getProcessEngineConfiguration());
    }

    private static Object local(DelegateExecution execution, String name) {
        return execution.hasVariableLocal(name) ? execution.getVariableLocal(name) : null;
    }

    private static String text(DelegateExecution execution, String name) {
        Object value = local(execution, name);
        return value == null ? null : value.toString();
    }

    private static boolean flag(DelegateExecution execution, String name, boolean defaultValue) {
        Object value = local(execution, name);
        if (value == null) {
            return defaultValue;
        }
        if (value instanceof Boolean bool) {
            return bool;
        }
        String text = value.toString().trim();
        if (text.equalsIgnoreCase("true") || text.equalsIgnoreCase("false")) {
            return Boolean.parseBoolean(text);
        }
        throw new IllegalArgumentException("The parameter '" + name + "' must be true or false, not '" + text + "'");
    }
}
