/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcs.spring;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.kthoms.operaton.connector.gcs.GcsConnectorPlugin;
import io.github.kthoms.operaton.connector.gcs.GcsStoreConfig;
import io.github.kthoms.operaton.connector.gcs.GcsStoreRegistry;
import io.github.kthoms.operaton.connector.gcs.delegate.GcsPutDelegate;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class GcsConnectorAutoConfigurationTest {

    private static final String PREFIX = "operaton.extensions.connector.gcs.";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(GcsConnectorAutoConfiguration.class));

    @Test
    void bindsStoresAndRegistersPluginAndDelegates() {
        runner.withPropertyValues(
                        PREFIX + "default-store=docs",
                        PREFIX + "stores.docs.endpoint=http://localhost:4443",
                        PREFIX + "stores.docs.public-endpoint=https://files.example.org",
                        PREFIX + "stores.docs.anonymous=true",
                        PREFIX + "stores.docs.project-id=my-project",
                        PREFIX + "stores.docs.bucket=documents",
                        PREFIX + "stores.docs.max-download-bytes=2048",
                        PREFIX + "stores.docs.signed-url-expiry=PT1H",
                        PREFIX + "stores.docs.max-tries=2",
                        PREFIX + "stores.archive.endpoint=http://localhost:4443",
                        PREFIX + "stores.archive.anonymous=true",
                        PREFIX + "stores.archive.signing-credentials-file=/run/secrets/signer.json",
                        PREFIX + "stores.archive.bucket=archive")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(GcsConnectorPlugin.class).hasSingleBean(GcsPutDelegate.class);
                    GcsStoreRegistry registry = context.getBean(GcsStoreRegistry.class);
                    GcsStoreConfig docs = registry.store(null).config();
                    assertThat(docs.getBucket()).isEqualTo("documents");
                    assertThat(docs.getProjectId()).isEqualTo("my-project");
                    assertThat(docs.getPublicEndpoint()).isEqualTo("https://files.example.org");
                    assertThat(docs.isAnonymous()).isTrue();
                    assertThat(docs.getMaxDownloadBytes()).isEqualTo(2048);
                    assertThat(docs.getSignedUrlExpiry()).isEqualTo(Duration.ofHours(1));
                    assertThat(docs.getMaxTries()).isEqualTo(2);
                    GcsStoreConfig archive = context.getBean(GcsConnectorProperties.class)
                            .getStores()
                            .get("archive");
                    assertThat(archive.getBucket()).isEqualTo("archive");
                    assertThat(archive.getSigningCredentialsFile()).isEqualTo("/run/secrets/signer.json");
                });
    }

    @Test
    void contradictingCredentialsStopTheApplication() {
        runner.withPropertyValues(
                        PREFIX + "stores.docs.credentials-file=/run/secrets/key.json",
                        PREFIX + "stores.docs.credentials-json={}",
                        PREFIX + "stores.docs.bucket=documents")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining(
                                "credentials-file, credentials-json and anonymous are mutually exclusive"));
    }

    @Test
    void mapsTheStringVariableLimitWithDefault2000() {
        String[] store = {
            PREFIX + "stores.docs.endpoint=http://localhost:4443",
            PREFIX + "stores.docs.anonymous=true",
            PREFIX + "stores.docs.bucket=documents"
        };
        runner.withPropertyValues(store)
                .run(context -> assertThat(
                                context.getBean(GcsStoreRegistry.class).stringVariableLimit())
                        .isEqualTo(2000));
        runner.withPropertyValues(store)
                .withPropertyValues(PREFIX + "string-variable-limit=4000")
                .run(context -> assertThat(
                                context.getBean(GcsStoreRegistry.class).stringVariableLimit())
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
        runner.run(context -> assertThat(context)
                .hasFailed()
                .getFailure()
                .hasStackTraceContaining("No Google Cloud Storage store configured"));
    }

    @Test
    void refusesToStartWithInvalidStore() {
        runner.withPropertyValues(PREFIX + "stores.docs.anonymous=true")
                .run(context -> assertThat(context)
                        .hasFailed()
                        .getFailure()
                        .hasStackTraceContaining("anonymous requires an endpoint"));
    }

    @Test
    void canBeDisabled() {
        runner.withPropertyValues(PREFIX + "enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(GcsConnectorPlugin.class));
    }
}
