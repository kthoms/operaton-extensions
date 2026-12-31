/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.solr.connect;

import java.util.List;
import java.util.concurrent.Callable;
import org.operaton.connect.impl.AbstractRequestInvocation;
import org.operaton.connect.spi.ConnectorRequest;
import org.operaton.connect.spi.ConnectorRequestInterceptor;

/** Runs a Solr call through the connector's request interceptor chain. */
final class SolrCall extends AbstractRequestInvocation<Callable<Object>> {

    SolrCall(Callable<Object> target, ConnectorRequest<?> request, List<ConnectorRequestInterceptor> interceptors) {
        super(target, request, interceptors);
    }

    @Override
    public Object invokeTarget() throws Exception {
        return target.call();
    }
}
