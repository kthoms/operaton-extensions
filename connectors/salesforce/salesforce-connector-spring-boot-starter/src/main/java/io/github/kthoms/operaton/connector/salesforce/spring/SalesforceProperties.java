/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.salesforce.spring;

import io.github.kthoms.operaton.connector.salesforce.SalesforceOrgConfig;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.connector.salesforce.*}; they only map onto the plugin's configuration. */
@ConfigurationProperties("operaton.extensions.connector.salesforce")
public class SalesforceProperties {

    /** Org used when a call names none; optional when exactly one org is configured. */
    private String defaultOrg;

    /** The named org configurations. */
    private Map<String, SalesforceOrgConfig> orgs = new LinkedHashMap<>();

    public String getDefaultOrg() {
        return defaultOrg;
    }

    public void setDefaultOrg(String defaultOrg) {
        this.defaultOrg = defaultOrg;
    }

    public Map<String, SalesforceOrgConfig> getOrgs() {
        return orgs;
    }

    public void setOrgs(Map<String, SalesforceOrgConfig> orgs) {
        this.orgs = orgs;
    }
}
