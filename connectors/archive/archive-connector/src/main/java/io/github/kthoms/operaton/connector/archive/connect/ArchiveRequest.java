/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.archive.connect;

import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;

/** Request of an {@code archive-*} connector; the parameters are listed in the README. */
public class ArchiveRequest extends AbstractConnectorRequest<ArchiveResponse> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    ArchiveRequest(ArchiveConnector connector) {
        super((Connector) connector);
    }

    /** Sets a parameter fluently; for use from Java. */
    public ArchiveRequest with(String name, Object value) {
        setRequestParameter(name, value);
        return this;
    }
}
