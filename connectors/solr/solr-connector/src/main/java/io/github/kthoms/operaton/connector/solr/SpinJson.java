/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.solr;

import org.operaton.spin.Spin;

/** Turns a result into a Spin JSON value for {@code resultAs=json}; Spin is an optional dependency. */
final class SpinJson {

    private SpinJson() {}

    static Object of(Object value) {
        try {
            return Spin.JSON(value);
        } catch (RuntimeException e) {
            if (e.getClass().getName().startsWith("org.operaton.spin.")) {
                throw new SolrConnectorException(
                        "resultAs=json needs the Spin JSON data format (operaton-spin-dataformat-json-jackson) on the"
                                + " classpath: " + e.getMessage(),
                        e);
            }
            throw e;
        } catch (NoClassDefFoundError e) {
            throw new SolrConnectorException(
                    "resultAs=json needs Operaton Spin (operaton-spin-core and operaton-spin-dataformat-json-jackson)"
                            + " on the classpath",
                    e);
        }
    }
}
