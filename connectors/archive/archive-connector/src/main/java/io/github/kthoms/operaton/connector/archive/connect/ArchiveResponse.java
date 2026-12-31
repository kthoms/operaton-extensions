/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.archive.connect;

import java.util.Map;
import org.operaton.connect.impl.AbstractConnectorResponse;

/** Response of an {@code archive-*} connector: the outputs of the operation, usable in output parameter mappings. */
public class ArchiveResponse extends AbstractConnectorResponse {

    private final Map<String, Object> outputs;

    public ArchiveResponse(Map<String, Object> outputs) {
        this.outputs = outputs;
    }

    @Override
    protected void collectResponseParameters(Map<String, Object> responseParameters) {
        responseParameters.putAll(outputs);
    }
}
