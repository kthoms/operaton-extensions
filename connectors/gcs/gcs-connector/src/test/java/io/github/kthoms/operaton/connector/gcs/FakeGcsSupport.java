/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.gcs;

import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports;
import com.google.cloud.NoCredentials;
import com.google.cloud.storage.Blob;
import com.google.cloud.storage.BlobId;
import com.google.cloud.storage.BlobInfo;
import com.google.cloud.storage.BucketInfo;
import com.google.cloud.storage.Storage;
import com.google.cloud.storage.StorageOptions;
import java.io.IOException;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.PublicKey;
import java.util.Base64;
import java.util.UUID;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

/**
 * One fake-gcs-server shared by all tests of the JVM, and a throwaway service account key (generated per JVM, never
 * a real credential) that signs URLs. The endpoint and the key are also published as the system properties
 * {@code gcs.test.endpoint} and {@code gcs.test.signing-key}, which the engine configuration reads.
 */
final class FakeGcsSupport {

    static final String IMAGE = "fsouza/fake-gcs-server:1.52.3";
    static final String SIGNER_EMAIL = "signer@gcs-test.iam.gserviceaccount.com";

    /**
     * The emulator answers downloads of signed URLs (path style, without the {@code /storage/v1} prefix) only for
     * requests whose Host is its {@code -public-host}, so it is published on a host port chosen before it starts.
     */
    private static final int PORT = freePort();

    private static final String AUTHORITY = DockerClientFactory.instance().dockerHostIpAddress() + ":" + PORT;

    static final GenericContainer<?> CONTAINER = new GenericContainer<>(IMAGE)
            .withCommand(
                    "-scheme",
                    "http",
                    "-port",
                    "4443",
                    "-backend",
                    "memory",
                    "-public-host",
                    AUTHORITY,
                    "-external-url",
                    "http://" + AUTHORITY)
            .withExposedPorts(4443)
            .withCreateContainerCmdModifier(cmd -> cmd.getHostConfig()
                    .withPortBindings(new PortBinding(Ports.Binding.bindPort(PORT), new ExposedPort(4443))))
            .waitingFor(Wait.forLogMessage(".*server started at.*", 1));

    private static final KeyPair KEY_PAIR = generateKey();

    static {
        CONTAINER.start();
        System.setProperty("gcs.test.endpoint", endpoint());
        System.setProperty("gcs.test.signing-key", signingKeyJson());
    }

    private FakeGcsSupport() {}

    /** Forces the class initialisation (starts the container). */
    static void ensureStarted() {
        // the static initializer did the work
    }

    static String endpoint() {
        return "http://" + AUTHORITY;
    }

    private static int freePort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new IllegalStateException("no free port for the emulator", e);
        }
    }

    private static KeyPair generateKey() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("RSA is not available", e);
        }
    }

    /** The public half of the signing key, to verify signatures. */
    static PublicKey signingPublicKey() {
        return KEY_PAIR.getPublic();
    }

    /** A service account key file content around the generated key. */
    static String signingKeyJson() {
        String pem = "-----BEGIN PRIVATE KEY-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.UTF_8))
                        .encodeToString(KEY_PAIR.getPrivate().getEncoded())
                + "\n-----END PRIVATE KEY-----\n";
        return "{\"type\":\"service_account\",\"project_id\":\"gcs-test\",\"private_key_id\":\"test-key-id\","
                + "\"private_key\":\"" + pem.replace("\n", "\\n") + "\",\"client_email\":\"" + SIGNER_EMAIL
                + "\",\"client_id\":\"1234567890\",\"token_uri\":\"http://127.0.0.1:1/token\"}";
    }

    /** A store on the emulator: no API credentials (the emulator checks none), the generated key signs. */
    static GcsStoreConfig storeConfig(String bucket) {
        GcsStoreConfig config = new GcsStoreConfig();
        config.setEndpoint(endpoint());
        config.setAnonymous(true);
        config.setSigningCredentialsJson(signingKeyJson());
        config.setBucket(bucket);
        config.setMaxTries(1);
        config.setAllowInsecureHttp(true);
        return config;
    }

    /** Creates a bucket with a unique name and returns the name. */
    static String newBucket() {
        String name = "test-" + UUID.randomUUID().toString().substring(0, 8);
        admin().create(BucketInfo.of(name));
        return name;
    }

    /** Creates a bucket that keeps every generation of an object, and returns its name. */
    static String newVersionedBucket() {
        String name = "test-v-" + UUID.randomUUID().toString().substring(0, 8);
        admin().create(BucketInfo.newBuilder(name).setVersioningEnabled(true).build());
        return name;
    }

    /** A client that bypasses the code under test, for arranging and asserting. */
    static Storage admin() {
        return StorageOptions.newBuilder()
                .setProjectId("gcs-test")
                .setHost(endpoint())
                .setCredentials(NoCredentials.getInstance())
                .build()
                .getService();
    }

    static byte[] read(String bucket, String key) {
        return admin().readAllBytes(BlobId.of(bucket, key));
    }

    static Blob blob(String bucket, String key) {
        return admin().get(BlobId.of(bucket, key));
    }

    static void write(String bucket, String key, byte[] content) {
        admin().create(BlobInfo.newBuilder(BlobId.of(bucket, key)).build(), content);
    }
}
