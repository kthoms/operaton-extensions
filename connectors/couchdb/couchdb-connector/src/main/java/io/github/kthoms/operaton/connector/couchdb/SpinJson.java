/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.couchdb;

/** Turns JSON text into a Spin JSON value for {@code resultAs=json}; isolated so that Spin stays optional. */
final class SpinJson {

    /** Test hook: when set, Spin is treated as missing (the class loading failure a missing jar gives). */
    static volatile boolean simulateMissing;

    private SpinJson() {}

    /**
     * Fails before any request is sent when Spin JSON is not usable, with the same detection and exception as
     * {@link #parse(String)}.
     *
     * @throws CouchDbConnectorException when Spin or its JSON data format is missing
     */
    static void requireAvailable() {
        parse("{}");
    }

    static Object parse(String json) {
        try {
            if (simulateMissing) {
                throw new NoClassDefFoundError("org/operaton/spin/Spin");
            }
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
