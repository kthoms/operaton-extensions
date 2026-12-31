/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.rss.delegate;

import io.github.kthoms.operaton.connector.rss.RssConnectorException;
import io.github.kthoms.operaton.connector.rss.feed.FeedService;
import io.github.kthoms.operaton.connector.rss.internal.LongText;
import io.github.kthoms.operaton.connector.rss.internal.Values;
import io.github.kthoms.operaton.connector.rss.operation.RssAction;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.model.bpmn.instance.ExtensionElements;
import org.operaton.bpm.model.bpmn.instance.FlowElement;
import org.operaton.bpm.model.bpmn.instance.operaton.OperatonInputOutput;
import org.operaton.bpm.model.bpmn.instance.operaton.OperatonInputParameter;

/**
 * Service task delegate that reads a feed; the alternative to the {@code rss-fetch} connector with the same
 * parameters, given as <em>input parameters</em> of the service task (local variables of the activity), which keeps
 * the singleton delegate free of per-task state and thread-safe:
 *
 * <pre>{@code
 * <serviceTask id="readFeed" operaton:delegateExpression="${rss}">
 *   <extensionElements><operaton:inputOutput>
 *     <operaton:inputParameter name="url">https://www.example.com/news.xml</operaton:inputParameter>
 *     <operaton:inputParameter name="sinceId">${lastEntryId}</operaton:inputParameter>
 *     <operaton:outputParameter name="news">${rssEntries}</operaton:outputParameter>
 *     <operaton:outputParameter name="lastEntryId">${rssNextSinceId}</operaton:outputParameter>
 *   </operaton:inputOutput></extensionElements>
 * </serviceTask>
 * }</pre>
 *
 * Every output of the operation becomes a local variable of the activity named {@code rss} plus the capitalized
 * output name: {@code rssEntries}, {@code rssEntryCount}, {@code rssNotModified}, {@code rssHasMore},
 * {@code rssMarkerFound}, {@code rssNextSinceId}, {@code rssNextSinceDate}, {@code rssEtag}, {@code rssLastModified},
 * {@code rssFeedTitle}, {@code rssFeedLink}, {@code rssFeedType}. Output parameters map them out. A text longer than
 * the plugin's {@code stringVariableLimit} (default 2000) is stored as a JSON object value that reads back as the same
 * {@code String} (needs Spin JSON in the engine; without it the call fails with an explanation instead of a database
 * error at flush time).
 *
 * <p>Only the parameter names of {@link RssAction#PARAMETERS} are read, and, when the service task has an
 * {@code inputOutput} element, only the ones it declares as input parameters: every other local variable is ignored,
 * but a declared input that is no parameter (a typo such as {@code sinceID}) fails the task.
 * An input parameter named like a credential ({@code password}, {@code token}, {@code secret}, {@code apiKey},
 * {@code authorization}, {@code username}, compared case-insensitively) fails the task: the connector takes no
 * credentials, and a value of that kind must not end up in a feed request. A service task without an
 * {@code inputOutput} element reads the parameter-named local variables of its scope, and the credential-name check
 * then looks at all of them. Thread-safe: immutable apart from the thread-safe service.
 */
public class RssDelegate implements JavaDelegate {

    /** The prefix of the output variables. */
    public static final String OUTPUT_PREFIX = "rss";

    /** Names that look like credentials, lower case: never call input. */
    private static final Set<String> CREDENTIAL_NAMES = Set.of(
            "password",
            "passwd",
            "secret",
            "token",
            "accesstoken",
            "bearertoken",
            "apikey",
            "api_key",
            "authorization",
            "username",
            "credentials");

    private final FeedService service;

    /**
     * A delegate that uses the {@code stringVariableLimit} of the service's settings.
     *
     * @param service the configured service
     */
    public RssDelegate(FeedService service) {
        this.service = Objects.requireNonNull(service, "service");
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> locals = execution.getVariablesLocal();
        Set<String> declared = declaredInputs(execution);
        Set<String> passed = declared != null ? declared : locals.keySet();
        for (String name : passed) {
            if (CREDENTIAL_NAMES.contains(name.toLowerCase(Locale.ROOT))) {
                throw new RssConnectorException(
                        "Unknown parameter '%s' for the rss delegate: the connector takes no credentials, and such a value is never call input"
                                .formatted(name));
            }
        }
        if (declared != null) {
            Set<String> unknown = new java.util.TreeSet<>(declared);
            unknown.removeAll(RssAction.PARAMETERS);
            if (!unknown.isEmpty()) {
                throw new RssConnectorException("Unknown parameter(s) %s for the rss delegate; allowed: %s"
                        .formatted(
                                unknown.stream().map(Values::printable).toList(),
                                new java.util.TreeSet<>(RssAction.PARAMETERS)));
            }
        }
        Map<String, Object> parameters = new HashMap<>();
        for (String name : RssAction.PARAMETERS) {
            if (locals.containsKey(name) && (declared == null || declared.contains(name))) {
                parameters.put(name, locals.get(name));
            }
        }
        Map<String, Object> outputs = RssAction.execute(service, parameters);
        ProcessEngineConfigurationImpl configuration = Context.getProcessEngineConfiguration();
        int limit = service.settings().stringVariableLimit();
        // every value is converted before the first variable is set, so a text that cannot be stored fails the task
        // without a partial result
        Map<String, Object> values = new HashMap<>();
        outputs.forEach((name, value) -> values.put(name, LongText.value(value, limit, configuration)));
        values.forEach((name, value) -> execution.setVariableLocal(variableName(name), value));
    }

    /**
     * The name of the local variable of an output.
     *
     * @param output the output name, such as {@code entries}
     * @return the variable name, such as {@code rssEntries}
     */
    public static String variableName(String output) {
        return OUTPUT_PREFIX + Character.toUpperCase(output.charAt(0)) + output.substring(1);
    }

    /**
     * The names of the input parameters the activity declares, or {@code null} when the activity has no
     * {@code inputOutput} element or the execution is not at a BPMN element.
     */
    private static Set<String> declaredInputs(DelegateExecution execution) {
        FlowElement element = execution.getBpmnModelElementInstance();
        if (element == null) {
            return null;
        }
        ExtensionElements extensions = element.getExtensionElements();
        if (extensions == null) {
            return null;
        }
        OperatonInputOutput inputOutput = extensions
                .getElementsQuery()
                .filterByType(OperatonInputOutput.class)
                .singleResult();
        if (inputOutput == null) {
            return null;
        }
        Set<String> names = new HashSet<>();
        for (OperatonInputParameter parameter : inputOutput.getOperatonInputParameters()) {
            names.add(parameter.getOperatonName());
        }
        return names;
    }
}
