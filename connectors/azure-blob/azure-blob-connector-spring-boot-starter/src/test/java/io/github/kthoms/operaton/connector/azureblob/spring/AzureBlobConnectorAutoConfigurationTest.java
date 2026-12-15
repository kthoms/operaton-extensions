/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureblob.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.azureblob.AzureBlobConnectorPlugin;
import io.github.kthoms.operaton.connector.azureblob.AzureBlobStoreRegistry;
import io.github.kthoms.operaton.connector.azureblob.delegate.AzureBlobPutDelegate;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class AzureBlobConnectorAutoConfigurationTest {

    private static final String PREFIX = "operaton.extensions.connector.azure-blob.";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(AzureBlobConnectorAutoConfiguration.class));

    @Test
    void bindsStoresAndRegistersPluginAndDelegates() {
        runner.withPropertyValues(
                        PREFIX + "default-store=docs",
                        PREFIX + "stores.docs.endpoint=http://localhost:10000/devstoreaccount1",
                        PREFIX + "stores.docs.account-name=devstoreaccount1",
                        PREFIX + "stores.docs.account-key=a2V5",
                        PREFIX + "stores.docs.container=documents",
                        PREFIX + "stores.docs.max-download-bytes=2048",
                        PREFIX + "stores.docs.sas-expiry=PT1H",
                        PREFIX + "stores.docs.max-tries=2",
                        PREFIX + "stores.archive.account-name=contosoarchive",
                        PREFIX + "stores.archive.managed-identity=true",
                        PREFIX + "stores.archive.container=archive")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context)
                            .hasSingleBean(AzureBlobConnectorPlugin.class)
                            .hasSingleBean(AzureBlobPutDelegate.class);
                    AzureBlobStoreRegistry registry = context.getBean(AzureBlobStoreRegistry.class);
                    assertThat(registry.store(null).config().getContainer()).isEqualTo("documents");
                    assertThat(registry.store(null).config().getMaxDownloadBytes())
                            .isEqualTo(2048);
                    assertThat(registry.store("docs").config().getSasExpiry()).isEqualTo(Duration.ofHours(1));
                    assertThat(registry.store("docs").config().getMaxTries()).isEqualTo(2);
                    assertThat(registry.store("archive").config().getContainer())
                            .isEqualTo("archive");
                    assertThat(registry.store("archive").config().isManagedIdentity())
                            .isTrue();
                });
    }

    @Test
    void mapsTheStringVariableLimitWithDefault2000() {
        String[] store = {
            PREFIX + "stores.docs.account-name=contosodocs",
            PREFIX + "stores.docs.managed-identity=true",
            PREFIX + "stores.docs.container=documents"
        };
        runner.withPropertyValues(store)
                .run(context -> assertThat(
                                context.getBean(AzureBlobStoreRegistry.class).stringVariableLimit())
                        .isEqualTo(2000));
        runner.withPropertyValues(store)
                .withPropertyValues(PREFIX + "string-variable-limit=4000")
                .run(context -> assertThat(
                                context.getBean(AzureBlobStoreRegistry.class).stringVariableLimit())
                        .isEqualTo(4000));
        for (String value : new String[] {"0", "4001"}) {
            runner.withPropertyValues(store)
                    .withPropertyValues(PREFIX + "string-variable-limit=" + value)
                    .run(context -> assertThat(context)
                            .hasFailed()
                            .getFailure()
                            .hasStackTraceContaining("string-variable-limit must be between 1 and 4000, was " + value));
        }
    }

    @Test
    void refusesToStartWithoutStores() {
        runner.run(context ->
                assertThat(context).hasFailed().getFailure().hasStackTraceContaining("No Azure Blob store configured"));
    }

    @Test
    void refusesToStartWithInvalidStore() {
        runner.withPropertyValues(PREFIX + "stores.docs.account-key=only-the-key")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("account-key requires account-name"));
    }

    @Test
    void canBeDisabled() {
        runner.withPropertyValues(PREFIX + "enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(AzureBlobConnectorPlugin.class));
    }
}
