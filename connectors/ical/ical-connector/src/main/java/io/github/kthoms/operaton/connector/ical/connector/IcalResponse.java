/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ical.connector;

import java.util.Map;
import org.operaton.connect.impl.AbstractConnectorResponse;

/**
 * Response of {@code ical}. Response parameters, usable in output parameter mappings: {@code operation}; for
 * {@code CREATE_EVENT} {@code document} (a file value), {@code uid}, {@code method}, {@code size} and, on request,
 * {@code text}; for {@code PARSE} {@code events}, {@code eventCount} and {@code method}; for {@code EXPAND}
 * {@code occurrences} and {@code occurrenceCount}; for {@code FREE_BUSY} {@code busy}, {@code free},
 * {@code busyMinutes} and {@code freeMinutes}; for {@code FETCH} {@code document} and {@code size}. See
 * {@link io.github.kthoms.operaton.connector.ical.operation.IcalAction}.
 */
public class IcalResponse extends AbstractConnectorResponse {

    private final Map<String, Object> outputs;

    public IcalResponse(Map<String, Object> outputs) {
        this.outputs = outputs;
    }

    @Override
    protected void collectResponseParameters(Map<String, Object> responseParameters) {
        responseParameters.putAll(outputs);
    }
}
