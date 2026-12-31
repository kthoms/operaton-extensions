/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.couchdb.connect;

import java.util.List;
import java.util.concurrent.Callable;
import org.operaton.connect.impl.AbstractRequestInvocation;
import org.operaton.connect.spi.ConnectorRequest;
import org.operaton.connect.spi.ConnectorRequestInterceptor;

/** Runs a CouchDB call through the connector's request interceptor chain. */
final class CouchDbCall extends AbstractRequestInvocation<Callable<Object>> {

    CouchDbCall(Callable<Object> target, ConnectorRequest<?> request, List<ConnectorRequestInterceptor> interceptors) {
        super(target, request, interceptors);
    }

    @Override
    public Object invokeTarget() throws Exception {
        return target.call();
    }
}
