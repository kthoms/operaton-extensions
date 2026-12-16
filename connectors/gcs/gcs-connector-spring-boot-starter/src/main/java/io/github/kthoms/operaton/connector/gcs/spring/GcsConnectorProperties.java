/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcs.spring;

import io.github.kthoms.operaton.connector.gcs.GcsStoreConfig;
import io.github.kthoms.operaton.connector.gcs.GcsStoreRegistry;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.connector.gcs.*}; they only map onto the plugin's configuration. */
@ConfigurationProperties("operaton.extensions.connector.gcs")
public class GcsConnectorProperties {

    /** Store used when a call names none; optional when exactly one store is configured. */
    private String defaultStore;

    /**
     * The longest text the delegates store as a string variable, 1 to 4000; longer text becomes a JSON object
     * value (needs Spin JSON). 2000 is the width of the text column on Oracle, 4000 on the other databases.
     */
    private int stringVariableLimit = GcsStoreRegistry.DEFAULT_STRING_VARIABLE_LIMIT;

    /** The named stores. */
    private Map<String, GcsStoreConfig> stores = new LinkedHashMap<>();

    public String getDefaultStore() {
        return defaultStore;
    }

    public void setDefaultStore(String defaultStore) {
        this.defaultStore = defaultStore;
    }

    public int getStringVariableLimit() {
        return stringVariableLimit;
    }

    public void setStringVariableLimit(int stringVariableLimit) {
        this.stringVariableLimit = stringVariableLimit;
    }

    public Map<String, GcsStoreConfig> getStores() {
        return stores;
    }

    public void setStores(Map<String, GcsStoreConfig> stores) {
        this.stores = stores;
    }
}
