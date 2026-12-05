/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.pdf.connector;

import io.github.kthoms.operaton.connector.pdf.document.PdfService;
import io.github.kthoms.operaton.connector.pdf.operation.PdfAction;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;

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
 * See {@link PdfAction} for the parameters. Thread-safe: immutable apart from the thread-safe service.
 */
public class PdfDelegate implements JavaDelegate {

    private final PdfService service;

    public PdfDelegate(PdfService service) {
        this.service = Objects.requireNonNull(service, "service");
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
        outputs.forEach((name, value) ->
                execution.setVariableLocal("pdf" + Character.toUpperCase(name.charAt(0)) + name.substring(1), value));
    }
}
