/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azureeventhubs;

import static org.assertj.core.api.Assertions.assertThat;

import com.azure.core.credential.AccessToken;
import com.azure.core.credential.TokenCredential;
import com.azure.core.credential.TokenRequestContext;
import com.azure.messaging.eventhubs.EventHubProducerAsyncClient;
import com.azure.messaging.eventhubs.EventProcessorClient;
import com.azure.messaging.eventhubs.checkpointstore.blob.BlobCheckpointStore;
import com.azure.storage.blob.BlobContainerAsyncClient;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;

/**
 * The Microsoft Entra ID path (a fully qualified namespace and a blob endpoint, no connection string) builds every
 * client the connector uses with the token credential, offline: building a client opens no connection and asks for no
 * token, so no network and no identity are needed. A real token exchange is not covered (the emulator accepts only a
 * connection string).
 */
class EntraIdClientsTest {

    private static final String NAMESPACE = "operaton-test.servicebus.windows.net";
    private static final String BLOB = "https://operatontest.blob.core.windows.net";

    /** A credential that counts the token requests; none may happen while the clients are only built. */
    private static final class CountingCredential implements TokenCredential {
        final AtomicInteger tokenRequests = new AtomicInteger();

        @Override
        public Mono<AccessToken> getToken(TokenRequestContext request) {
            tokenRequests.incrementAndGet();
            return Mono.error(new IllegalStateException("no token in an offline test"));
        }
    }

    private static AzureConnectionConfig entraId() {
        AzureConnectionConfig config = new AzureConnectionConfig();
        config.setFullyQualifiedNamespace(NAMESPACE);
        config.setCheckpointBlobEndpoint(BLOB);
        config.validate("entra");
        assertThat(config.getConnectionString()).isNull();
        assertThat(config.getCheckpointConnectionString()).isNull();
        return config;
    }

    @Test
    void theProducerTheProcessorAndTheCheckpointContainerAreBuiltWithTheTokenCredential() {
        CountingCredential credential = new CountingCredential();
        AtomicInteger created = new AtomicInteger();
        AzureConnection connection = new AzureConnection("entra", entraId(), () -> {
            created.incrementAndGet();
            return credential;
        });
        try {
            EventHubProducerAsyncClient producer = connection.producer("telemetry");
            assertThat(producer.getFullyQualifiedNamespace()).isEqualTo(NAMESPACE);
            assertThat(producer.getEventHubName()).isEqualTo("telemetry");

            BlobContainerAsyncClient container = connection.checkpointContainer(null);
            assertThat(container.getBlobContainerUrl())
                    .isEqualTo(BLOB + "/" + AzureConnectionConfig.DEFAULT_CHECKPOINT_CONTAINER);

            EventProcessorClient processor = connection
                    .processorBuilder("telemetry", "$Default")
                    .checkpointStore(new BlobCheckpointStore(container))
                    .processEvent(event -> {})
                    .processError(error -> {})
                    .buildEventProcessorClient();
            assertThat(processor.isRunning()).isFalse();

            // one credential for the connection, created on first use and shared by every client
            assertThat(created).hasValue(1);
            assertThat(credential.tokenRequests).hasValue(0);
        } finally {
            connection.close();
        }
    }

    @Test
    void theDefaultAzureCredentialIsBuiltWithoutReachingTheNetwork() {
        AzureConnection connection = new AzureConnection("entra", entraId());
        try {
            assertThat(connection.producer("telemetry").getFullyQualifiedNamespace())
                    .isEqualTo(NAMESPACE);
            assertThat(connection.checkpointContainer("own").getBlobContainerName())
                    .isEqualTo("own");
        } finally {
            connection.close();
        }
    }
}
