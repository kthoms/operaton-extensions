/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.confluence.delegate;

import io.github.kthoms.operaton.connector.confluence.ConfluenceInstanceRegistry;
import io.github.kthoms.operaton.connector.confluence.internal.ConfluenceAction;
import io.github.kthoms.operaton.connector.confluence.internal.LongText;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * Base of the Confluence delegates, the {@link JavaDelegate} alternative to the connectors. They take
 * the same parameters as the connector of the same name, read from the service task's <em>input
 * parameters</em> ({@code operaton:inputOutput}), and write the response parameters as process
 * variables named {@code <resultPrefix><Name>} (default prefix {@code confluence}, so {@code
 * confluencePageId}, {@code confluenceVersion}, ...). Only text, number and boolean results become variables;
 * lists are available as their {@code ...Json} text. A text longer than the registry's {@code
 * string-variable-limit} (default 2000: a string variable is stored in at most 2000 characters on Oracle
 * and 4000 on the other databases) is stored as a JSON object value that reads back as the same {@code
 * String}; that needs Spin JSON in the engine. An operation that changes Confluence is refused before the call
 * when its result might exceed the limit and the engine has no JSON serializer, because a failure to
 * store the result after Confluence applied the change would make every job retry repeat it.
 *
 * <p>Stateless and therefore safe as a singleton bean or when instantiated per class name. The
 * no-argument constructor finds the instances through the engine that runs the task. A failure
 * that {@code bpmnErrorOn} selects is thrown as a {@link org.operaton.bpm.engine.delegate.BpmnError}.
 */
public abstract class AbstractConfluenceDelegate implements JavaDelegate {

    /** The delegate-only parameter naming the prefix of the result variables. */
    public static final String RESULT_PREFIX = "resultPrefix";

    private final ConfluenceAction action;
    private final ConfluenceInstanceRegistry registry;

    protected AbstractConfluenceDelegate(ConfluenceAction action, ConfluenceInstanceRegistry registry) {
        this.action = action;
        this.registry = registry;
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> parameters = new HashMap<>(execution.getVariablesLocal());
        ConfluenceInstanceRegistry instances = registry != null ? registry : ConfluenceInstanceRegistry.current();
        int limit = instances.stringVariableLimit();
        ProcessEngineConfigurationImpl configuration = Context.getProcessEngineConfiguration();
        if (action.changesConfluence()) {
            int longest = longestWriteResult(instances, parameters);
            if (longest > limit) {
                LongText.requireStorable(
                        configuration,
                        action.id(),
                        "the result may hold a text of up to " + longest
                                + " characters and the string-variable-limit is only " + limit,
                        longest);
            }
        }
        Map<String, Object> result = action.execute(instances, parameters, false);

        Object configured = parameters.get(RESULT_PREFIX);
        String prefix = configured == null || configured.toString().isBlank()
                ? "confluence"
                : configured.toString().trim();
        for (Map.Entry<String, Object> entry : result.entrySet()) {
            Object value = entry.getValue();
            if (value == null || value instanceof CharSequence || value instanceof Number || value instanceof Boolean) {
                execution.setVariable(
                        prefix
                                + entry.getKey().substring(0, 1).toUpperCase(Locale.ROOT)
                                + entry.getKey().substring(1),
                        LongText.value(value, limit, configuration));
            }
        }
    }

    /**
     * An upper bound of the longest text a change returns: the texts Confluence answers (ids, titles, file
     * names; 255 characters each), the page URL (the web root of the instance, a space key of up to 255
     * characters, the page id and the percent-encoded title, up to 3 times 255 characters) and the parameter that
     * is echoed as it is: the page id. Free text such as {@code comment} or {@code body} is sent to Confluence and
     * never comes back, so it does not count.
     */
    private int longestWriteResult(ConfluenceInstanceRegistry instances, Map<String, Object> parameters) {
        Object name = parameters.get("instance");
        int url = instances
                .instance(name == null ? null : name.toString())
                .webUrl("")
                .length();
        return 255 + url + 255 + 20 + 3 * 255 + length(parameters.get("pageId"));
    }

    private static int length(Object value) {
        return value instanceof CharSequence text ? text.length() : 0;
    }
}
