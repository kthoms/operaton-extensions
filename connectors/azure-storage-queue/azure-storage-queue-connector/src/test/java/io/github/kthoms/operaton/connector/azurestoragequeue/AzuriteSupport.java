/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.azurestoragequeue;

import com.azure.storage.queue.QueueClient;
import com.azure.storage.queue.QueueClientBuilder;
import java.util.Map;
import java.util.UUID;
import org.testcontainers.azure.AzuriteContainer;
import org.testcontainers.containers.wait.strategy.Wait;

/**
 * One Azurite (queue service only) container shared by all tests of the JVM, with its well-known development account:
 * throwaway credentials that every Azurite documents, not secrets.
 */
public final class AzuriteSupport {

    static final String IMAGE = "mcr.microsoft.com/azure-storage/azurite:3.38.0";
    static final String ACCOUNT = "devstoreaccount1";
    static final String KEY =
            "Eby8vdM02xNOcqFlqUwJPLlmEtlCDXJ1OUzFT50uSRZ6IFsuFq2UVErCz4I6tq/K1SZFPTOtr/KBHBeksoGMGw==";

    /** Starts the queue service only: the default command also starts blob and table. */
    private static final class QueueOnlyAzurite extends AzuriteContainer {
        QueueOnlyAzurite() {
            super(IMAGE);
        }

        @Override
        protected void configure() {
            super.configure();
            setCommand("azurite-queue", "--queueHost", "0.0.0.0", "--location", "/data", "--skipApiVersionCheck");
            waitingFor(Wait.forLogMessage(".*Azurite Queue service successfully listens on.*", 1));
            withTmpFs(Map.of("/data", "rw"));
        }
    }

    static final AzuriteContainer CONTAINER = new QueueOnlyAzurite();

    static {
        CONTAINER.start();
    }

    private AzuriteSupport() {}

    /** Forces the class initialisation (starts the container). */
    public static void ensureStarted() {
        // the static initializer did the work
    }

    /** The queue endpoint including the account path (Azurite addresses accounts by path). */
    public static String endpoint() {
        return "http://" + CONTAINER.getHost() + ":" + CONTAINER.getMappedPort(10001) + "/" + ACCOUNT;
    }

    public static String connectionString() {
        return "DefaultEndpointsProtocol=http;AccountName=" + ACCOUNT + ";AccountKey=" + KEY + ";QueueEndpoint="
                + endpoint() + ";";
    }

    /** A connection to Azurite: short timeouts, no retries (a failing test must not wait for them). */
    public static QueueConnectionConfig config() {
        QueueConnectionConfig config = new QueueConnectionConfig();
        config.setEndpoint(endpoint());
        config.setAccountName(ACCOUNT);
        config.setAccountKey(KEY);
        config.setMaxTries(1);
        config.setCallTimeout(java.time.Duration.ofSeconds(10));
        config.setRetryDelay(java.time.Duration.ofMillis(100));
        config.setAllowInsecureHttp(true);
        return config;
    }

    /** Creates a queue with a unique name and returns the name. */
    public static String newQueue() {
        String name = "t-" + UUID.randomUUID().toString().substring(0, 12);
        admin(name).create();
        return name;
    }

    /** A client that bypasses the code under test, for arranging and asserting. */
    public static QueueClient admin(String queue) {
        return new QueueClientBuilder()
                .connectionString(connectionString())
                .queueName(queue)
                .buildClient();
    }
}
