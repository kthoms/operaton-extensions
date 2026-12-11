/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.elasticsearch;

final class SpinJson {

    private SpinJson() {}

    static Object parse(String json) {
        try {
            return org.operaton.spin.Spin.JSON(json);
        } catch (RuntimeException e) {
            if (e.getClass().getName().startsWith("org.operaton.spin.")) {
                throw new ElasticsearchConnectorException(
                        "resultAs=json needs the Spin JSON data format (operaton-spin-dataformat-json-jackson) on the"
                                + " classpath: " + e.getMessage(),
                        e);
            }
            throw e;
        } catch (NoClassDefFoundError e) {
            throw new ElasticsearchConnectorException(
                    "resultAs=json needs Operaton Spin (operaton-spin-core and operaton-spin-dataformat-json-jackson)"
                            + " on the classpath",
                    e);
        }
    }
}
