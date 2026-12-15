/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.awsdynamodb;

import java.net.URI;
import java.util.UUID;
import org.testcontainers.localstack.LocalStackContainer;
import org.testcontainers.utility.DockerImageName;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeDefinition;
import software.amazon.awssdk.services.dynamodb.model.BillingMode;
import software.amazon.awssdk.services.dynamodb.model.CreateTableRequest;
import software.amazon.awssdk.services.dynamodb.model.KeySchemaElement;
import software.amazon.awssdk.services.dynamodb.model.KeyType;
import software.amazon.awssdk.services.dynamodb.model.ScalarAttributeType;

/**
 * One LocalStack (DynamoDB) container shared by all tests of the JVM. Its endpoint and the throwaway credentials
 * are also published as the system properties {@code dynamodb.test.endpoint}, {@code dynamodb.test.accessKey}
 * and {@code dynamodb.test.secretKey}, which the engine configuration reads.
 */
final class LocalStackSupport {

    static final LocalStackContainer CONTAINER =
            new LocalStackContainer(DockerImageName.parse("localstack/localstack:3.8")).withServices("dynamodb");

    static {
        CONTAINER.start();
        System.setProperty("dynamodb.test.endpoint", CONTAINER.getEndpoint().toString());
        System.setProperty("dynamodb.test.accessKey", CONTAINER.getAccessKey());
        System.setProperty("dynamodb.test.secretKey", CONTAINER.getSecretKey());
    }

    private LocalStackSupport() {}

    /** Forces the class initialisation (starts the container). */
    static void ensureStarted() {
        // the static initializer did the work
    }

    static String endpoint() {
        return CONTAINER.getEndpoint().toString();
    }

    static DynamoDbConnectionConfig connectionConfig() {
        DynamoDbConnectionConfig config = new DynamoDbConnectionConfig();
        config.setEndpoint(endpoint());
        config.setRegion(CONTAINER.getRegion());
        config.setAccessKey(CONTAINER.getAccessKey());
        config.setSecretKey(CONTAINER.getSecretKey());
        return config;
    }

    /** A registry with one connection {@code t} to LocalStack. */
    static DynamoDbConnectionRegistry registry(DynamoDbConnectionConfig config) {
        return new DynamoDbConnectionRegistry(java.util.Map.of("t", config), "t");
    }

    /**
     * Creates a table with a unique name: partition key {@code shipmentId} (string) and, when {@code withSortKey},
     * sort key {@code seq} (number). Returns the name.
     */
    static String newTable(boolean withSortKey) {
        String table = "test-" + UUID.randomUUID().toString().substring(0, 8);
        CreateTableRequest.Builder request = CreateTableRequest.builder()
                .tableName(table)
                .billingMode(BillingMode.PAY_PER_REQUEST)
                .attributeDefinitions(AttributeDefinition.builder()
                        .attributeName("shipmentId")
                        .attributeType(ScalarAttributeType.S)
                        .build())
                .keySchema(KeySchemaElement.builder()
                        .attributeName("shipmentId")
                        .keyType(KeyType.HASH)
                        .build());
        if (withSortKey) {
            request.attributeDefinitions(
                    AttributeDefinition.builder()
                            .attributeName("shipmentId")
                            .attributeType(ScalarAttributeType.S)
                            .build(),
                    AttributeDefinition.builder()
                            .attributeName("seq")
                            .attributeType(ScalarAttributeType.N)
                            .build());
            request.keySchema(
                    KeySchemaElement.builder()
                            .attributeName("shipmentId")
                            .keyType(KeyType.HASH)
                            .build(),
                    KeySchemaElement.builder()
                            .attributeName("seq")
                            .keyType(KeyType.RANGE)
                            .build());
        }
        try (DynamoDbClient admin = admin()) {
            admin.createTable(request.build());
            admin.waiter().waitUntilTableExists(b -> b.tableName(table));
        }
        return table;
    }

    /** A client that bypasses the code under test, for arranging and asserting. */
    static DynamoDbClient admin() {
        return DynamoDbClient.builder()
                .endpointOverride(URI.create(endpoint()))
                .region(Region.of(CONTAINER.getRegion()))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(CONTAINER.getAccessKey(), CONTAINER.getSecretKey())))
                .build();
    }
}
