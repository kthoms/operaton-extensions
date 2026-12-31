/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.barcode.connector;

import io.github.kthoms.operaton.connector.barcode.operation.BarcodeAction;
import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;

/** Request of {@code barcode-encode} and {@code barcode-decode}; the parameters are listed in {@link BarcodeAction}. */
public class BarcodeRequest extends AbstractConnectorRequest<BarcodeResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    BarcodeRequest(BarcodeConnector connector) {
        super((Connector) connector);
    }

    /** Sets a parameter fluently; for use from Java. */
    public BarcodeRequest with(String name, Object value) {
        setRequestParameter(name, value);
        return this;
    }
}
