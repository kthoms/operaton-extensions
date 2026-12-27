/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ldap.connect;

import java.util.List;
import java.util.concurrent.Callable;
import org.operaton.connect.impl.AbstractRequestInvocation;
import org.operaton.connect.spi.ConnectorRequest;
import org.operaton.connect.spi.ConnectorRequestInterceptor;

/** Runs an LDAP call through the connector's request interceptor chain. */
final class LdapCall extends AbstractRequestInvocation<Callable<Object>> {

    LdapCall(Callable<Object> target, ConnectorRequest<?> request, List<ConnectorRequestInterceptor> interceptors) {
        super(target, request, interceptors);
    }

    @Override
    public Object invokeTarget() throws Exception {
        return target.call();
    }
}
