/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.barcode.delegate;

import io.github.kthoms.operaton.connector.barcode.operation.BarcodeAction;
import io.github.kthoms.operaton.connector.barcode.service.BarcodeService;

/**
 * Service task delegate that decodes a barcode from an image; the alternative to the {@code barcode-decode} connector
 * with the same parameters, given as input parameters of the service task:
 *
 * <pre>{@code
 * <serviceTask id="readDeliveryNote" operaton:delegateExpression="${barcodeDecode}">
 *   <extensionElements><operaton:inputOutput>
 *     <operaton:inputParameter name="image">${execution.getVariableTyped('scan')}</operaton:inputParameter>
 *     <operaton:outputParameter name="found">${barcodeFound}</operaton:outputParameter>
 *     <operaton:outputParameter name="shipment">${execution.getVariableLocalTyped('barcodeText')}</operaton:outputParameter>
 *   </operaton:inputOutput></extensionElements>
 * </serviceTask>
 * }</pre>
 *
 * Outputs, as local variables of the activity: {@code barcodeFound}, {@code barcodeText}, {@code barcodeFormat},
 * {@code barcodeGs1}, {@code barcodeGs1Text}, {@code barcodeGs1Elements} (a JSON object value), {@code barcodeGs1Error}. A text longer than the
 * plugin's {@code stringVariableLimit} is stored as a JSON object value that reads back as the same {@code String}
 * (both need Spin JSON in the engine; without it the call fails with an explanation). See {@link BarcodeAction} for the
 * parameters. Thread-safe.
 */
public class BarcodeDecodeDelegate extends AbstractBarcodeDelegate {

    /**
     * @param stringVariableLimit the longest text stored as a string variable, 1 to 4000
     * @throws io.github.kthoms.operaton.connector.barcode.BarcodeConnectorException if it is outside that range
     */
    public BarcodeDecodeDelegate(BarcodeService service, int stringVariableLimit) {
        super(service, stringVariableLimit, BarcodeAction.Operation.DECODE);
    }
}
