/*
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 * Ported from https://github.com/camunda-community-hub/camunda-platform-7-camel (Apache-2.0)
 * and adapted to Operaton and Camel 4 by the Operaton Extensions contributors.
 */
package io.github.kthoms.operaton.connector.camel;

import static io.github.kthoms.operaton.connector.camel.OperatonBpmConstants.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import org.apache.camel.CamelContext;
import org.apache.camel.Exchange;
import org.apache.camel.ExchangePattern;
import org.apache.camel.ProducerTemplate;
import org.apache.camel.support.DefaultExchange;
import org.operaton.bpm.engine.delegate.BpmnError;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Sends the variables of a process execution to a Camel endpoint and returns the reply. Shared by
 * {@link CamelSendDelegate} and {@link CamelServiceImpl}; thread-safe. Derived from {@code CamelServiceCommonImpl}
 * of camunda-bpm-camel.
 *
 * <p>Failures: an exception of the route that is (or is caused by) a {@link BpmnError}, or a reply header
 * {@code CamelOperatonBpmErrorCode}, raises that BPMN error in the process (a boundary error event can handle it, an
 * unhandled one ends the process instance). Any other exception is rethrown unchanged: the service task fails, the
 * transaction rolls back and, for an asynchronous continuation, the job retries and finally becomes an incident.
 *
 * <p>Which endpoints can be called: the endpoint URI may come from a process variable, so only endpoints whose
 * scheme is on the allowlist are sent to (default {@link #DEFAULT_ALLOWED_SCHEMES}: in-JVM routes); any other scheme
 * ({@code http}, {@code file}, {@code exec}, {@code bean}, ...) is refused with an {@link IllegalArgumentException}
 * before an endpoint is created. Routes that reach external systems are reached through a {@code direct:} route.
 */
public final class CamelSender implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(CamelSender.class);

    /** The schemes a process may send to unless configured otherwise: routes inside the JVM. */
    public static final Set<String> DEFAULT_ALLOWED_SCHEMES = Set.of("direct", "direct-vm", "seda");

    private static final Pattern SCHEME = Pattern.compile("^([A-Za-z][A-Za-z0-9+.-]*):.*", Pattern.DOTALL);

    /** What to send. */
    public record Request(
            String endpoint,
            /** {@code null}: all variables; otherwise names, a trailing {@code ?} allows a missing or null variable */
            List<String> variables,
            /** when set, only the value of this variable is sent, as the body */
            String bodyVariable,
            String correlationKey,
            boolean inOut) {

        public Request {
            if (endpoint == null || endpoint.isBlank()) {
                throw new IllegalArgumentException("The Camel endpoint URI is required");
            }
        }
    }

    private final CamelContext camelContext;
    private final Set<String> allowedSchemes;
    private volatile ProducerTemplate template;

    /** A sender that sends to the {@link #DEFAULT_ALLOWED_SCHEMES}. */
    public CamelSender(CamelContext camelContext) {
        this(camelContext, DEFAULT_ALLOWED_SCHEMES);
    }

    /**
     * @param allowedSchemes the endpoint URI schemes a process may send to (case-insensitive); not empty
     */
    public CamelSender(CamelContext camelContext, Collection<String> allowedSchemes) {
        this.camelContext = Objects.requireNonNull(camelContext, "camelContext");
        Objects.requireNonNull(allowedSchemes, "allowedSchemes");
        Set<String> schemes = new java.util.LinkedHashSet<>();
        for (String scheme : allowedSchemes) {
            if (scheme == null || scheme.isBlank()) {
                throw new IllegalArgumentException("An allowed endpoint scheme must not be blank: " + allowedSchemes);
            }
            schemes.add(scheme.trim().toLowerCase(Locale.ROOT));
        }
        if (schemes.isEmpty()) {
            throw new IllegalArgumentException("At least one endpoint scheme must be allowed");
        }
        this.allowedSchemes = Set.copyOf(schemes);
    }

    /** @return the endpoint URI schemes this sender sends to, in lower case */
    public Set<String> allowedSchemes() {
        return allowedSchemes;
    }

    /** @throws IllegalArgumentException when the scheme of the endpoint URI is not allowed */
    private void checkAllowed(String endpoint) {
        java.util.regex.Matcher matcher = SCHEME.matcher(endpoint);
        String scheme = matcher.matches() ? matcher.group(1).toLowerCase(Locale.ROOT) : null;
        if (scheme == null || !allowedSchemes.contains(scheme)) {
            // only the scheme is quoted: the rest of the URI may hold credentials
            throw new IllegalArgumentException("Camel endpoint scheme '" + (scheme == null ? "(none)" : scheme)
                    + "' is not allowed; allowed schemes: " + new java.util.TreeSet<>(allowedSchemes)
                    + " (configure operaton.extensions.connector.camel.allowed-schemes)");
        }
    }

    /** @return the body of the reply; {@code null} when the pattern is in-only or the route left no body */
    public Object send(DelegateExecution execution, Request request) throws Exception {
        checkAllowed(request.endpoint());
        Object body = body(execution, request);
        // the payload is never logged: it holds business data
        LOG.debug(
                "Sending {} variable(s) of process instance {} to Camel endpoint '{}'",
                body instanceof Map<?, ?> map ? map.size() : 1,
                execution.getProcessInstanceId(),
                request.endpoint());

        Exchange exchange = new DefaultExchange(camelContext);
        exchange.setProperty(EXCHANGE_HEADER_PROCESS_INSTANCE_ID, execution.getProcessInstanceId());
        if (execution.getBusinessKey() != null) {
            exchange.setProperty(EXCHANGE_HEADER_BUSINESS_KEY, execution.getBusinessKey());
        }
        if (request.correlationKey() != null) {
            exchange.setProperty(EXCHANGE_HEADER_CORRELATION_KEY, request.correlationKey());
        }
        exchange.getIn().setBody(body);
        exchange.setPattern(request.inOut() ? ExchangePattern.InOut : ExchangePattern.InOnly);

        Exchange result = template().send(request.endpoint(), exchange);

        Exception failure = result.getException();
        if (failure != null) {
            BpmnError bpmnError = findBpmnError(failure);
            throw bpmnError != null ? bpmnError : failure;
        }
        String errorCode = result.getMessage().getHeader(EXCHANGE_HEADER_ERROR_CODE, String.class);
        if (errorCode != null) {
            throw new BpmnError(errorCode, result.getMessage().getHeader(EXCHANGE_HEADER_ERROR_MESSAGE, String.class));
        }
        return request.inOut() ? result.getMessage().getBody() : null;
    }

    private Object body(DelegateExecution execution, Request request) {
        if (request.bodyVariable() != null) {
            Object value = execution.getVariable(request.bodyVariable());
            if (value == null) {
                throw new IllegalArgumentException(
                        "Process variable '" + request.bodyVariable() + "' (the body to send) is missing or null");
            }
            return value;
        }
        Map<String, Object> variables = new LinkedHashMap<>();
        if (request.variables() == null) {
            // all, including variables that are set to null
            variables.putAll(execution.getVariables());
            return variables;
        }
        for (String spec : request.variables()) {
            boolean optional = spec.endsWith("?");
            String name = optional ? spec.substring(0, spec.length() - 1) : spec;
            Object value = execution.getVariable(name);
            if (value == null && !optional) {
                throw new IllegalArgumentException("Process variable '" + name + "' is missing or null;"
                        + " append a question mark to the name ('" + name + "?') when that is allowed");
            }
            variables.put(name, value);
        }
        return variables;
    }

    private static BpmnError findBpmnError(Throwable failure) {
        for (Throwable t = failure; t != null; t = t.getCause()) {
            if (t instanceof BpmnError bpmnError) {
                return bpmnError;
            }
            if (t.getCause() == t) {
                break;
            }
        }
        return null;
    }

    private ProducerTemplate template() {
        ProducerTemplate current = template;
        if (current == null) {
            synchronized (this) {
                current = template;
                if (current == null) {
                    current = camelContext.createProducerTemplate();
                    template = current;
                }
            }
        }
        return current;
    }

    /** Parses {@code "a, b?"} into names; the empty string is no variable. */
    static List<String> parseVariableNames(String names) {
        if (names.isBlank()) {
            return List.of();
        }
        return Arrays.stream(names.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
    }

    /** The variable names of the delegate parameter {@code variables}: {@code null} or {@code *} all, text or collection. */
    static List<String> parseVariables(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof String text) {
            return text.trim().equals("*") ? null : parseVariableNames(text);
        }
        if (value instanceof Collection<?> collection) {
            List<String> names = new ArrayList<>();
            for (Object item : collection) {
                names.add(String.valueOf(item));
            }
            return names;
        }
        throw new IllegalArgumentException("The parameter 'variables' must be a comma separated text or a list of"
                + " names, not " + value.getClass().getName());
    }

    @Override
    public void close() throws Exception {
        ProducerTemplate current = template;
        if (current != null) {
            current.stop();
        }
    }
}
