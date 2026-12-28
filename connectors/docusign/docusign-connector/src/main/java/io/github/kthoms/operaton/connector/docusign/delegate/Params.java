/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Shape copied from connectors/pagerduty (Params.java#rejectForbidden) of this repository; the names were changed.
 */
package io.github.kthoms.operaton.connector.docusign.delegate;

import io.github.kthoms.operaton.connector.docusign.DocusignException;
import java.util.Locale;
import java.util.Set;
import org.operaton.bpm.engine.delegate.DelegateExecution;

/**
 * The local variables a delegate refuses: names of credentials and endpoints. Those are configuration, never call
 * input; every other local variable belongs to the modeller and is ignored. Not API.
 */
final class Params {

    /** Lower case; compared case-insensitively. */
    private static final Set<String> FORBIDDEN = Set.of(
            "token",
            "accesstoken",
            "access_token",
            "password",
            "secret",
            "privatekey",
            "private_key",
            "hmackeys",
            "hmac_keys",
            "integrationkey",
            "integration_key",
            "url",
            "baseurl",
            "base_url",
            "baseuri",
            "base_uri",
            "authhost",
            "auth_host",
            "host");

    private Params() {}

    /**
     * Fails for a local variable of the execution whose name is on the list.
     *
     * @throws DocusignException naming the variable, never its value
     */
    static void rejectForbidden(DelegateExecution execution) {
        for (String name : execution.getVariableNamesLocal()) {
            if (FORBIDDEN.contains(name.toLowerCase(Locale.ROOT))) {
                throw new DocusignException("docusign: local variable '" + name
                        + "' is not accepted: credentials and endpoints are configuration"
                        + " (operaton.extensions.connector.docusign.*), never call input");
            }
        }
    }
}
