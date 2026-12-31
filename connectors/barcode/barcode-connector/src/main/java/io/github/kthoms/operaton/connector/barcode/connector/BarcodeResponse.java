/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.barcode.connector;

import java.util.Map;
import org.operaton.connect.impl.AbstractConnectorResponse;

/**
 * Response of {@code barcode-encode} ({@code image}, {@code mediaType}, {@code fileName}, {@code format},
 * {@code imageFormat}, {@code width}, {@code height}) and {@code barcode-decode} ({@code found}, {@code text},
 * {@code format}, {@code gs1}, {@code gs1Text}, {@code gs1Elements}, {@code gs1Error}), usable in output parameter mappings. See
 * {@link io.github.kthoms.operaton.connector.barcode.operation.BarcodeAction}.
 */
public class BarcodeResponse extends AbstractConnectorResponse {

    private final Map<String, Object> outputs;

    public BarcodeResponse(Map<String, Object> outputs) {
        this.outputs = outputs;
    }

    @Override
    protected void collectResponseParameters(Map<String, Object> responseParameters) {
        responseParameters.putAll(outputs);
    }
}
