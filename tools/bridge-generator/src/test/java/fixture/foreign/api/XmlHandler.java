/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package fixture.foreign.api;

import org.xml.sax.helpers.DefaultHandler;

/** A hand-written class whose superclass is a JDK class outside java.* (module java.xml). */
public class XmlHandler extends DefaultHandler {
    public String lastElement() {
        return null;
    }
}
