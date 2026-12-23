/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.iso20022.connector;

import java.util.Map;
import org.operaton.connect.impl.AbstractConnectorResponse;

/**
 * Response of {@code iso20022}. Response parameters, usable in output parameter mappings: {@code operation}; for
 * {@code GENERATE_*} {@code document} (a file value), {@code messageId}, {@code paymentCount}, {@code controlSum} and
 * {@code size}; for {@code PARSE_*} {@code entries}, {@code entryCount}, {@code messageId}, {@code creationDateTime},
 * {@code reportCount} and {@code accountIbans}. See
 * {@link io.github.kthoms.operaton.connector.iso20022.operation.Iso20022Action}.
 */
public class Iso20022Response extends AbstractConnectorResponse {

    private final Map<String, Object> outputs;

    public Iso20022Response(Map<String, Object> outputs) {
        this.outputs = outputs;
    }

    @Override
    protected void collectResponseParameters(Map<String, Object> responseParameters) {
        responseParameters.putAll(outputs);
    }
}
