/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.spreadsheet.connector;

import io.github.kthoms.operaton.connector.spreadsheet.operation.SpreadsheetAction;
import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;

/** Request of {@code spreadsheet}; the parameters are listed in {@link SpreadsheetAction}. */
public class SpreadsheetRequest extends AbstractConnectorRequest<SpreadsheetResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    SpreadsheetRequest(SpreadsheetConnector connector) {
        super((Connector) connector);
    }

    /** Sets a parameter fluently; for use from Java. */
    public SpreadsheetRequest with(String name, Object value) {
        setRequestParameter(name, value);
        return this;
    }

    public SpreadsheetRequest operation(String operation) {
        return with(SpreadsheetAction.OPERATION, operation);
    }
}
