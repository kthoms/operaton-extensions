/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ldap.connect;

import io.github.kthoms.operaton.connector.ldap.LdapConnectorException;
import io.github.kthoms.operaton.connector.ldap.LdapOperations;
import io.github.kthoms.operaton.connector.ldap.LdapOperations.Operation;
import java.util.concurrent.Callable;
import org.operaton.connect.impl.AbstractConnector;

/**
 * A connector that runs one {@link Operation}: {@code ldap-search}, {@code ldap-read}, {@code ldap-add},
 * {@code ldap-modify}, {@code ldap-delete} or {@code ldap-authenticate}. Inputs and outputs are documented in the
 * README. The instance is shared by all process instances and keeps no state; the connections come from
 * {@link io.github.kthoms.operaton.connector.ldap.LdapConnectors}.
 */
public class LdapConnector extends AbstractConnector<LdapRequest, LdapResponse> {

    private final Operation operation;

    public LdapConnector(Operation operation) {
        super(operation.connectorId());
        this.operation = operation;
    }

    @Override
    public LdapRequest createRequest() {
        return new LdapRequest(this);
    }

    @Override
    public LdapResponse execute(LdapRequest request) {
        Callable<Object> call =
                () -> new LdapResponse(LdapOperations.current().execute(operation, request.getRequestParameters()));
        try {
            return (LdapResponse) new LdapCall(call, request, requestInterceptors).proceed();
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new LdapConnectorException("Connector " + operation.connectorId() + " failed: " + e.getMessage(), e);
        }
    }
}
