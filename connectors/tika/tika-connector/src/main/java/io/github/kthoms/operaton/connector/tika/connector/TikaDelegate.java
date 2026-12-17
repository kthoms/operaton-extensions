/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.tika.connector;

import io.github.kthoms.operaton.connector.tika.document.TikaService;
import io.github.kthoms.operaton.connector.tika.internal.LongText;
import io.github.kthoms.operaton.connector.tika.internal.Outputs;
import io.github.kthoms.operaton.connector.tika.operation.TikaAction;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;
import org.operaton.bpm.engine.variable.value.TypedValue;

/**
 * Service task delegate that runs a Tika operation; the alternative to the {@code tika} connector with the same
 * parameters, given as <em>input parameters</em> of the service task (local variables of the activity), which keeps
 * the singleton delegate free of per-task state and thread-safe:
 *
 * <pre>{@code
 * <serviceTask id="readDocument" operaton:delegateExpression="${tika}">
 *   <extensionElements><operaton:inputOutput>
 *     <operaton:inputParameter name="operation">EXTRACT_TEXT</operaton:inputParameter>
 *     <operaton:inputParameter name="document">${inboundDocument}</operaton:inputParameter>
 *     <operaton:outputParameter name="documentText">${execution.getVariableLocalTyped('tikaText')}</operaton:outputParameter>
 *   </operaton:inputOutput></extensionElements>
 * </serviceTask>
 * }</pre>
 *
 * Every output of the operation becomes a local variable of the activity named {@code tika} plus the capitalized
 * output name: {@code tikaMediaType}, {@code tikaSupported}, {@code tikaText}, {@code tikaTruncated},
 * {@code tikaMetadata}, {@code tikaLanguage}, {@code tikaConfidence}, {@code tikaScore}. A text longer than the
 * plugin's {@code stringVariableLimit} (default 2000; a string variable is stored in at most 2000 characters on
 * Oracle and 4000 on the other databases) is stored as a JSON object value that reads back as the same
 * {@code String}, and the metadata map is stored as a JSON object value (both need Spin JSON in the engine; without
 * it the call fails with an explanation instead of a database error at flush time). See {@link TikaAction} for the parameters. Thread-safe: immutable apart from the thread-safe
 * service.
 */
public class TikaDelegate implements JavaDelegate {

    private final TikaService service;
    private final int stringVariableLimit;

    /** A delegate with the default {@code string-variable-limit} of {@value LongText#DEFAULT_STRING_VARIABLE_LIMIT}. */
    public TikaDelegate(TikaService service) {
        this(service, LongText.DEFAULT_STRING_VARIABLE_LIMIT);
    }

    /**
     * @param stringVariableLimit the longest text stored as a string variable, 1 to 4000
     * @throws io.github.kthoms.operaton.connector.tika.document.TikaOperationException if it is outside that range
     */
    public TikaDelegate(TikaService service, int stringVariableLimit) {
        this.service = Objects.requireNonNull(service, "service");
        this.stringVariableLimit = LongText.checkLimit(stringVariableLimit);
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> parameters = new HashMap<>();
        for (String name : TikaAction.PARAMETERS) {
            if (execution.hasVariableLocal(name)) {
                parameters.put(name, execution.getVariableLocalTyped(name));
            }
        }
        Map<String, Object> outputs = TikaAction.execute(
                service, unwrap(parameters), execution, stringVariableLimit, TikaAction.Surface.DELEGATE);
        ProcessEngineConfigurationImpl configuration = Context.getProcessEngineConfiguration();
        outputs.forEach((name, value) -> execution.setVariableLocal(
                "tika" + Character.toUpperCase(name.charAt(0)) + name.substring(1),
                Outputs.value(value, stringVariableLimit, configuration)));
    }

    /** Typed values keep a file variable's name; only the document parameter is kept typed. */
    private static Map<String, Object> unwrap(Map<String, Object> typed) {
        Map<String, Object> parameters = new HashMap<>();
        typed.forEach((name, value) -> parameters.put(
                name, TikaAction.DOCUMENT.equals(name) || !(value instanceof TypedValue t) ? value : t.getValue()));
        return parameters;
    }
}
