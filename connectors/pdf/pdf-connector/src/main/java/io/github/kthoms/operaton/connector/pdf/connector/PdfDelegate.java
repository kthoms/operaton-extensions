/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pdf.connector;

import io.github.kthoms.operaton.connector.pdf.document.PdfService;
import io.github.kthoms.operaton.connector.pdf.internal.LongText;
import io.github.kthoms.operaton.connector.pdf.operation.PdfAction;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;
import org.operaton.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * Service task delegate that runs a PDF operation; the alternative to the {@code pdf} connector with the same
 * parameters, given as <em>input parameters</em> of the service task (local variables of the activity), which keeps
 * the singleton delegate free of per-task state and thread-safe:
 *
 * <pre>{@code
 * <serviceTask id="renderInvoice" operaton:delegateExpression="${pdf}">
 *   <extensionElements><operaton:inputOutput>
 *     <operaton:inputParameter name="operation">GENERATE</operaton:inputParameter>
 *     <operaton:inputParameter name="templateName">invoice</operaton:inputParameter>
 *     <operaton:inputParameter name="data">${invoiceData}</operaton:inputParameter>
 *     <operaton:outputParameter name="invoicePdf">${pdfDocument}</operaton:outputParameter>
 *   </operaton:inputOutput></extensionElements>
 * </serviceTask>
 * }</pre>
 *
 * Every output of the operation becomes a local variable of the activity named {@code pdf} plus the capitalized output
 * name: {@code pdfDocument}, {@code pdfPages}, {@code pdfSize}, {@code pdfText}. Output parameters can map them out.
 * A text longer than the plugin's {@code stringVariableLimit} (default 2000; a string variable is stored in at most
 * 2000 characters on Oracle and 4000 on the other databases) is stored as a JSON object value that reads back as the
 * same {@code String} (needs Spin JSON in the engine; without it the call fails with an explanation instead of a
 * database error at flush time). See {@link PdfAction} for the parameters. Thread-safe: immutable apart from the thread-safe service.
 */
public class PdfDelegate implements JavaDelegate {

    private final PdfService service;
    private final int stringVariableLimit;

    /** A delegate with the default {@code string-variable-limit} of {@value LongText#DEFAULT_STRING_VARIABLE_LIMIT}. */
    public PdfDelegate(PdfService service) {
        this(service, LongText.DEFAULT_STRING_VARIABLE_LIMIT);
    }

    /**
     * @param stringVariableLimit the longest text stored as a string variable, 1 to 4000
     * @throws io.github.kthoms.operaton.connector.pdf.document.PdfOperationException if it is outside that range
     */
    public PdfDelegate(PdfService service, int stringVariableLimit) {
        this.service = Objects.requireNonNull(service, "service");
        this.stringVariableLimit = LongText.checkLimit(stringVariableLimit);
    }

    @Override
    public void execute(DelegateExecution execution) {
        Map<String, Object> parameters = new HashMap<>();
        for (String name : PdfAction.PARAMETERS) {
            if (execution.hasVariableLocal(name)) {
                parameters.put(name, execution.getVariableLocal(name));
            }
        }
        Map<String, Object> outputs = PdfAction.execute(service, parameters, execution);
        ProcessEngineConfigurationImpl configuration = Context.getProcessEngineConfiguration();
        outputs.forEach((name, value) -> execution.setVariableLocal(
                "pdf" + Character.toUpperCase(name.charAt(0)) + name.substring(1),
                LongText.value(value, stringVariableLimit, configuration)));
    }
}
