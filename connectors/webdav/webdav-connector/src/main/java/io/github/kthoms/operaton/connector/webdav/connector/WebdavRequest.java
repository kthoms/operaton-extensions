/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.webdav.connector;

import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;
import org.operaton.connect.spi.ConnectorRequest;

/** The request of an WebDAV connector: the parameters are documented in the README. */
public final class WebdavRequest extends AbstractConnectorRequest<WebdavResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    WebdavRequest(WebdavConnector connector) {
        super((Connector<ConnectorRequest<WebdavResponse>>) (Connector) connector);
    }
}
