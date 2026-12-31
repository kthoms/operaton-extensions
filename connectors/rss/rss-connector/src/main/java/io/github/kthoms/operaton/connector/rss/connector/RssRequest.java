/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.rss.connector;

import io.github.kthoms.operaton.connector.rss.operation.RssAction;
import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;

/** Request of {@code rss-fetch}; the parameters are listed in {@link RssAction}. */
public class RssRequest extends AbstractConnectorRequest<RssResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    RssRequest(RssConnector connector) {
        super((Connector) connector);
    }

    /**
     * Sets a parameter fluently; for use from Java.
     *
     * @param name the parameter name
     * @param value the value
     * @return this request
     */
    public RssRequest with(String name, Object value) {
        setRequestParameter(name, value);
        return this;
    }

    /**
     * Sets the feed address.
     *
     * @param url the address of the feed
     * @return this request
     */
    public RssRequest url(String url) {
        return with(RssAction.URL, url);
    }
}
