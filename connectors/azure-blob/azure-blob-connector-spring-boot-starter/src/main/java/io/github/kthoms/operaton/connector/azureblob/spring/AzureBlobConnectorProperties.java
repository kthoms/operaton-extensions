/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureblob.spring;

import io.github.kthoms.operaton.connector.azureblob.AzureBlobStoreConfig;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Properties {@code operaton.extensions.connector.azure-blob.*}; they only map onto the plugin's configuration. */
@ConfigurationProperties("operaton.extensions.connector.azure-blob")
public class AzureBlobConnectorProperties {

    /** Store used when a call names none; optional when exactly one store is configured. */
    private String defaultStore;

    /** The named stores. */
    private Map<String, AzureBlobStoreConfig> stores = new LinkedHashMap<>();

    public String getDefaultStore() {
        return defaultStore;
    }

    public void setDefaultStore(String defaultStore) {
        this.defaultStore = defaultStore;
    }

    public Map<String, AzureBlobStoreConfig> getStores() {
        return stores;
    }

    public void setStores(Map<String, AzureBlobStoreConfig> stores) {
        this.stores = stores;
    }
}
