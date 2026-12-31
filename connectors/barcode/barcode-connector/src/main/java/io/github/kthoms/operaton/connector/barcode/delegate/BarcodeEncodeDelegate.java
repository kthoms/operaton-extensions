/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.barcode.delegate;

import io.github.kthoms.operaton.connector.barcode.operation.BarcodeAction;
import io.github.kthoms.operaton.connector.barcode.service.BarcodeService;

/**
 * Service task delegate that generates a barcode image; the alternative to the {@code barcode-encode} connector with
 * the same parameters, given as input parameters of the service task:
 *
 * <pre>{@code
 * <serviceTask id="printLabel" operaton:delegateExpression="${barcodeEncode}">
 *   <extensionElements><operaton:inputOutput>
 *     <operaton:inputParameter name="format">QR_CODE</operaton:inputParameter>
 *     <operaton:inputParameter name="content">${trackingUrl}</operaton:inputParameter>
 *     <operaton:outputParameter name="label">${execution.getVariableLocalTyped('barcodeImage')}</operaton:outputParameter>
 *   </operaton:inputOutput></extensionElements>
 * </serviceTask>
 * }</pre>
 *
 * Outputs, as local variables of the activity: {@code barcodeImage} (a file variable with the file name and media
 * type), {@code barcodeMediaType}, {@code barcodeFileName}, {@code barcodeFormat}, {@code barcodeImageFormat},
 * {@code barcodeWidth}, {@code barcodeHeight}. See {@link BarcodeAction} for the parameters. Thread-safe.
 */
public class BarcodeEncodeDelegate extends AbstractBarcodeDelegate {

    /**
     * @param stringVariableLimit the longest text stored as a string variable, 1 to 4000
     * @throws io.github.kthoms.operaton.connector.barcode.BarcodeConnectorException if it is outside that range
     */
    public BarcodeEncodeDelegate(BarcodeService service, int stringVariableLimit) {
        super(service, stringVariableLimit, BarcodeAction.Operation.ENCODE);
    }
}
