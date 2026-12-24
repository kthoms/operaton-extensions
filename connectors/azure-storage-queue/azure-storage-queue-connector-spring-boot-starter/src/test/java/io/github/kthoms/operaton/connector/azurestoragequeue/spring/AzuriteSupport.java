/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue.spring;

import com.azure.storage.queue.QueueClient;
import com.azure.storage.queue.QueueClientBuilder;
import java.util.Map;
import java.util.UUID;
import org.testcontainers.azure.AzuriteContainer;
import org.testcontainers.containers.wait.strategy.Wait;

/** One Azurite (queue service only) for the starter's tests, with its well-known development account (not a secret). */
final class AzuriteSupport {

    static final String ACCOUNT = "devstoreaccount1";
    static final String KEY =
            "Eby8vdM02xNOcqFlqUwJPLlmEtlCDXJ1OUzFT50uSRZ6IFsuFq2UVErCz4I6tq/K1SZFPTOtr/KBHBeksoGMGw==";

    private static final class QueueOnlyAzurite extends AzuriteContainer {
        QueueOnlyAzurite() {
            super("mcr.microsoft.com/azure-storage/azurite:3.38.0");
        }

        @Override
        protected void configure() {
            super.configure();
            setCommand("azurite-queue", "--queueHost", "0.0.0.0", "--location", "/data", "--skipApiVersionCheck");
            waitingFor(Wait.forLogMessage(".*Azurite Queue service successfully listens on.*", 1));
            withTmpFs(Map.of("/data", "rw"));
        }
    }

    private static final AzuriteContainer CONTAINER = new QueueOnlyAzurite();

    static {
        CONTAINER.start();
    }

    private AzuriteSupport() {}

    /** The queue endpoint including the account path (Azurite addresses accounts by path). */
    static String endpoint() {
        return "http://" + CONTAINER.getHost() + ":" + CONTAINER.getMappedPort(10001) + "/" + ACCOUNT;
    }

    /** Creates a queue with a unique name and returns a client that bypasses the code under test. */
    static QueueClient newQueue() {
        String name = "s-" + UUID.randomUUID().toString().substring(0, 12);
        QueueClient client = new QueueClientBuilder()
                .connectionString("DefaultEndpointsProtocol=http;AccountName=" + ACCOUNT + ";AccountKey=" + KEY
                        + ";QueueEndpoint=" + endpoint() + ";")
                .queueName(name)
                .buildClient();
        client.create();
        return client;
    }
}
