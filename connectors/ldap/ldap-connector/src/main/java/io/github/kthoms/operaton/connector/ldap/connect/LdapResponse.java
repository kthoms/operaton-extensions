/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ldap.connect;

import java.util.Map;
import org.operaton.connect.impl.AbstractConnectorResponse;

/**
 * Response of an {@code ldap-*} connector. The output parameters depend on the operation, see the README: for example
 * {@code result}, {@code entryCount}, {@code truncated} (search), {@code found} (read), {@code dn} (add),
 * {@code modified}, {@code deleted}, {@code authenticated}.
 */
public class LdapResponse extends AbstractConnectorResponse {

    private final Map<String, Object> outputs;

    LdapResponse(Map<String, Object> outputs) {
        this.outputs = outputs;
    }

    @Override
    protected void collectResponseParameters(Map<String, Object> responseParameters) {
        responseParameters.putAll(outputs);
    }
}
