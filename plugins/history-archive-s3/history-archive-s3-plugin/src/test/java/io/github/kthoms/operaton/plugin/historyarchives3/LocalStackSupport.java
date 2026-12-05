/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.plugin.historyarchives3;

import java.net.URI;
import java.util.UUID;
import org.testcontainers.localstack.LocalStackContainer;
import org.testcontainers.utility.DockerImageName;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CreateBucketRequest;

/** One LocalStack (S3) container shared by all tests of the JVM, and the means to arrange and assert around the plugin. */
final class LocalStackSupport {

    static final LocalStackContainer CONTAINER =
            new LocalStackContainer(DockerImageName.parse("localstack/localstack:3.8")).withServices("s3");

    static {
        CONTAINER.start();
    }

    private LocalStackSupport() {}

    /** Forces the class initialisation (starts the container). */
    static void ensureStarted() {
        // the static initializer did the work
    }

    /** A plugin that archives to a new bucket of the container; returns the bucket through {@link #bucketOf}. */
    static HistoryArchiveS3Plugin plugin(String bucket) {
        HistoryArchiveS3Plugin plugin = new HistoryArchiveS3Plugin();
        plugin.setBucket(bucket);
        plugin.setEndpoint(CONTAINER.getEndpoint().toString());
        plugin.setRegion(CONTAINER.getRegion());
        plugin.setAccessKey(CONTAINER.getAccessKey());
        plugin.setSecretKey(CONTAINER.getSecretKey());
        plugin.setSweepMinAge("PT0S");
        return plugin;
    }

    /** Creates a bucket with a unique name and returns the name. */
    static String newBucket() {
        String bucket = "test-" + UUID.randomUUID().toString().substring(0, 8);
        try (S3Client admin = admin()) {
            admin.createBucket(CreateBucketRequest.builder().bucket(bucket).build());
        }
        return bucket;
    }

    /** A client that bypasses the code under test, for arranging and asserting. */
    static S3Client admin() {
        return S3Client.builder()
                .endpointOverride(URI.create(CONTAINER.getEndpoint().toString()))
                .region(Region.of(CONTAINER.getRegion()))
                .forcePathStyle(true)
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(CONTAINER.getAccessKey(), CONTAINER.getSecretKey())))
                .build();
    }
}
