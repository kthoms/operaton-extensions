/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.iso20022.connector;

import io.github.kthoms.operaton.connector.iso20022.operation.Iso20022Action;
import org.operaton.connect.impl.AbstractConnectorRequest;
import org.operaton.connect.spi.Connector;

/** Request of {@code iso20022}; the parameters are listed in {@link Iso20022Action}. */
public class Iso20022Request extends AbstractConnectorRequest<Iso20022Response> {

    @SuppressWarnings({"unchecked", "rawtypes"})
    Iso20022Request(Iso20022Connector connector) {
        super((Connector) connector);
    }

    /** Sets a parameter fluently; for use from Java. */
    public Iso20022Request with(String name, Object value) {
        setRequestParameter(name, value);
        return this;
    }

    public Iso20022Request operation(String operation) {
        return with(Iso20022Action.OPERATION, operation);
    }
}
