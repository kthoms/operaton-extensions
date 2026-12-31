/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.couchdb;

/** Turns JSON text into a Spin JSON value for {@code resultAs=json}; isolated so that Spin stays optional. */
final class SpinJson {

    private SpinJson() {}

    static Object parse(String json) {
        try {
            return org.operaton.spin.Spin.JSON(json);
        } catch (RuntimeException e) {
            if (e.getClass().getName().startsWith("org.operaton.spin.")) {
                throw new CouchDbConnectorException(
                        "resultAs=json needs the Spin JSON data format (operaton-spin-dataformat-json-jackson) on the"
                                + " classpath: " + e.getMessage(),
                        e);
            }
            throw e;
        } catch (NoClassDefFoundError e) {
            throw new CouchDbConnectorException(
                    "resultAs=json needs Operaton Spin (operaton-spin-core and operaton-spin-dataformat-json-jackson)"
                            + " on the classpath",
                    e);
        }
    }
}
