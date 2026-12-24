/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice.connector;

import io.github.kthoms.operaton.connector.einvoice.invoice.EInvoiceOperationException;
import io.github.kthoms.operaton.connector.einvoice.invoice.EInvoiceService;
import io.github.kthoms.operaton.connector.einvoice.operation.EInvoiceAction;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.delegate.JavaDelegate;

/**
 * Service task delegate that runs an E-Invoice operation; the alternative to the {@code e-invoice} connector with the
 * same parameters, given as <em>input parameters</em> of the service task (local variables of the activity), which
 * keeps the singleton delegate free of per-task state and thread-safe:
 *
 * <pre>{@code
 * <serviceTask id="readInvoice" operaton:delegateExpression="${einvoice}">
 *   <extensionElements><operaton:inputOutput>
 *     <operaton:inputParameter name="operation">PARSE</operaton:inputParameter>
 *     <operaton:inputParameter name="documentVariable">incomingInvoice</operaton:inputParameter>
 *     <operaton:outputParameter name="invoiceData">${einvoiceInvoice}</operaton:outputParameter>
 *   </operaton:inputOutput></extensionElements>
 * </serviceTask>
 * }</pre>
 *
 * Every output of the operation becomes a local variable of the activity named {@code einvoice} plus the capitalized
 * output name: {@code einvoiceInvoice}, {@code einvoiceProfile}, {@code einvoiceDocument},
 * {@code einvoiceFindings} and so on. Output parameters can map them out. See {@link EInvoiceAction} for the
 * parameters. The delegate reads only the names listed in {@link EInvoiceAction#PARAMETERS} from the local variables
 * and ignores any other, because it cannot tell an unknown input parameter from another local variable (a misspelled
 * optional parameter is simply missing); use the connector where unknown parameters must fail. Thread-safe: immutable apart from the thread-safe service.
 */
public class EInvoiceDelegate implements JavaDelegate {

    /** Names that look like a credential or an endpoint: this connector has none, so one here is a mistake. */
    private static final Set<String> REFUSED_NAMES = Set.of("token", "password", "secret", "url");

    private final EInvoiceService service;

    public EInvoiceDelegate(EInvoiceService service) {
        this.service = Objects.requireNonNull(service, "service");
    }

    @Override
    public void execute(DelegateExecution execution) {
        refuseCredentialLikeNames(execution);
        Map<String, Object> parameters = new HashMap<>();
        for (String name : EInvoiceAction.PARAMETERS) {
            if (execution.hasVariableLocal(name)) {
                parameters.put(name, execution.getVariableLocal(name));
            }
        }
        Map<String, Object> outputs = EInvoiceAction.execute(service, parameters, execution);
        outputs.forEach((name, value) -> execution.setVariableLocal(
                "einvoice" + Character.toUpperCase(name.charAt(0)) + name.substring(1), value));
    }

    /**
     * A local variable named like a credential or an endpoint is refused, with its name and never its value: the
     * connector has no credential and no endpoint, so such a variable would be ignored silently, and a secret that
     * somebody put there by habit should not travel with the activity instance unnoticed.
     */
    private static void refuseCredentialLikeNames(DelegateExecution execution) {
        for (String name : execution.getVariableNamesLocal()) {
            if (REFUSED_NAMES.contains(name.toLowerCase(Locale.ROOT))) {
                throw new EInvoiceOperationException(
                        "The local variable '%s' is refused: the E-Invoice delegate has no token, password, secret or url parameter, so remove it from the input parameters of the task"
                                .formatted(EInvoiceOperationException.name(name)));
            }
        }
    }
}
